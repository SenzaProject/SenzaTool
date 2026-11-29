#!/system/bin/sh
# Dibuat oleh Senza Tools - nonaktifkan thermal throttling dengan penjaga suhu.
# Mode: disable (matikan mitigasi) | restore (kembalikan) | guard (pantau suhu, pulihkan otomatis bila panas) | guardd (guard di latar, terlepas dari sesi) | status
D=/data/adb/senza_thermal
ST="$D/state"
PIDF="$D/guard.pid"
TRIP="$D/tripped"
BATLIM=#BATLIM#   # 0,1 derajat C (mis. 460 = 46,0 C)
SOCLIM=#SOCLIM#   # derajat C
MODE="${1:-status}"

# Apakah PID $1 benar-benar penjaga ini (bukan proses lain yang kebetulan memakai PID sama).
isme() {
  case "$(tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null)" in
    *senza_thermal*) return 0 ;;
  esac
  return 1
}

# Jalankan terlepas dari sesi su dan app (setsid bila ada), supaya tetap hidup saat app ditutup atau dipaksa berhenti.
detach() {
  if command -v setsid >/dev/null 2>&1; then
    setsid "$@" >/dev/null 2>&1 < /dev/null &
  else
    nohup "$@" >/dev/null 2>&1 < /dev/null &
  fi
}

# Catatan keadaan hanya sah bila dibuat pada boot ini, atau bila diminta aktif tiap boot (ada boot.sh).
# Setelah restart tanpa boot.sh, sistem sudah kembali normal sehingga catatan lama dibuang.
valid() {
  [ -f "$ST" ] || return 1
  [ -f "$D/boot.sh" ] && return 0
  cur=
  sv=
  { read -r cur < /proc/sys/kernel/random/boot_id; } 2>/dev/null
  [ -f "$D/bootid" ] && read -r sv < "$D/bootid"
  [ -n "$cur" ] && [ "$cur" = "$sv" ]
}

drop_stale() {
  if [ -f "$ST" ] && ! valid; then
    rm -f "$ST" "$D/bootid"
  fi
}

# Zona yang TIDAK disentuh: baterai, charger, USB, PMIC, modem, memori, dan sensor kulit (proteksi perangkat keras).
skip_zone() {
  case "$1" in
    *batt*|*bms*|*chg*|*charg*|*usb*|*skin*|*quiet*|*case*|*shell*|*pmic*|*pm[0-9]*|*pa-therm*|*pa_therm*|*xo-therm*|*modem*|*mdm*|*wlan*|*wifi*|*flash*|*ddr*|*emmc*|*ufs*|*nand*|*bcl*) return 0 ;;
  esac
  return 1
}

# Layanan thermal yang sedang berjalan (thermal-engine, thermald, mi_thermald, HAL thermal, dst).
services() {
  getprop | sed -n 's/^\[init\.svc\.\(.*[Tt]herm.*\)\]: \[running\]$/\1/p'
}

battemp() {
  b=
  { read -r b < /sys/class/power_supply/battery/temp; } 2>/dev/null
  case "$b" in
    ''|*[!0-9]*) echo 0 ;;
    *) [ "$b" -gt 0 ] && [ "$b" -lt 100 ] && b=$((b * 10)); echo "$b" ;;
  esac
}

# Suhu tertinggi (derajat C) dari zona CPU/GPU/SoC yang bukan zona terlindungi.
socmax() {
  m=0
  for z in /sys/class/thermal/thermal_zone*; do
    [ -r "$z/temp" ] || continue
    t=
    { read -r t < "$z/type"; } 2>/dev/null
    skip_zone "$t" && continue
    v=
    { read -r v < "$z/temp"; } 2>/dev/null
    case "$v" in ''|*[!0-9]*) continue ;; esac
    [ "$v" -gt 1000 ] && v=$((v / 1000))
    [ "$v" -lt 150 ] && [ "$v" -gt "$m" ] && m=$v
  done
  echo "$m"
}

hot() {
  b=$(battemp)
  [ "$b" -ge "$BATLIM" ] && return 0
  s=$(socmax)
  [ "$s" -ge "$SOCLIM" ] && return 0
  return 1
}

# Catat keadaan awal sekali, supaya restore mengembalikan persis seperti semula.
record() {
  : > "$ST"
  for s in $(services); do echo "svc|$s" >> "$ST"; done
  for z in /sys/class/thermal/thermal_zone*; do
    [ -w "$z/mode" ] || continue
    t=
    { read -r t < "$z/type"; } 2>/dev/null
    skip_zone "$t" && continue
    m=
    { read -r m < "$z/mode"; } 2>/dev/null
    [ "$m" = "enabled" ] && echo "zone|$z|enabled" >> "$ST"
  done
  for f in /sys/module/msm_thermal/parameters/enabled /sys/kernel/msm_thermal/enabled /sys/module/msm_thermal/core_control/enabled; do
    [ -w "$f" ] || continue
    o=
    { read -r o < "$f"; } 2>/dev/null
    case "$o" in
      Y|y) n=N ;;
      1) n=0 ;;
      *) continue ;;
    esac
    echo "knob|$f|$o|$n" >> "$ST"
  done
  echo "override|1" >> "$ST"
}

# Terapkan (idempoten). "full" ikut menimpa status thermal framework; "light" dipakai penjaga tiap siklus.
apply_state() {
  [ -f "$ST" ] || return 0
  while IFS='|' read -r kind a b c; do
    case "$kind" in
      svc)
        if [ "$(getprop "init.svc.$a")" = "running" ]; then
          { stop "$a" || setprop ctl.stop "$a"; } >/dev/null 2>&1 < /dev/null
        fi
        ;;
      zone)
        cur=
        { read -r cur < "$a/mode"; } 2>/dev/null
        [ "$cur" = "disabled" ] || echo disabled > "$a/mode" 2>/dev/null
        ;;
      knob)
        echo "$c" > "$a" 2>/dev/null
        ;;
      override)
        [ "$1" = "full" ] && cmd thermalservice override-status 0 >/dev/null 2>&1 < /dev/null
        ;;
    esac
  done < "$ST"
  return 0
}

stopguard() {
  if [ -f "$PIDF" ]; then
    op=
    read -r op < "$PIDF"
    if [ -n "$op" ] && [ "$op" != "$$" ] && isme "$op"; then
      kill "$op" 2>/dev/null
    fi
    rm -f "$PIDF"
  fi
}

do_restore() {
  stopguard
  if [ -f "$ST" ]; then
    while IFS='|' read -r kind a b c; do
      case "$kind" in
        svc) { start "$a" || setprop ctl.start "$a"; } >/dev/null 2>&1 < /dev/null ;;
        zone) echo "$b" > "$a/mode" 2>/dev/null ;;
        knob) echo "$b" > "$a" 2>/dev/null ;;
        override) cmd thermalservice reset >/dev/null 2>&1 < /dev/null ;;
      esac
    done < "$ST"
    rm -f "$ST"
  fi
  return 0
}

do_guard() {
  stopguard
  echo "$$" > "$PIDF"
  while true; do
    if [ ! -f "$ST" ]; then
      rm -f "$PIDF"
      exit 0
    fi
    if hot; then
      date +%s > "$TRIP"
      do_restore
      exit 0
    fi
    apply_state light
    sleep 8
  done
}

case "$MODE" in
  disable)
    mkdir -p "$D"
    if hot; then
      echo "PANAS: suhu sudah di atas batas"
      exit 3
    fi
    rm -f "$TRIP"
    drop_stale
    [ -f "$ST" ] || record
    bid=
    { read -r bid < /proc/sys/kernel/random/boot_id; } 2>/dev/null
    echo "$bid" > "$D/bootid"
    apply_state full
    exit 0
    ;;
  restore)
    do_restore
    exit 0
    ;;
  guard)
    do_guard
    ;;
  guardd)
    detach sh "$0" guard
    exit 0
    ;;
  status)
    drop_stale
    if [ -f "$ST" ]; then echo "STATE=ON"; else echo "STATE=OFF"; fi
    gp=
    [ -f "$PIDF" ] && read -r gp < "$PIDF"
    if [ -n "$gp" ] && isme "$gp"; then echo "GUARD=ON"; else echo "GUARD=OFF"; fi
    [ -f "$TRIP" ] && echo "TRIPPED=$(cat "$TRIP")"
    sv=0; zn=0; kn=0
    if [ -f "$ST" ]; then
      sv=$(grep -c '^svc|' "$ST")
      zn=$(grep -c '^zone|' "$ST")
      kn=$(grep -c '^knob|' "$ST")
    fi
    echo "SVC=$sv"
    echo "ZONE=$zn"
    echo "KNOB=$kn"
    echo "BAT=$(battemp)"
    echo "SOC=$(socmax)"
    exit 0
    ;;
  *)
    echo "mode tidak dikenal: $MODE"
    exit 2
    ;;
esac
