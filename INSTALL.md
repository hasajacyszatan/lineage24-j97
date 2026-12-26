# Installation Guide — LineageOS 24.0 on iPad mini 4 Cellular (`j97` / `iPad5,2`)

> [!WARNING]
> This is an experimental **tethered** bring-up build (`userdebug`, SELinux `permissive`).
> **Back up all data** before resizing APFS or modifying GPT partitions on the iPad.

---

## 1. Requirements

- **Device:** Apple iPad mini 4 Cellular (`j97`, `iPad5,2`, Apple A8 / `T7000`, 4 KB pages).
- **Host PC (Linux x86_64):**
  - `orchard` (`~/.local/bin/orchard` or in `PATH`)
  - `adb` and `fastboot`
  - `python3`, `sudo`, `curl`, `cpio`, `gzip`
  - USB udev rules (`orchard setup usb`)
- **Release assets placed in `out/` (or `out/kernel-adbe-ov/` for standalone boot):**
  - `kernel` (`OrchardLinux/linux` 7.3+ kernel image)
  - `dtb-j97-adbe.img` (`apple,j97` device tree with T7000 ADBE overlay support)
  - `ramdisk.img` (boot ramdisk — firmware stripped in public release)
  - `ramdisk-recovery.img` (recovery ramdisk)
  - `system.img.gz` (compressed `ext4` system image)
  - `vendor.img.gz` (compressed `ext4` vendor image — firmware stripped in public release)

---

## 2. Fetch and Apply Apple A8 Firmware

This repository and its GitHub Releases **do not redistribute** proprietary Apple firmware. Extract it locally with [`scripts/fetch_and_apply_firmware.sh`](scripts/fetch_and_apply_firmware.sh) (`orchard fw build --type peripheral`):

```bash
./scripts/fetch_and_apply_firmware.sh
```

Files saved to `firmware-j97/apple/` (gitignored):
- `j96-fwstart.z2fw` (Apple Z2 touch — required in ramdisk & `/vendor/firmware/apple/`)
- `t7000-smartio.bin` (SmartIO — required in ramdisk & `/vendor/firmware/apple/`)
- `gfx-t7000.bin`, `gfx-t7000-border.bin` (PowerVR A8 GPU)
- `j96-oscar.bin` (M8 motion coprocessor)
- `vxd-fsa.bin` (Apple VXD H.264 decoder)

### Apply firmware

Decompress `vendor.img.gz` first (`gunzip -k out/vendor.img.gz`), then inject firmware:

```bash
# Inject into ramdisk (preserves /dev/* nodes and saves a .bak backup)
./scripts/fetch_and_apply_firmware.sh --skip-fetch --apply-ramdisk out/ramdisk.img

# Inject into vendor.img (loop-mount, saves a .bak backup)
./scripts/fetch_and_apply_firmware.sh --skip-fetch --apply-vendor-img out/vendor.img

# Or push directly to a live booted iPad over ADB:
./scripts/fetch_and_apply_firmware.sh --skip-fetch --apply-adb
```

Re-compress `vendor.img` (`gzip -9 -k -f out/vendor.img`) if flashing the compressed image.

---

## 3. Partition Layout (Dual-Boot Alongside Shrunk APFS)

1. Free at least **~6 GiB** of space in iPadOS and shrink the APFS container (e.g. with `OrchardLinux/resize-apfs` or `gdisk`).
2. Create 4 GPT partitions with exact labels:
   - `system` (min. **2.2 GiB**)
   - `vendor` (min. **256 MiB**)
   - `metadata` (**16 MiB**)
   - `userdata` (min. **2 GiB** or remaining free space)
3. See [`guide.md`](guide.md) for the full layout reference.

---

## 4. Flash `system.img` and `vendor.img`

1. Put the iPad into **DFU mode** and boot recovery (`./scripts/boot_recovery.sh`).
2. Format `metadata` and `userdata` (`Factory Reset / Format data` in Lineage Recovery).
3. Enter **`fastbootd`** and flash:
   ```bash
   gunzip -k out/system.img.gz
   gunzip -k out/vendor.img.gz
   fastboot flash system out/system.img
   fastboot flash vendor out/vendor.img
   ```

---

## 5. Tethered Boot

Put the iPad into **DFU mode** (hold `Home + Power` ~10 s, release `Power`, keep holding `Home` ~10 s) and run:

```bash
# Default standalone assets from out/kernel-adbe-ov/
KERNEL_OVERRIDE=out/kernel RAMDISK_OVERRIDE=out/ramdisk.img DTB_OVERRIDE=out/dtb-j97-adbe.img ./scripts/boot_system.sh
```

Verify with `adb devices -l` and `adb shell getprop sys.boot_completed` (expected: `1`).
