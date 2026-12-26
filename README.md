# LineageOS 24.0 for iPad mini 4 Cellular (`j97` / `iPad5,2`)

Experimental **tethered** port of **LineageOS 24.0 (Android 17)** for **Apple iPad mini 4 Cellular** (`j97`, `iPad5,2`, Apple A8 / `T7000`, 2 GB RAM, 4 KB pages), running on **OrchardLinux 7.3+** with hardware PowerVR A8 Vulkan (Orchard Mesa + ANGLE), `drmfb-composer3`, `minigbm-upstream`, and Apple VXD stateless H.264 decode.

> Proprietary Apple/Broadcom firmware blobs and build outputs (`out/`, `firmware-j97/`, `device-apple-j97/prebuilts/firmware/`) are excluded from this repository and its GitHub Releases.

See **[`INSTALL.md`](INSTALL.md)** for full step-by-step installation instructions.

## Highlights
- **SoC / Device:** Apple A8 (`T7000`), 2 cores @ 1512 MHz, 2 GB RAM + zram, 1536×2048 display
- **Kernel:** `OrchardLinux/linux` 7.3-rc1+ with Android patches, `apple_adbe_drm` T7000 overlay & zero-copy scanout, A8 VM slot reclaim, VXD dma-sg, and Z2 touch watchdog
- **Graphics:** Orchard Mesa Vulkan HAL (`vulkan.imagination.so`) + ANGLE + `drmfb-composer3` (`BGRA_8888` zero-copy)
- **Wi-Fi / Touch / Video:** Broadcom BCM4350 (`brcmfmac`), Apple Z2 touch (`apple_z2.ko`), VXD H.264 (`v4l2_codec2`)
- **Bootloader:** `OrchardLinux/m1n1` via `orchard run --ibss` (`scripts/boot_system.sh`)

## Repository Layout
```text
device-apple-j97/     # LineageOS 24.0 device tree, BoardConfig.mk, device.mk, init rc, kernel fragment
patches/              # Kernel, Orchard Mesa, ANGLE, minigbm, Skia, Connectivity, drmfb-composer3, v4l2_codec2 patches
scripts/              # VM setup, sync, kernel/m1n1 build, firmware fetch/apply, and tethered boot scripts
app/ & native/        # Android booter app sources (standalone repo: j97-booter)
INSTALL.md            # Step-by-step installation guide
guide.md              # Partition layout and technical base reference
AGENTS.md             # Working rules and build machine layout
notes.md              # Engineering notebook, measurements, and debugging history
```

## Quick Start
### 1. Fetch & apply Apple A8 firmware
```bash
./scripts/fetch_and_apply_firmware.sh
# Inject into ramdisk and vendor.img (creates .bak backups)
./scripts/fetch_and_apply_firmware.sh --skip-fetch --apply-ramdisk out/ramdisk.img
gunzip -k out/vendor.img.gz
./scripts/fetch_and_apply_firmware.sh --skip-fetch --apply-vendor-img out/vendor.img
```

### 2. Tethered boot (DFU)
```bash
./scripts/boot_system.sh
```

## Credits
Built on [LineageOS](https://github.com/LineageOS), [OrchardLinux](https://github.com/OrchardLinux), and `me-cafebabe-aosp-mainline`.
