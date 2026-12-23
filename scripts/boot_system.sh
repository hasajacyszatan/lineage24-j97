#!/usr/bin/env bash
# Boot LineageOS on iPad mini 4 (j97) through orchard's ibss route.
#
# This replaces the palera1n/Pongo path in boot_no_wifi_gpu.sh, which waits for
# DFU while the device may be in iBoot Recovery Mode. The ibss route works
# without iPadOS and does not depend on PongoOS starting.
#
# Default mode boots the current standalone artifacts from out/kernel-adbe-ov/
# (7.3.0-rc1+ with apple_adbe_drm T7000 overlay & format probe, plus matching
# ramdisk and DTB). Passing a monolithic m1n1 payload as $1 falls back to
# extracting kernel/ramdisk/DTB from that payload.
set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
ORCHARD="${ORCHARD:-/home/kamil/.local/bin/orchard}"
ADB="${ADB:-adb}"
PAYLOAD="${1:-}"
USB_LOCATION="${USB_LOCATION:-1-4}"
ASSET_DIR="${ASSET_DIR:-${XDG_CACHE_HOME:-$HOME/.cache}/j97-boot-assets}"
LOG="${LOG:-$ASSET_DIR/boot-system-$(date +%Y%m%d-%H%M%S).log}"

DEFAULT_KERNEL_FILE="$ROOT_DIR/out/kernel-adbe-ov/kernel"
DEFAULT_RAMDISK_FILE="$ROOT_DIR/out/kernel-adbe-ov/ramdisk.img"
DEFAULT_DTB_FILE="$ROOT_DIR/out/kernel-adbe-ov/dtb-j97-adbe.img"
DEFAULT_KERNEL_MD5="f56957a097689faabed53e9a55f83dff"
DEFAULT_RAMDISK_MD5="e47626953bbe0acfa8078e660a3b6253"
DEFAULT_DTB_MD5="5cb1f6b595e07a6a0a3001d3d16c02cc"

# Legacy 2026-12-18 monolithic m1n1 payload (used only when passed as $1).
KERNEL_MD5="f33626a6ee0830b873f8f9ed3e422430"
RAMDISK_MD5="77e82e59ae96f9e9452907257c637016"
DTB_MD5="3a43445dcf22d56b34a1e52d43e1ad66"
PAYLOAD_MD5="d02136115c0d5237948677acedf7ec32"

# Full bootargs from the successful ibss boot on 2026-12-18.
BOOTARGS='androidboot.init_fatal_reboot_target=recovery binder.devices=binder,hwbinder,vndbinder binder.impl=rust firmware_class.path=/vendor/firmware/ log_buf_len=4M loop.max_part=7 printk.devkmsg=on rw androidboot.boot_devices=any androidboot.fstab_suffix=normal androidboot.hardware=j97 androidboot.serialno=j97 androidboot.verifiedbootstate=orange androidboot.selinux=permissive androidboot.mount_firmware=false androidboot.mount_system=std_parts androidboot.mount_userdata=std_parts audit=0 panic=-1 console=tty0 sysctl.kernel.modprobe=/vendor/bin/modprobe_kernel'

for tool in "$ORCHARD" "$ADB"; do
    if [[ ! -x "$tool" ]] && ! command -v "$tool" >/dev/null 2>&1; then
        echo "Tool not available: $tool" >&2
        exit 1
    fi
done
if ! command -v python3 >/dev/null 2>&1; then
    echo "python3 is required to extract the boot assets" >&2
    exit 1
fi
if ! command -v sudo >/dev/null 2>&1; then
    echo "sudo is required for USB access" >&2
    exit 1
fi

mkdir -p "$ASSET_DIR"

if [[ -z "$PAYLOAD" ]]; then
    KERNEL_FILE="${KERNEL_OVERRIDE:-$DEFAULT_KERNEL_FILE}"
    RAMDISK_FILE="${RAMDISK_OVERRIDE:-$DEFAULT_RAMDISK_FILE}"
    DTB_FILE="${DTB_OVERRIDE:-$DEFAULT_DTB_FILE}"
    for f in "$KERNEL_FILE" "$RAMDISK_FILE" "$DTB_FILE"; do
        if [[ ! -s "$f" ]]; then
            echo "Boot asset missing or empty: $f" >&2
            exit 1
        fi
    done
    # Verify pinned MD5s for the default standalone files (skip when overridden).
    python3 - "$KERNEL_FILE" "$RAMDISK_FILE" "$DTB_FILE" \
        "$DEFAULT_KERNEL_FILE" "$DEFAULT_RAMDISK_FILE" "$DEFAULT_DTB_FILE" \
        "$DEFAULT_KERNEL_MD5" "$DEFAULT_RAMDISK_MD5" "$DEFAULT_DTB_MD5" <<'PY'
import hashlib, struct, sys

kf, rf, df, dkf, drf, ddf, wk, wr, wd = sys.argv[1:]
def md5_file(p):
    h = hashlib.md5()
    with open(p, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

for label, path, dpath, want in [
    ("kernel", kf, dkf, wk),
    ("ramdisk", rf, drf, wr),
    ("dtb", df, ddf, wd),
]:
    got = md5_file(path)
    if path == dpath and got != want:
        raise SystemExit(f"{label}: unexpected md5 {got}, expected {want} ({path})")
    print(f"{label}: {path} md5 {got}")

dtb = open(df, "rb").read()
magic, total, off_struct, off_strings, _, _, _, _, _, size_struct = struct.unpack(">10I", dtb[:40])
if magic != 0xd00dfeed or total > len(dtb):
    raise SystemExit(f"invalid DTB header in {df}")
block = dtb[off_struct:off_struct + size_struct]
strings = dtb[off_strings:]
def string_at(off):
    end = strings.find(b"\0", off)
    return strings[off:end].decode("utf-8", "replace")
compat = None
i = 0
while i + 8 <= len(block):
    tag = struct.unpack(">I", block[i:i + 4])[0]
    i += 4
    if tag == 1:
        end = block.find(b"\0", i)
        if end < 0:
            break
        i = (end + 1 + 3) & ~3
    elif tag == 2:
        pass
    elif tag == 3:
        length, name_off = struct.unpack(">II", block[i:i + 8])
        i += 8
        value = block[i:i + length]
        i = (i + length + 3) & ~3
        if string_at(name_off) == "compatible":
            compat = value.split(b"\0")[0].decode("utf-8", "replace")
            break
    elif tag == 9:
        break
    else:
        break
if compat != "apple,j97":
    raise SystemExit(f"DTB {df} is for {compat!r}, expected 'apple,j97'")
PY
    echo "Mode:    default standalone (out/kernel-adbe-ov)"
else
    if [[ ! -s "$PAYLOAD" ]]; then
        echo "Boot payload missing or empty: $PAYLOAD" >&2
        exit 1
    fi
    # Extract kernel.gz, ramdisk.cpio.gz and the apple,j97 DTB from the payload.
    # Offsets/MD5s are pinned so a changed payload fails loudly instead of booting
    # with the wrong device tree (the old j71 DTB caused the black screen).
    python3 - "$PAYLOAD" "$ASSET_DIR" "$PAYLOAD_MD5" "$KERNEL_MD5" "$RAMDISK_MD5" "$DTB_MD5" <<'PY'
import hashlib
import os
import struct
import sys

payload, outdir, want_payload, want_kernel, want_ramdisk, want_dtb = sys.argv[1:]

data = open(payload, "rb").read()
def md5(blob):
    return hashlib.md5(blob).hexdigest()

if md5(data) != want_payload:
    raise SystemExit(
        f"unexpected payload md5 {md5(data)}, expected {want_payload}; "
        "update the pinned offsets/MD5s in this script")

def write_asset(name, offset, size, want):
    blob = data[offset:offset + size]
    if len(blob) != size or md5(blob) != want:
        raise SystemExit(
            f"{name}: bad slice at 0x{offset:x} size {size} "
            f"(md5 {md5(blob)}, expected {want})")
    path = os.path.join(outdir, name)
    with open(path, "wb") as f:
        f.write(blob)
    print(f"{name}: 0x{offset:x} +{size} md5 {want}")
    return path

write_asset("kernel.gz", 0x63a2d2, 12898664, want_kernel)
write_asset("ramdisk.cpio.gz", 0x128743a, 1722681, want_ramdisk)

# Device tree blob: verify it is really for apple,j97 before handing it to m1n1.
dtb_offset = 0x39e146
magic, total, off_struct, off_strings, _, _, _, _, _, _ = struct.unpack(
    ">10I", data[dtb_offset:dtb_offset + 40])
if magic != 0xd00dfeed or total <= 0 or dtb_offset + total > len(data):
    raise SystemExit(f"invalid DTB header at 0x{dtb_offset:x}")
dtb = data[dtb_offset:dtb_offset + total]

def align4(n):
    return (n + 3) & ~3

def read_compatible(blob):
    _, _, off_struct, off_strings, _, _, _, _, _, size_struct = struct.unpack(
        ">10I", blob[:40])
    block = blob[off_struct:off_struct + size_struct]
    strings = blob[off_strings:]
    def string_at(off):
        end = strings.find(b"\0", off)
        return strings[off:end].decode("utf-8", "replace")
    i = 0
    while i + 8 <= len(block):
        tag = struct.unpack(">I", block[i:i + 4])[0]
        i += 4
        if tag == 1:  # BEGIN_NODE
            end = block.find(b"\0", i)
            if end < 0:
                break
            i = align4(end + 1)
        elif tag == 2:  # END_NODE
            pass
        elif tag == 3:  # PROP
            length, name_off = struct.unpack(">II", block[i:i + 8])
            i += 8
            value = block[i:i + length]
            i = align4(i + length)
            if string_at(name_off) == "compatible":
                return value.split(b"\0")[0].decode("utf-8", "replace")
        elif tag == 9:  # END
            break
        else:
            break
    return None

compatible = read_compatible(dtb)
if compatible != "apple,j97":
    raise SystemExit(
        f"DTB at 0x{dtb_offset:x} is for {compatible!r}, expected 'apple,j97'")
write_asset("dtb-j97.img", dtb_offset, total, want_dtb)
PY
    KERNEL_FILE="${KERNEL_OVERRIDE:-$ASSET_DIR/kernel.gz}"
    RAMDISK_FILE="${RAMDISK_OVERRIDE:-$ASSET_DIR/ramdisk.cpio.gz}"
    DTB_FILE="${DTB_OVERRIDE:-$ASSET_DIR/dtb-j97.img}"
    echo "Payload: $PAYLOAD"
fi
echo "Assets:  $ASSET_DIR"
echo "Log:     $LOG"

device_mode() {
    sudo -n "$ORCHARD" devices 2>/dev/null |
        awk -v loc="$USB_LOCATION" '$4 == loc {print $2; exit}'
}

mode="$(device_mode)"
if [[ -z "$mode" ]]; then
    echo "No device at $USB_LOCATION." >&2
    echo "Connect the iPad and put it in DFU: hold Home+Power ~10 s," >&2
    echo "release Power and keep holding Home ~10 s." >&2
    deadline=$((SECONDS + 180))
    while [[ -z "$mode" && $SECONDS -lt $deadline ]]; do
        sleep 2
        mode="$(device_mode)"
    done
fi

if [[ "$mode" == "recovery" ]]; then
    echo "Device is in recovery; asking orchard to enter DFU."
    sudo -n "$ORCHARD" --location "$USB_LOCATION" dfu enter --wait 180
    mode="$(device_mode)"
fi

if [[ "$mode" != "dfu" ]]; then
    echo "Expected DFU at $USB_LOCATION, got '${mode:-none}'." >&2
    echo "Put the iPad in DFU with the button sequence and retry." >&2
    exit 1
fi

echo "Starting m1n1 via ibss with the apple,j97 DTB..."
set +e
echo "Kernel:  $KERNEL_FILE"
echo "Ramdisk: $RAMDISK_FILE"
echo "DTB:     $DTB_FILE"
sudo -n "$ORCHARD" --location "$USB_LOCATION" run --ibss \
    --kernel "$KERNEL_FILE" \
    --dtb "$DTB_FILE" \
    --initramfs "$RAMDISK_FILE" \
    --bootargs "$BOOTARGS" \
    --timeout 180 2>&1 | tee "$LOG"
orchard_rc=${PIPESTATUS[0]}
set -e

# orchard only watches DFU/recovery/Pongo/m1n1/Linux USB modes. On this setup
# ADB appears while the device is no longer in any of those modes, so exit 11
# ("did not show up in linux mode in time") can still be a successful boot.
if [[ $orchard_rc -ne 0 ]]; then
    echo "orchard run exited $orchard_rc; checking ADB before declaring failure."
fi

echo "Waiting for ADB..."
adb_ready=0
for _ in $(seq 1 60); do
    if "$ADB" devices -l 2>/dev/null | grep -q 'device:j97'; then
        adb_ready=1
        break
    fi
    sleep 2
done
if [[ $adb_ready -ne 1 ]]; then
    echo "ADB device j97 did not appear; boot failed. See $LOG" >&2
    exit 1
fi

echo "Waiting for sys.boot_completed..."
boot_completed=0
for _ in $(seq 1 60); do
    value="$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
    if [[ "$value" == "1" ]]; then
        boot_completed=1
        break
    fi
    sleep 2
done
if [[ $boot_completed -ne 1 ]]; then
    echo "ADB is up but sys.boot_completed never became 1. See $LOG" >&2
    exit 1
fi

"$ADB" devices -l
echo "Boot completed. Note: UI crash-loop checks are separate from this script."
