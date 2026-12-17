#!/usr/bin/env bash
# Focused graphics build for PowerVR Vulkan and the Mesa-backed allocator APEX.
set -euo pipefail

export PATH="/usr/local/bin:$PATH"
export USE_CCACHE=1
export CCACHE_EXEC=/usr/bin/ccache
export CCACHE_DIR=/mnt/build/ccache
export LC_ALL=C

LINEAGE_DIR=/mnt/build/lineage
cd "$LINEAGE_DIR"

set +u
source build/envsetup.sh
breakfast j97 userdebug || lunch lineage_j97-cp2a-userdebug
set -u

echo "[1/2] Building Orchard Mesa host code generators..."
bash /mnt/build/scripts/build_orchard_mesa_host_tools.sh

echo "[2/3] Building vulkan.imagination and the minigbm allocator APEX..."
m vulkan.imagination com.android.hardware.graphics.allocator.minigbm_upstream

HAL="$LINEAGE_DIR/out/target/product/j97/vendor/lib64/hw/vulkan.imagination.so"
ls -lh "$HAL"
file "$HAL"
echo "[3/3] Locating the rebuilt allocator APEX..."
find "$LINEAGE_DIR/out" -type f -name 'com.android.hardware.graphics.allocator.minigbm_upstream.apex' -print -exec ls -lh {} \;
echo "Focused graphics build completed successfully."
