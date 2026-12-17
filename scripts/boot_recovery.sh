#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
PALERA1N="${PALERA1N:-/home/user/.local/bin/palera1n}"
ORCHARD="${ORCHARD:-/home/user/.local/bin/orchard}"
RECOVERY_IMAGE="${1:-$ROOT_DIR/out/m1n1-recovery.bin}"
USB_LOCATION="${USB_LOCATION:-1-4}"

if [[ ! -x "$PALERA1N" ]]; then
    echo "palera1n not executable: $PALERA1N" >&2
    exit 1
fi
if [[ ! -x "$ORCHARD" ]]; then
    echo "orchard not executable: $ORCHARD" >&2
    exit 1
fi
if [[ ! -s "$RECOVERY_IMAGE" ]]; then
    echo "Recovery payload missing or empty: $RECOVERY_IMAGE" >&2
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

echo "Sending recovery payload: $RECOVERY_IMAGE"
sudo -n "$ORCHARD" pongo send --location "$USB_LOCATION" "$RECOVERY_IMAGE"

echo "Starting recovery with bootm..."
sudo -n "$ORCHARD" pongo command --location "$USB_LOCATION" bootm

echo "Recovery payload handed off. Check with: adb devices -l"
