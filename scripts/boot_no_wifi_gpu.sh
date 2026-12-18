#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
PALERA1N="${PALERA1N:-/home/user/.local/bin/palera1n}"
ORCHARD="${ORCHARD:-/home/user/.local/bin/orchard}"
# Default payload contains the 2026-12-18 kernel with VM-slot reclaim,
# VXD dma-sg/GART HW decode support, touch restart retry and the fixed touch
# watchdog/restart sysfs patch (md5 d02136115c0d5237948677acedf7ec32).
# Earlier payloads remain in out/m1n1-boot-vxd-touch-20261217.bin (md5
# 8cb045543c7f96e0f3b94c5903f65db5) and out/m1n1-boot-slot-reclaim.bin.
BOOT_IMAGE="${1:-$ROOT_DIR/out/m1n1-boot-touch-watchdog-20261218.bin}"
USB_LOCATION="${USB_LOCATION:-1-4}"

if [[ ! -x "$PALERA1N" ]]; then
    echo "palera1n not executable: $PALERA1N" >&2
    exit 1
fi
if [[ ! -x "$ORCHARD" ]]; then
    echo "orchard not executable: $ORCHARD" >&2
    exit 1
fi
if [[ ! -s "$BOOT_IMAGE" ]]; then
    echo "Boot payload missing or empty: $BOOT_IMAGE" >&2
    exit 1
fi
if ! command -v sudo >/dev/null 2>&1; then
    echo "sudo is required for USB access" >&2
    exit 1
fi

echo "Waiting for DFU device and loading PongoOS with palera1n..."
sudo -n "$PALERA1N" -lp

echo "Waiting for PongoOS at USB location $USB_LOCATION..."
sudo -n "$ORCHARD" wait pongo --location "$USB_LOCATION" --timeout 60

echo "Sending J97 boot payload: $BOOT_IMAGE"
sudo -n "$ORCHARD" pongo send --location "$USB_LOCATION" "$BOOT_IMAGE"

echo "Starting Linux with bootm..."
sudo -n "$ORCHARD" pongo command --location "$USB_LOCATION" bootm

echo "Boot payload handed off. Check with: adb devices -l"
