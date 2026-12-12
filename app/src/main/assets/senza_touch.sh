#!/system/bin/sh
# Dibuat oleh Senza Tools - penerap dan penjaga Boost Touch (sampling rate sentuh).
# Mode: apply (terapkan sekali) | loop (terapkan lalu jaga) | boot (tunggu boot selesai, lalu loop)
#       restore (kembalikan nilai awal) | stop (hentikan penjaga) | status
# Daftar node: $D/nodes.list, satu baris per node: path|nilai_awal|nilai_boost
D="${SENZA_TOUCH_DIR:-/data/adb/senza_touch}"
LIST="$D/nodes.list"
PIDF="$D/guard.pid"
MODE="${1:-apply}"

# Apakah PID $1 benar-benar penjaga ini (bukan proses lain yang kebetulan memakai PID sama).
isme() {
  case "$(tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null)" in
    *senza_touch*) return 0 ;;
  esac
  return 1
}

stopold() {
  if [ -f "$PIDF" ]; then
    op=
    read -r op < "$PIDF"
    if [ -n "$op" ] && [ "$op" != "$$" ] && isme "$op"; then
      kill "$op" 2>/dev/null
    fi
    rm -f "$PIDF"
  fi
}

# Baca node maksimal 2 detik (beberapa node procfs bisa menggantung).
rd() {
  if command -v timeout >/dev/null 2>&1; then
    timeout 2 head -c 300 "$1" 2>/dev/null
  else
    head -c 300 "$1" 2>/dev/null
  fi
}

# has <teks> <angka>: benar bila <angka> muncul sebagai bilangan utuh di <teks>.
has() {
  case " $(echo "$1" | tr -c '0-9' ' ') " in
    *" $2 "*) return 0 ;;
  esac
  return 1
}

valid() {
  case "$1" in
    /proc/*|/sys/*) ;;
    *) return 1 ;;
  esac
  case "$1" in
    *..*|*[!A-Za-z0-9_./:@-]*) return 1 ;;
  esac
  return 0
}

apply() {
  [ -f "$LIST" ] || return 0
  while IFS='|' read -r p o v; do
    valid "$p" || continue
    [ -n "$v" ] || continue
    cur=$(rd "$p" | tr '\n' ' ')
    has "$cur" "$v" && continue
    { echo "$v" > "$p"; } 2>/dev/null
  done < "$LIST"
}

restore() {
  [ -f "$LIST" ] || return 0
  while IFS='|' read -r p o v; do
    valid "$p" || continue
    [ -n "$o" ] || continue
    { echo "$o" > "$p"; } 2>/dev/null
  done < "$LIST"
}

guard() {
  stopold
  echo "$$" > "$PIDF"
  while true; do
    # Daftar dihapus (Boost Touch dimatikan): penjaga berhenti sendiri.
    [ -f "$LIST" ] || { rm -f "$PIDF"; exit 0; }
    apply
    sleep 5
  done
}

case "$MODE" in
  apply)
    apply
    ;;
  restore)
    restore
    ;;
  stop)
    stopold
    ;;
  status)
    if [ -f "$PIDF" ]; then
      op=
      read -r op < "$PIDF"
      if [ -n "$op" ] && isme "$op"; then echo "ON"; fi
    fi
    ;;
  loop)
    guard
    ;;
  boot)
    while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done
    sleep 8
    guard
    ;;
esac
exit 0
