# LineageOS 24.0 (Android 17) for Apple iPad mini 4 Cellular (`j97` / `iPad5,2`)

> **Note:** This is the first experimental bring-up build (`userdebug`, SELinux `permissive`, software graphics `drmfb-composer` + `minigbm-upstream`). Before modifying partitions on the iPad, make a full backup of your data.

---

## 1. Technical base

- **Device:** Apple iPad mini 4 Cellular (`j97`, `iPad5,2`, SoC Apple A8 / `T7000`, `apple-4k`, **4 KB** memory pages)
- **System:** LineageOS 24.0 (Android 17, API 37, `CP2A.260605.016`)
- **Kernel:** `OrchardLinux/linux` (7.3-rc1, `orchard_apple4k_defconfig`, DTB `t7000-j97.dtb`) with Android patches:
  - `ANDROID-usb-gadget-configfs-Add-Uevent-to-notify-userspace.patch`
  - `ANDROID-mm-memfd-ashmem-shim-Introduce-shim-layer.patch` + `ANDROID-mm-shmem-Use-memfd-ashmem-shim-ioctl-handler.patch` (with the `ASHMEM_C` dependency for `MEMFD_ASHMEM_SHIM` removed)
  - `HACK: selinux: Force permissive when androidboot.selinux=permissive`
  - `#ifndef XT_DSCP_MASK` (`0xfc`) in `include/uapi/linux/netfilter/xt_ecn.h`
- **Early-boot ramdisk firmware:** `apple/j96-fwstart.z2fw` (Apple Z2 touch) and `apple/t7000-smartio.bin` are available before the `/vendor` partition is mounted, because the drivers load already from the initramfs.
- **Bootloader:** `OrchardLinux/m1n1` (`m1n1.bin` built with Clang + Rust `aarch64-unknown-none-softfloat`)
- **Android base:** `me-cafebabe-aosp-mainline` (`lineage-24.0`, `android_device_mainline_common`, `android_device_apple_snowcastle` as reference + patch `494663` on `packages/modules/Connectivity`)

---

## 2. Downloaded local files (`/home/user/projekty/lineage24-j97/`)

### Output images (`out/`, 3.1 GB total)
| File | Size | SHA-256 | Purpose |
| :--- | ---: | :--- | :--- |
| `j97-normal-LineageOS-24.0-20261210-UNOFFICIAL-j97.zip` | 954 MB | `82c02199e57904b6dfe91a0e52925c0e7158667939df6e7d59d00829d26f9bb3` | Full package of all output files |
| `m1n1-boot.bin` | 15 MB | `512130b8a706cfd7f3a00d7667390e7e065feb6200d40746ff0ff1417204a55d` | System boot payload (`m1n1 + cmdline + dtb + kernel + ramdisk`) |
| `m1n1-recovery.bin` | 27 MB | `870983f1a22016a86948a2fbd67fd337db9184d2968d4609ef324a949a8547fe` | Recovery boot payload |
| `system.img` | 1.9 GB | `2c1a79bc8e8e6c2227366c92c502e62b41408f92193526299c41a1e0f9ca79a5` | `/system` partition image (`ext4`) |
| `vendor.img` | 214 MB | `882da2cdca80200a7885adafa5a77fa9923cf0e292c8e9c2e2d412b93ea6dd7a` | `/vendor` partition image (`ext4`) |
| `dtb.img` | 34 KB | `31949460a6332bb5e8bb2ed83aa481524c472a8c18fb09ec28226dda00d0b14b` | Device Tree `t7000-j97.dtb` |
| `kernel` | 12 MB | `bf53be2aa1e3432546828f5fd0b0060ae158f6cbac7e7f45d42ed00c182a6308` | Kernel `Image.gz` |
| `ramdisk.img` | 1.7 MB | `3e052fb01459ebc3bf7096298573c2b7dbbd7a12da881272e6baf2f56967e457` | Android boot ramdisk (`asp.ko`, `apple_z2.ko`, early Z2/SIO firmware) |
| `ramdisk-recovery.img` | 15 MB | `57472dfc92e24822acbcfc165bc6a5c0a5d1ab18071d76dbcf61f75b3eb9f3d7` | Recovery ramdisk |

### Device tree, scripts and patches (full build reproducibility)
- `device-apple-j97/` (1.4 MB, also contains `prebuilts/m1n1.bin`) — complete `device/apple/j97` tree
- `patches/` (28 KB):
  - `orchard-kernel-android-j97.patch` — full diff against `OrchardLinux/linux`
  - `external-zstd-visibility.patch` — `//vendor:__subpackages__` visibility for `libzstd`
  - `connectivity-494663.patch` — `packages/modules/Connectivity` patch for 7.2+ kernels
  - `mainline-device-misc.xml` — local manifest without the conflicting `snowcastle`
- `scripts/` — GCP scripts (`setup_vm.sh`, `sync_and_prep.sh`, `prep_kernel_and_j97.sh`, `build_rom.sh`, `run_tmux.sh`)

---

## 3. Installation on iPad mini 4 Cellular 16 GB (scheme `normal`)

1. **Preparing space on the iPad (16 GB):**
   - Clean up iPadOS as much as possible from unneeded apps/data to free at least **~6 GiB** of space.
   - Jailbreak with `palera1n` and install `openssh` (via Sileo).
   - Use `OrchardLinux/resize-apfs` (or the `HoolockLinux` `resize APFS + gdisk` guide) to shrink the APFS container and create 4 GPT partitions with exact names (`c` in `gdisk`):
     - `system` (min. **2.2 GiB** — image is 1.9 GB)
     - `vendor` (min. **256 MiB** — image is 214 MB)
     - `metadata` (**16 MiB**)
     - `userdata` (min. **2 GiB** or the rest of free space)
2. **Booting Recovery and flashing images:**
   - Put the iPad into DFU mode and send the chain over USB: `checkm8 -> pongoOS -> m1n1-recovery.bin` (e.g. with `palera1n`/`irecovery`/`pongo` tools or per the `SETUP_pongoOS.md` guide).
   - In Lineage Recovery, perform **Factory Reset / Format data** (formats `userdata` and `metadata`).
   - Enter **`fastbootd`** mode in Recovery and flash the images:
     ```bash
     fastboot flash system /home/user/projekty/lineage24-j97/out/system.img
     fastboot flash vendor /home/user/projekty/lineage24-j97/out/vendor.img
     ```
3. **Booting Android:**
   - Put the iPad into DFU mode and send the **`out/m1n1-boot.bin`** file via `pongoOS`.
   - After boot, verify the `adb devices` / `adb shell` connection and check `dmesg` and `logcat`.
