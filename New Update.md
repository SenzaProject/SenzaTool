# Senza Tools (next)

## New: Fix Hotspot and Fix NFC
Toolkit → Jaringan → Fix Hotspot and Fix NFC. Fix hotspot / NFC not working when SELinux is Enforcing.

---

# Senza Tools 1.2.2

## New: Advanced Menu
Placed after Tools.

1. Touch Sampling Rate Test
   Measures touch sampling rate up to 250 Hz (current, peak, and average).
2. Idle RAM
   RAM breakdown, idle RAM measurement, one-tap cleaning, and top RAM-consuming apps.
3. DRAM
   View DRAM frequency nodes and set minimum/maximum limits.
   Optional apply-on-boot and restore to default.
4. Unreal Engine Graphics
   Auto-detects Unreal Engine games.
   Presets: Smooth, Balanced, HD, Ultra, with optional FPS limit.
   Original config is backed up and can be restored.
5. Color Grading
   Presets plus saturation, contrast, and RGB controls.
   Auto-revert if not confirmed.
6. Game Focus
   Focus on 1 Application/Game.

## UI Overhaul
- Toolkit, Tools, and Advanced now use a clean grouped menu with an icon for every feature.
- Power menu moved to an always-visible icon at the top right.
- "Power" tab removed from Toolkit.
- Device and Analyzer tabs now have icons.
- Fixed the "Re-detect" button being cut off in Tools → Access.

## Root
- DRAM and Color Grading settings can be re-applied automatically after reboot.

---

# Senza Tools 1.2.1

1. USB Detection + BROM Handshake + SoC Identification
2. Download Agent (DA) Support
3. Read Scatter File / Partition Table
4. Single Partition Flashing:
   (boot, lk, logo, vbmeta, vbmeta_system, vbmeta_vendor, vendor_boot, etc.) + checksum verification.
5. Full Firmware Flashing:
   Flash the entire firmware at once using a scatter file.

Non Root
- Fixed SenzaTool not being detected on Shizuku.
