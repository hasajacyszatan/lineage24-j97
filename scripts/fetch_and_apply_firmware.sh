#!/usr/bin/env bash
# Fetch Apple A8 (T7000 / j97) peripheral firmware via Orchard and optionally
# apply it to a ramdisk, a vendor.img image, or a live booted iPad mini 4 over ADB.
#
# Apple proprietary firmware blobs are NEVER stored in git or public releases.
#
# Usage:
#   ./scripts/fetch_and_apply_firmware.sh
#   ./scripts/fetch_and_apply_firmware.sh --apply-ramdisk out/ramdisk.img
#   ./scripts/fetch_and_apply_firmware.sh --apply-vendor-img out/vendor.img
#   ./scripts/fetch_and_apply_firmware.sh --apply-adb
#
# Options:
#   --out DIR               Target firmware directory (default: ./firmware-j97)
#   --apply-ramdisk FILE    Inject firmware into an existing ramdisk (creates .bak)
#   --apply-vendor-img IMG  Loop-mount IMG and copy firmware into /firmware (creates .bak)
#   --apply-adb             Push firmware to /vendor/firmware/ on a live device via adb
#   --skip-fetch            Reuse existing files in --out (skip orchard fw build)
#   -h, --help              Show this help
set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
ORCHARD="${ORCHARD:-}"
ADB="${ADB:-adb}"
MODEL="${MODEL:-j97}"
FW_DIR="$ROOT_DIR/firmware-j97"
APPLY_RAMDISK=""
APPLY_VENDOR_IMG=""
APPLY_ADB=0
SKIP_FETCH=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --out) FW_DIR="$2"; shift 2 ;;
        --apply-ramdisk) APPLY_RAMDISK="$2"; shift 2 ;;
        --apply-vendor-img) APPLY_VENDOR_IMG="$2"; shift 2 ;;
        --apply-adb) APPLY_ADB=1; shift ;;
        --skip-fetch) SKIP_FETCH=1; shift ;;
        -h|--help) sed -n '2,20p' "${BASH_SOURCE[0]}"; exit 0 ;;
        *) echo "Unknown option: $1" >&2; exit 1 ;;
    esac
done

if [[ -z "$ORCHARD" ]]; then
    if command -v orchard >/dev/null 2>&1; then
        ORCHARD="$(command -v orchard)"
    elif [[ -x "$HOME/.local/bin/orchard" ]]; then
        ORCHARD="$HOME/.local/bin/orchard"
    fi
fi

APPLE_FILES=(
    j96-fwstart.z2fw
    t7000-smartio.bin
    gfx-t7000.bin
    gfx-t7000-border.bin
    j96-oscar.bin
    vxd-fsa.bin
)
REQUIRED_APPLE=(
    j96-fwstart.z2fw
    t7000-smartio.bin
)

STAGE_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGE_DIR"' EXIT

mkdir -p "$FW_DIR/apple"

if [[ "$SKIP_FETCH" -eq 0 ]]; then
    if [[ -z "$ORCHARD" || ! -x "$ORCHARD" ]]; then
        echo "ERROR: 'orchard' not found. Install it or set ORCHARD=/path/to/orchard." >&2
        exit 1
    fi
    echo "[1/3] Fetching peripheral firmware for '$MODEL' via orchard..."
    set +e
    "$ORCHARD" fw build --type peripheral --skip-unsupported --out "$STAGE_DIR" "$MODEL"
    rc=$?
    set -e
    if [[ $rc -ne 0 ]]; then
        echo "WARN: orchard exited with code $rc; verifying extracted T7000 files..."
    fi
    copied=0
    for f in "${APPLE_FILES[@]}"; do
        src="$(find "$STAGE_DIR" -type f -name "$f" -print -quit)"
        if [[ -n "$src" ]]; then
            cp -f "$src" "$FW_DIR/apple/$f"
            copied=$((copied + 1))
        fi
    done
    echo "      Copied $copied firmware file(s) into $FW_DIR/apple."
else
    echo "[1/3] Skipping fetch; using existing files in $FW_DIR."
fi

echo "[2/3] Verifying extracted firmware files..."
missing_req=0
for f in "${REQUIRED_APPLE[@]}"; do
    if [[ ! -s "$FW_DIR/apple/$f" ]]; then
        echo "ERROR: Required firmware missing: $FW_DIR/apple/$f" >&2
        missing_req=1
    fi
done
if [[ "$missing_req" -ne 0 ]]; then
    exit 1
fi
(cd "$FW_DIR" && find . -type f | sort | xargs sha256sum)

copy_fw() {
    local dst="$1"
    local use_sudo="${2:-0}"
    local cmd=()
    if [[ "$use_sudo" -eq 1 ]]; then cmd=(sudo); fi
    "${cmd[@]}" mkdir -p "$dst/apple"
    "${cmd[@]}" cp -af "$FW_DIR/apple/." "$dst/apple/"
}

echo "[3/3] Applying firmware..."
applied=0

if [[ -n "$APPLY_RAMDISK" ]]; then
    [[ -f "$APPLY_RAMDISK" ]] || { echo "ERROR: Ramdisk not found: $APPLY_RAMDISK" >&2; exit 1; }
    cp -f "$APPLY_RAMDISK" "${APPLY_RAMDISK}.bak"
    RD_WORK="$(mktemp -d)"
    sudo bash -c "set -euo pipefail; cd '$RD_WORK' && gzip -dc '$APPLY_RAMDISK' | cpio -idmu --quiet"
    copy_fw "$RD_WORK/vendor/firmware" 1
    sudo bash -c "set -euo pipefail; cd '$RD_WORK' && find . | cpio -o -H newc --quiet | gzip -9 > '$APPLY_RAMDISK'"
    sudo chown "$(id -u):$(id -g)" "$APPLY_RAMDISK"
    sudo rm -rf "$RD_WORK"
    echo "      Updated ramdisk: $APPLY_RAMDISK"
    applied=1
fi

if [[ -n "$APPLY_VENDOR_IMG" ]]; then
    [[ -f "$APPLY_VENDOR_IMG" ]] || { echo "ERROR: vendor.img not found: $APPLY_VENDOR_IMG" >&2; exit 1; }
    cp -f "$APPLY_VENDOR_IMG" "${APPLY_VENDOR_IMG}.bak"
    MNT_DIR="$(mktemp -d)"
    sudo mount -o loop,rw "$APPLY_VENDOR_IMG" "$MNT_DIR"
    copy_fw "$MNT_DIR/firmware" 1
    sudo sync
    sudo umount "$MNT_DIR"
    rmdir "$MNT_DIR"
    echo "      Updated vendor image: $APPLY_VENDOR_IMG"
    applied=1
fi

if [[ "$APPLY_ADB" -eq 1 ]]; then
    command -v "$ADB" >/dev/null 2>&1 || { echo "ERROR: adb not found." >&2; exit 1; }
    "$ADB" root
    "$ADB" remount
    "$ADB" shell "mkdir -p /vendor/firmware/apple"
    "$ADB" push "$FW_DIR/apple/." /vendor/firmware/apple/
    "$ADB" shell "sync"
    echo "      Pushed firmware to /vendor/firmware/apple/ on live device."
    applied=1
fi

if [[ "$applied" -eq 0 ]]; then
    echo "      Firmware extracted to $FW_DIR."
    echo "      Next: re-run with --apply-ramdisk, --apply-vendor-img, or --apply-adb."
fi
echo "Done."
