#!/usr/bin/env python3
"""Buat pasangan kunci lisensi Senza Tools Pro (sekali saja).

Kunci privat disimpan di ~/.senza-license/private.pem (di luar repo). CADANGKAN file ini:
bila hilang, kamu tidak bisa membuat kunci lisensi baru. Kunci publik dicetak dan ditulis ke
file yang dibaca Gradle (default: app/license_public_key.txt).

Butuh: pkg install python-cryptography   (Termux)  /  pip install cryptography
"""
import argparse, base64, os, stat, sys
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

ap = argparse.ArgumentParser()
ap.add_argument("--private", default=os.path.expanduser("~/.senza-license/private.pem"))
ap.add_argument("--public-out", default="app/license_public_key.txt")
ap.add_argument("--force", action="store_true", help="timpa kunci yang sudah ada (kunci lama jadi tidak berlaku!)")
a = ap.parse_args()
a.private = os.path.abspath(os.path.expanduser(a.private))

if os.path.exists(a.private) and not a.force:
    sys.exit(f"Sudah ada: {a.private}\nJangan dibuat ulang kecuali kamu paham akibatnya (semua lisensi lama tidak valid). Pakai --force bila memang perlu.")

priv = ec.generate_private_key(ec.SECP256R1())
os.makedirs(os.path.dirname(a.private), exist_ok=True)
with open(a.private, "wb") as f:
    f.write(priv.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
os.chmod(a.private, stat.S_IRUSR | stat.S_IWUSR)

pub = base64.b64encode(priv.public_key().public_bytes(
    serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()
os.makedirs(os.path.dirname(os.path.abspath(a.public_out)), exist_ok=True)
with open(a.public_out, "w") as f:
    f.write("# Kunci publik lisensi (base64, satu baris). Dibuat oleh tools/license/gen_keypair.py\n" + pub + "\n")

print("Kunci privat :", a.private, "(CADANGKAN, jangan dibagikan, jangan di-commit)")
print("Kunci publik :", a.public_out)
print(pub)
