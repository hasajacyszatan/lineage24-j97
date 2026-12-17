#!/usr/bin/env bash
# Builds the PowerVR offline shader compilers (pco_clc, pdsc_precomp) for the
# build machine from the pinned Mesa source and installs them next to the
# prebuilt mesa-build-dep tools that the Android cross build consumes.
#
# mesa_clc and vtn_bindgen2 come from prebuilts/mesa-build-dep (repo-managed);
# the Android cross build uses -Dmesa-clc=system -Dprecomp-compiler=system.
set -euo pipefail

LINEAGE_DIR=/mnt/build/lineage
MESA_SRC="$LINEAGE_DIR/external/mesa"
HOST_BUILD=/mnt/scratch/mesa-host-tools
TOOLS_DIR="$LINEAGE_DIR/prebuilts/mesa-build-dep/bin"
MESON="$TOOLS_DIR/meson"

export PATH="$TOOLS_DIR:/usr/local/bin:/usr/bin:/bin:$PATH"

if [ ! -f "$HOST_BUILD/build.ninja" ]; then
    "$MESON" setup "$HOST_BUILD" "$MESA_SRC" \
        --buildtype=release \
        -Dplatforms= \
        -Dgallium-drivers=softpipe \
        -Dvulkan-drivers=imagination \
        -Dgbm=disabled \
        -Degl=disabled \
        -Dglx=disabled \
        -Dllvm=disabled \
        -Dmesa-clc=system \
        -Dprecomp-compiler=enabled \
        -Dspirv-tools=disabled \
        -Dbuild-tests=false
fi

ninja -C "$HOST_BUILD" \
    src/imagination/pco/uscgen/pco_clc \
    src/imagination/pdsc/pdsc_precomp

install -m 0755 "$HOST_BUILD/src/imagination/pco/uscgen/pco_clc" \
    "$TOOLS_DIR/pco_clc.real"
install -m 0755 "$HOST_BUILD/src/imagination/pdsc/pdsc_precomp" \
    "$TOOLS_DIR/pdsc_precomp.real"
ln -sfn .mesa-build-dep_wrapper "$TOOLS_DIR/pco_clc"
ln -sfn .mesa-build-dep_wrapper "$TOOLS_DIR/pdsc_precomp"

echo "Built Orchard Mesa host tools from $(git -C "$MESA_SRC" rev-parse --short HEAD)."
