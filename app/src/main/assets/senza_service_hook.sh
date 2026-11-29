#!/system/bin/sh
# Senza Tools: dijalankan Magisk/KernelSU/APatch saat boot (service.d), tidak bergantung pada app.
# Menjalankan ulang fitur Toolkit yang aktif walau app sedang dipaksa berhenti.
(
  n=0
  while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$n" -lt 120 ]; do
    sleep 3
    n=$((n + 1))
  done
  sleep 20
  [ -f /data/adb/senza_toolkit/rotation.sh ] && sh /data/adb/senza_toolkit/rotation.sh
  [ -f /data/adb/senza_thermal/boot.sh ] && sh /data/adb/senza_thermal/boot.sh
  [ -f /data/adb/senza_toolkit/watchdog.sh ] && sh /data/adb/senza_toolkit/watchdog.sh start
) >/dev/null 2>&1 < /dev/null &
