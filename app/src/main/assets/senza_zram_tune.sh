#!/system/bin/sh
# Senza Tools: penyetel pemakaian zRAM.
# Mode: (kosong) = terapkan sekali, "late" = terapkan lagi setelah boot selesai, "loop" = jaga nilai tetap terpasang.
# Level: 0 = Seimbang, 1 = Agresif, 2 = Maksimal.
SW=#SW#
LV=#LV#
D=/data/adb/senza_zram
w() { { echo "$1" > "$2"; } 2>/dev/null; }
# Kernel lama membatasi swappiness maksimum 100; bila nilai ditolak, pakai 100.
sws() { { echo "$SW" > "$1"; } 2>/dev/null || { echo 100 > "$1"; } 2>/dev/null; }
# Naikkan nilai hanya bila nilai sekarang lebih kecil (tidak pernah menurunkan).
raise() {
  cur=$(cat "$2" 2>/dev/null)
  [ -n "$cur" ] && [ "$cur" -lt "$1" ] 2>/dev/null && w "$1" "$2"
}
apply() {
  sws /proc/sys/vm/swappiness
  # zRAM tidak butuh baca-depan (read-ahead) halaman swap.
  w 0 /proc/sys/vm/page-cluster
  case "$LV" in
    2) WSF=300; MINF=65536 ;;
    1) WSF=150; MINF=0 ;;
    *) WSF=50;  MINF=0 ;;
  esac
  # Bangunkan kswapd lebih awal supaya halaman jarang dipakai dipindah ke zRAM sebelum RAM benar-benar habis.
  raise "$WSF" /proc/sys/vm/watermark_scale_factor
  [ "$MINF" -gt 0 ] && raise "$MINF" /proc/sys/vm/min_free_kbytes
  # Android memakai memory cgroup yang punya swappiness sendiri; tanpa ini nilai di /proc tidak berpengaruh ke aplikasi.
  for m in /dev/memcg /sys/fs/cgroup/memory /sys/fs/cgroup; do
    [ -d "$m" ] || continue
    for f in $(find "$m" -name memory.swappiness 2>/dev/null); do sws "$f"; done
  done
}
# Dorong memori app yang sudah di-cache (oom_score_adj >= 900) ke zRAM lewat /proc/<pid>/reclaim.
# Hanya jalan bila kernel menyediakannya; bila tidak, dilewati diam-diam.
push_bg() {
  [ -e /proc/self/reclaim ] || return 0
  for p in /proc/[0-9]*; do
    pid=${p#/proc/}
    adj=$(cat "$p/oom_score_adj" 2>/dev/null)
    [ -n "$adj" ] && [ "$adj" -ge 900 ] 2>/dev/null && w all "$p/reclaim"
  done
}
status() {
  if [ -e /proc/self/reclaim ]; then echo "reclaim=1" > "$D/status"; else echo "reclaim=0" > "$D/status"; fi
}
loop() {
  # Hanya satu penjaga yang hidup.
  old=$(cat "$D/loop.pid" 2>/dev/null)
  if [ -n "$old" ] && [ "$old" != "$$" ] && grep -q tune.sh "/proc/$old/cmdline" 2>/dev/null; then kill "$old" 2>/dev/null; fi
  echo $$ > "$D/loop.pid"
  n=0
  while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$n" -lt 60 ]; do sleep 3; n=$((n + 1)); done
  sleep 20
  while [ -f "$D/tune.sh" ]; do
    apply
    [ "$LV" = "2" ] && push_bg
    sleep 60
  done
  rm -f "$D/loop.pid"
}
if [ "$1" = "loop" ]; then
  loop
elif [ "$1" = "late" ]; then
  n=0
  while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$n" -lt 60 ]; do sleep 3; n=$((n + 1)); done
  sleep 20; apply
  sleep 60; apply
  sleep 120; apply
else
  apply
  status
fi
exit 0
