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

## Tiap ada pembeli
```
python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --note "nama pembeli"
```
Kirim hasil `SP1-...` ke pembeli. Riwayat tersimpan di `~/.senza-license/issued.csv`.

## Catatan
- Kunci terikat ke ANDROID_ID perangkat; reset pabrik bisa mengubah ID, jadi buat kunci baru dari ID yang baru.
- Jangan membuat APK Pro lewat CI repo publik (artefak bisa diunduh siapa saja). Workflow `build-pro.yml`
  hanya berjalan di repo privat.
- Jangan jalankan `gen_keypair.py --force`: semua lisensi yang sudah terbit jadi tidak valid.
