# LineageOS 24.0 (Android 17) dla Apple iPad mini 4 Cellular (`j97` / `iPad5,2`)

> **Uwaga:** Jest to pierwszy eksperymentalny build bring-up (`userdebug`, SELinux `permissive`, grafika programowa `drmfb-composer` + `minigbm-upstream`). Przed modyfikacją partycji na iPadzie wykonaj pełną kopię zapasową danych.

---

## 1. Baza techniczna

- **Urządzenie:** Apple iPad mini 4 Cellular (`j97`, `iPad5,2`, SoC Apple A8 / `T7000`, `apple-4k`, strony pamięci **4 KB**)
- **System:** LineageOS 24.0 (Android 17, API 37, `CP2A.260605.016`)
- **Kernel:** `OrchardLinux/linux` (7.3-rc1, `orchard_apple4k_defconfig`, DTB `t7000-j97.dtb`) z łatkami Androida:
  - `ANDROID-usb-gadget-configfs-Add-Uevent-to-notify-userspace.patch`
  - `ANDROID-mm-memfd-ashmem-shim-Introduce-shim-layer.patch` + `ANDROID-mm-shmem-Use-memfd-ashmem-shim-ioctl-handler.patch` (z usuniętą zależnością `ASHMEM_C` dla `MEMFD_ASHMEM_SHIM`)
  - `HACK: selinux: Force permissive when androidboot.selinux=permissive`
  - `#ifndef XT_DSCP_MASK` (`0xfc`) w `include/uapi/linux/netfilter/xt_ecn.h`
- **Firmware w ramdisku wczesnego startu:** `apple/j96-fwstart.z2fw` (dotyk Apple Z2) i `apple/t7000-smartio.bin` są dostępne przed zamontowaniem partycji `/vendor`, bo sterowniki ładują się już w initramfs.
- **Bootloader:** `OrchardLinux/m1n1` (`m1n1.bin` skompilowany z Clanga + Rusta `aarch64-unknown-none-softfloat`)
- **Baza Androida:** `me-cafebabe-aosp-mainline` (`lineage-24.0`, `android_device_mainline_common`, wzorzec `android_device_apple_snowcastle` + patch `494663` na `packages/modules/Connectivity`)

---

## 2. Pobrane pliki lokalne (`/home/user/projekty/lineage24-j97/`)

### Obrazy wyjściowe (`out/`, łącznie 3,1 GB)
| Plik | Rozmiar | SHA-256 | Przeznaczenie |
| :--- | ---: | :--- | :--- |
| `j97-normal-LineageOS-24.0-20261210-UNOFFICIAL-j97.zip` | 954 MB | `82c02199e57904b6dfe91a0e52925c0e7158667939df6e7d59d00829d26f9bb3` | Pełna paczka wszystkich plików wyjściowych |
| `m1n1-boot.bin` | 15 MB | `512130b8a706cfd7f3a00d7667390e7e065feb6200d40746ff0ff1417204a55d` | Payload rozruchowy systemu (`m1n1 + cmdline + dtb + kernel + ramdisk`) |
| `m1n1-recovery.bin` | 27 MB | `870983f1a22016a86948a2fbd67fd337db9184d2968d4609ef324a949a8547fe` | Payload rozruchowy Recovery |
| `system.img` | 1,9 GB | `2c1a79bc8e8e6c2227366c92c502e62b41408f92193526299c41a1e0f9ca79a5` | Obraz partycji `/system` (`ext4`) |
| `vendor.img` | 214 MB | `882da2cdca80200a7885adafa5a77fa9923cf0e292c8e9c2e2d412b93ea6dd7a` | Obraz partycji `/vendor` (`ext4`) |
| `dtb.img` | 34 KB | `31949460a6332bb5e8bb2ed83aa481524c472a8c18fb09ec28226dda00d0b14b` | Device Tree `t7000-j97.dtb` |
| `kernel` | 12 MB | `bf53be2aa1e3432546828f5fd0b0060ae158f6cbac7e7f45d42ed00c182a6308` | Jądro `Image.gz` |
| `ramdisk.img` | 1,7 MB | `3e052fb01459ebc3bf7096298573c2b7dbbd7a12da881272e6baf2f56967e457` | Ramdisk startowy Androida (`asp.ko`, `apple_z2.ko`, wczesne firmware Z2/SIO) |
| `ramdisk-recovery.img` | 15 MB | `57472dfc92e24822acbcfc165bc6a5c0a5d1ab18071d76dbcf61f75b3eb9f3d7` | Ramdisk Recovery |

### Drzewo urządzenia, skrypty i patche (pełna odtwarzalność buildu)
- `device-apple-j97/` (1,4 MB, zawiera też `prebuilts/m1n1.bin`) — kompletne drzewo `device/apple/j97`
- `patches/` (28 KB):
  - `orchard-kernel-android-j97.patch` — kompletny diff na `OrchardLinux/linux`
  - `external-zstd-visibility.patch` — visibility `//vendor:__subpackages__` dla `libzstd`
  - `connectivity-494663.patch` — patch `packages/modules/Connectivity` dla kerneli 7.2+
  - `mainline-device-misc.xml` — lokalny manifest bez kolidującego `snowcastle`
- `scripts/` — skrypty dla GCP (`setup_vm.sh`, `sync_and_prep.sh`, `prep_kernel_and_j97.sh`, `build_rom.sh`, `run_tmux.sh`)

---

## 3. Instalacja na iPad mini 4 Cellular 16 GB (schemat `normal`)

1. **Przygotowanie miejsca na iPadzie (16 GB):**
   - Wyczyść maksymalnie iPadOS ze zbędnych aplikacji/danych, aby odzyskać co najmniej **~6 GiB** wolnego miejsca.
   - Wykonaj jailbreak `palera1n` i zainstaluj `openssh` (przez Sileo).
   - Użyj `OrchardLinux/resize-apfs` (lub poradnika `HoolockLinux` `resize APFS + gdisk`), aby zmniejszyć kontener APFS i utworzyć 4 partycje GPT o dokładnych nazwach (`c` w `gdisk`):
     - `system` (min. **2,2 GiB** — obraz ma 1,9 GB)
     - `vendor` (min. **256 MiB** — obraz ma 214 MB)
     - `metadata` (**16 MiB**)
     - `userdata` (min. **2 GiB** lub reszta wolnego miejsca)
2. **Uruchomienie Recovery i wgranie obrazów:**
   - Wprowadź iPada w DFU i wyślij po USB łańcuch `checkm8 -> pongoOS -> m1n1-recovery.bin` (np. narzędziami `palera1n`/`irecovery`/`pongo` lub wg poradnika `SETUP_pongoOS.md`).
   - W Lineage Recovery wykonaj **Factory Reset / Format data** (sformatuje `userdata` i `metadata`).
   - Przejdź do trybu **`fastbootd`** w Recovery i wgraj obrazy:
     ```bash
     fastboot flash system /home/user/projekty/lineage24-j97/out/system.img
     fastboot flash vendor /home/user/projekty/lineage24-j97/out/vendor.img
     ```
3. **Uruchomienie systemu Android:**
   - Wprowadź iPada w DFU i wyślij przez `pongoOS` plik **`out/m1n1-boot.bin`**.
   - Po starcie sprawdź połączenie `adb devices` / `adb shell` oraz `dmesg` i `logcat`.
