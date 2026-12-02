# Lisensi Senza Tools Pro

Alur: pembeli memasang APK Pro, aplikasi menampilkan **ID perangkat**; pembeli mengirimnya lewat WhatsApp;
kamu membuat kunci dengan `make_license.py`; pembeli menempelkan kunci di aplikasi. Pengecekan offline.

## Sekali saja (di Termux)
```
pkg install python python-cryptography
cd ~/SenzaTool
python3 tools/license/gen_keypair.py
```
- Kunci privat: `~/.senza-license/private.pem` (di luar repo). **Cadangkan** (misal simpan salinan di tempat aman);
  bila hilang kamu tidak bisa membuat lisensi baru. Jangan dibagikan.
- Kunci publik ditulis ke `app/license_public_key.txt`. Commit file ini lalu build ulang APK Pro.

## Tiap ada pembeli (pilih paket)
```
python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --months 1  --note "nama pembeli"
python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --months 6
python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --months 12
```
Pilihan lain: `--days 3` (uji coba) dan `--lifetime`. Kirim hasil `SP2-...` ke pembeli. Riwayat (tanggal, ID, paket,
tanggal berakhir, catatan) tersimpan di `~/.senza-license/issued.csv`.

## Perpanjangan
Pembeli memasukkan kunci baru di Pengaturan, bagian Lisensi Pro. Bila langganan lama belum habis, tambahkan
`--start <tanggal berakhir lama>` supaya sisa waktunya ikut terhitung, contoh:
`make_license.py ID --months 1 --start 2027-01-02`. Kunci yang masa berlakunya tidak lebih panjang dari yang aktif ditolak.

## Saat langganan habis
Aplikasi Pro otomatis berjalan seperti Reguler: fitur Pro terkunci, layanan latar (Hibernation, Brightness Fix) dan
skrip saat boot fitur Pro (kernel, thermal, zRAM boot, rotasi, color) dimatikan. Data dan pengaturan lain tidak dihapus.

## Catatan
- Jam: memundurkan jam HP tidak memperpanjang lisensi (aplikasi mengingat waktu terjauh yang pernah dilihat), dan bila
  HP online, aplikasi membaca jam server lewat satu permintaan HTTPS. Tanpa internet sama sekali, pengguna nekat yang
  memundurkan jam sebelum aplikasi sempat melihat tanggal baru masih bisa memperpanjang diam-diam; ini batas dari
  pengecekan offline.
- Kunci terikat ke ANDROID_ID perangkat; reset pabrik bisa mengubah ID, jadi buat kunci baru dari ID yang baru.
- Jangan membuat APK Pro lewat CI repo publik (artefak bisa diunduh siapa saja). Workflow `build-pro.yml`
  hanya berjalan di repo privat.
- Jangan jalankan `gen_keypair.py --force`: semua lisensi yang sudah terbit jadi tidak valid.
