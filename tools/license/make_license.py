#!/usr/bin/env python3
"""Buat kunci lisensi Senza Tools Pro untuk satu perangkat pembeli, dengan masa berlaku.

Contoh:
  python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --months 1  --note "Budi, 1 bulan"
  python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --months 6
  python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --months 12
  python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --days 3        # uji coba
  python3 tools/license/make_license.py ABCD-EFGH-JKLM-NPQR --lifetime
Perpanjangan sebelum langganan lama habis: tambahkan --start <tanggal berakhir lama> (YYYY-MM-DD)
supaya sisa waktu tidak hilang. Hasil (SP2-...) dikirim ke pembeli lewat WhatsApp.
"""
import argparse, base64, calendar, datetime as dt, os, sys
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ALPHABET = set("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")


def add_months(d, m):
    y = d.year + (d.month - 1 + m) // 12
    mo = (d.month - 1 + m) % 12 + 1
    return dt.date(y, mo, min(d.day, calendar.monthrange(y, mo)[1]))


ap = argparse.ArgumentParser()
ap.add_argument("device_id")
g = ap.add_mutually_exclusive_group(required=True)
g.add_argument("--months", type=int, help="lama langganan dalam bulan (1, 6, 12)")
g.add_argument("--days", type=int, help="lama dalam hari (uji coba)")
g.add_argument("--lifetime", action="store_true", help="tanpa batas (berlaku sampai 2099-12-31)")
ap.add_argument("--start", help="tanggal mulai YYYY-MM-DD (default: hari ini UTC)")
ap.add_argument("--private", default=os.path.expanduser("~/.senza-license/private.pem"))
ap.add_argument("--note", default="")
a = ap.parse_args()
a.private = os.path.abspath(os.path.expanduser(a.private))

dev = "".join(c for c in a.device_id if c.isalnum()).upper()
if len(dev) != 16 or not set(dev) <= ALPHABET:
    sys.exit("ID perangkat tidak valid: harus 16 karakter (A-Z tanpa I/O, angka 2-9), contoh ABCD-EFGH-JKLM-NPQR")

start = dt.date.fromisoformat(a.start) if a.start else dt.datetime.now(dt.timezone.utc).date()
if a.lifetime:
    expiry, plan = dt.date(2099, 12, 31), "lifetime"
elif a.months:
    if a.months < 1:
        sys.exit("--months harus >= 1")
    expiry, plan = add_months(start, a.months), f"{a.months} bulan"
else:
    if a.days < 1:
        sys.exit("--days harus >= 1")
    expiry, plan = start + dt.timedelta(days=a.days), f"{a.days} hari"
ymd = expiry.strftime("%Y%m%d")

with open(a.private, "rb") as f:
    priv = serialization.load_pem_private_key(f.read(), password=None)
sig = priv.sign(f"SENZATOOLS-PRO|{dev}|{ymd}".encode(), ec.ECDSA(hashes.SHA256()))  # DER
key = "SP2-" + ymd + "-" + base64.urlsafe_b64encode(sig).decode().rstrip("=")

log = os.path.join(os.path.dirname(a.private), "issued.csv")
with open(log, "a") as f:
    f.write(f"{dt.date.today()},{dev},{plan},{expiry},{a.note.replace(',', ' ')}\n")
print(f"Berlaku sampai {expiry.isoformat()} ({plan})", file=sys.stderr)
print(key)
