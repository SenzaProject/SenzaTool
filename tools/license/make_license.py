#!/usr/bin/env python3
"""Buat kunci lisensi untuk satu perangkat pembeli.

Pemakaian:  python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --note "Budi, 50rb"
Hasil (SP1-...) dikirim ke pembeli lewat WhatsApp. Tiap kunci hanya berlaku untuk ID perangkat itu.
"""
import argparse, base64, datetime, os, sys
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ALPHABET = set("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
ap = argparse.ArgumentParser()
ap.add_argument("device_id")
ap.add_argument("--private", default=os.path.expanduser("~/.senza-license/private.pem"))
ap.add_argument("--note", default="")
a = ap.parse_args()

dev = "".join(c for c in a.device_id if c.isalnum()).upper()
if len(dev) != 16 or not set(dev) <= ALPHABET:
    sys.exit("ID perangkat tidak valid: harus 16 karakter (A-Z tanpa I/O, angka 2-9), contoh ABCD-EFGH-JKLM-NPQR")

with open(a.private, "rb") as f:
    priv = serialization.load_pem_private_key(f.read(), password=None)
sig = priv.sign(("SENZATOOLS-PRO|" + dev).encode(), ec.ECDSA(hashes.SHA256()))  # DER
key = "SP1-" + base64.urlsafe_b64encode(sig).decode().rstrip("=")

log = os.path.join(os.path.dirname(a.private), "issued.csv")
with open(log, "a") as f:
    f.write(f"{datetime.date.today()},{dev},{a.note.replace(',', ' ')}\n")
print(key)
