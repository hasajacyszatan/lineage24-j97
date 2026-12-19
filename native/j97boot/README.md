# libj97boot.so

`libj97boot.so` is the native helper behind J97 Booter. It is built from our
own C sources with the Android NDK (`aarch64-linux-android`, Bionic, no
glibc, no libudev) and packaged as `app/src/main/jniLibs/arm64-v8a/libj97boot.so`.
It is **not** a bundled copy of the `orchard` binary; the Orchard command
line surface (`devices`, `dfu enter`, `run --ibss`) is reimplemented from
Orchard's source logic so that it can run inside an Android app through
`su`.

## Upstream source and license

The USB discovery, DFU transfer ordering, recovery protocol and ibss stage
logic were derived from:

- Repository: <https://github.com/OrchardLinux/tools>
- Commit: `671b12fcabdbcb51b2aef3c84ed62e6c84af3f13` (2026-12-18)
- License: GPL-2.0-or-later (see upstream `LICENSE`)

Reference files examined:

- `crates/usb/src/dfu.rs` — DFU blocks (`0x800`), 16-byte suffix with raw
  CRC32, `GETSTATUS` busy/idle handling, closing `DNLOAD`, reset.
- `crates/usb/src/wire.rs` — control-transfer request types.
- `crates/runtime/src/ibss.rs` — `dfu enter` and `run --ibss` stages.
- `crates/cli/src/commands/{devices,dfu,run,install}.rs` — CLI behavior.
- The recovery control protocol follows `libirecovery` (`0x41`/`0x40` control
  requests, `0x8000` bulk chunks, ZLP on 512-byte boundaries, `devicetree`,
  `firmware`, `bootx`).

`native/j97boot/j97boot.c` is therefore licensed under
`GPL-2.0-or-later` (SPDX header in the file).

## CLI contract

```text
libj97boot.so devices --json
libj97boot.so dfu-enter --location <loc> --wait 180 --cache <boot-cache-dir>
libj97boot.so run-ibss --location <loc> --cache <boot-cache-dir> \
    --kernel <kernel.gz> --dtb <dtb-j97.img> --initramfs <ramdisk.cpio.gz> \
    --bootargs "<BOOTARGS>" --timeout 180
```

Output is JSON Lines on stdout (`stage`, `done`, `error`). Exit code `0`
means full success, `11` means m1n1 was sent/started but the device moved to
ADB instead of a watched USB mode (normal for this boot path), and any other
non-zero code is a failure.

`devices --json` scans `/sys/bus/usb/devices` and reports Apple DFU
(`05ac:1227`), recovery (`05ac:1281`) and Google ADB (`18d1:*`) devices.

## Prepared boot-cache assets (current limitation)

The original Orchard `run --ibss` flow also contains the checkm8/Gaster boot
ROM exploit and the full Apple iBoot firmware patching/packing pipeline. That
pipeline is not ported to this C helper. `run-ibss` therefore expects the
prepared ibss-route artifacts in `<boot-cache-dir>/ibss/` (they can be
imported by the app):

- `ibss.img4` or `ibss.raw` (required) — patched iBSS sent over DFU
- `ibec.img4` or `ibec.raw` (optional) — patched iBEC sent over DFU
- `devicetree` / `devicetree.img4` (optional; falls back to `--dtb`)
- `trustcache` / `trustcache.img4` (optional) — sent before m1n1
- `kernelcache`, `restore`, `m1n1.macho`, `m1n1-restore` or `linux`
  (required) — m1n1/restore image sent with `bootx`
- `firmware*` (optional) — extra recovery firmware payloads, each sent with
  the `firmware` command

If the boot ROM has not already been pwned, the DFU upload stage fails with
code `6` and explains that Gaster is required. This is a real functional gap
compared with `scripts/boot_system.sh` plus a full Orchard binary and is
documented in `notes.md`.
