#!/usr/bin/env bash
set -euo pipefail

export PATH="/usr/local/bin:$PATH"
export USE_CCACHE=1
export CCACHE_EXEC=/usr/bin/ccache
export CCACHE_DIR=/mnt/build/ccache

export LC_ALL=C
export ROOMSERVICE_DRYRUN=true

LINEAGE_DIR=/mnt/build/lineage
cd "$LINEAGE_DIR"

set +u
source build/envsetup.sh
breakfast j97 userdebug || lunch lineage_j97-cp2a-userdebug
set -u

echo "[1/3] Building Orchard Mesa host code generators..."
bash /mnt/build/scripts/build_orchard_mesa_host_tools.sh

echo "[2/3] Building LineageOS 24.0 + kernel + m1n1 blobs for j97..."
mka j97

echo "[3/3] Copying output artifacts to /mnt/build/out-j97..."
OUT_PROD="$LINEAGE_DIR/out/target/product/j97"
mkdir -p /mnt/build/out-j97
cp -v "$OUT_PROD"/j97-normal-LineageOS-*.zip /mnt/build/out-j97/ || true
cp -v "$OUT_PROD"/m1n1-boot.bin "$OUT_PROD"/m1n1-recovery.bin "$OUT_PROD"/dtb.img "$OUT_PROD"/kernel \
      "$OUT_PROD"/ramdisk.img "$OUT_PROD"/ramdisk-recovery.img "$OUT_PROD"/system.img "$OUT_PROD"/vendor.img \
      /mnt/build/out-j97/ || true

ls -lh /mnt/build/out-j97/
echo "Build completed successfully."
