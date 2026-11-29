#!/system/bin/sh
# Senza Tools watchdog (root). Berjalan mandiri di luar app, jadi tetap hidup walau app ditutup atau dipaksa berhenti.
# Tugas: (1) hidupkan lagi penjaga suhu thermal bila mati, (2) hidupkan lagi layanan Hibernation / Brightness Fix milik app bila mati.
# Mode: start | stop | status
K=/data/adb/senza_toolkit
T=/data/adb/senza_thermal
PKG=#PKG#
SVC="$PKG/com.senzaproject.senzatools.platform.root.ToolkitService"
PIDF="$K/watchdog.pid"
MODE="${1:-status}"

cmdline() { tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null; }

is_wd() {
  case "$(cmdline "$1")" in
    *senza_toolkit/watchdog*) return 0 ;;
  esac
  return 1
}

is_guard() {
  case "$(cmdline "$1")" in
    *senza_thermal*) return 0 ;;
  esac
  return 1
}

# Jalankan terlepas dari sesi su dan app (setsid bila ada).
detach() {
  if command -v setsid >/dev/null 2>&1; then
    setsid "$@" >/dev/null 2>&1 < /dev/null &
  else
    nohup "$@" >/dev/null 2>&1 < /dev/null &
  fi
}

# Status thermal hanya sah bila diaktifkan pada boot ini, atau bila diminta aktif tiap boot (ada boot.sh).
thermal_valid() {
  [ -f "$T/state" ] && [ -f "$T/thermal.sh" ] || return 1
  [ -f "$T/boot.sh" ] && return 0
  cur=
  sv=
  { read -r cur < /proc/sys/kernel/random/boot_id; } 2>/dev/null
  [ -f "$T/bootid" ] && read -r sv < "$T/bootid"
  [ -n "$cur" ] && [ "$cur" = "$sv" ]
}

loop() {
  echo "$$" > "$PIDF"
  n=0
  while true; do
    me=
    { read -r me < "$PIDF"; } 2>/dev/null
    [ "$me" = "$$" ] || exit 0
    jobs=0
    if thermal_valid; then
      jobs=1
      gp=
      [ -f "$T/guard.pid" ] && read -r gp < "$T/guard.pid"
      if [ -z "$gp" ] || ! is_guard "$gp"; then
        detach sh "$T/thermal.sh" guard
      fi
    fi
    if [ -f "$K/app.on" ]; then
      jobs=1
      # Proses app tidak ada: hidupkan layanan. Tiap ~2 menit dipanggil lagi untuk kasus proses ada tapi layanan mati (aman: idempoten).
      if [ -z "$(pidof "$PKG")" ] || [ $((n % 8)) -eq 0 ]; then
        am start-foreground-service -n "$SVC" >/dev/null 2>&1 < /dev/null
      fi
    fi
    if [ "$jobs" = 0 ]; then
      rm -f "$PIDF"
      exit 0
    fi
    n=$((n + 1))
    sleep 15
  done
}

case "$MODE" in
  start)
    mkdir -p "$K"
    detach sh "$0" loop
    exit 0
    ;;
  stop)
    p=
    [ -f "$PIDF" ] && read -r p < "$PIDF"
    if [ -n "$p" ] && is_wd "$p"; then kill "$p" 2>/dev/null; fi
    rm -f "$PIDF"
    exit 0
    ;;
  loop)
    loop
    ;;
  status)
    p=
    [ -f "$PIDF" ] && read -r p < "$PIDF"
    if [ -n "$p" ] && is_wd "$p"; then echo "WATCHDOG=ON"; else echo "WATCHDOG=OFF"; fi
    exit 0
    ;;
  *)
    echo "mode tidak dikenal: $MODE"
    exit 2
    ;;
esac
