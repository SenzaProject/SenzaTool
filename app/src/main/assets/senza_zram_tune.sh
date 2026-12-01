#!/system/bin/sh
# Senza Tools: penyetel pemakaian zRAM. Mode: (kosong) = terapkan sekali, "late" = terapkan lagi setelah boot selesai.
SW=#SW#
w() { { echo "$1" > "$2"; } 2>/dev/null; }
# Kernel lama membatasi swappiness maksimum 100; bila nilai ditolak, pakai 100.
sws() { { echo "$SW" > "$1"; } 2>/dev/null || { echo 100 > "$1"; } 2>/dev/null; }
apply() {
  sws /proc/sys/vm/swappiness
  # zRAM tidak butuh baca-depan (read-ahead) halaman swap.
  w 0 /proc/sys/vm/page-cluster
  # Bangunkan kswapd lebih awal supaya halaman jarang dipakai dipindah ke zRAM sebelum RAM benar-benar habis.
  cur=$(cat /proc/sys/vm/watermark_scale_factor 2>/dev/null)
  [ -n "$cur" ] && [ "$cur" -lt 50 ] 2>/dev/null && w 50 /proc/sys/vm/watermark_scale_factor
  # Android memakai memory cgroup yang punya swappiness sendiri; tanpa ini nilai di /proc tidak berpengaruh ke aplikasi.
  for m in /dev/memcg /sys/fs/cgroup/memory /sys/fs/cgroup; do
    [ -d "$m" ] || continue
    for f in $(find "$m" -name memory.swappiness 2>/dev/null); do sws "$f"; done
  done
}
if [ "$1" = "late" ]; then
  n=0
  while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$n" -lt 60 ]; do sleep 3; n=$((n + 1)); done
  sleep 20; apply
  sleep 60; apply
  sleep 120; apply
else
  apply
fi
exit 0
