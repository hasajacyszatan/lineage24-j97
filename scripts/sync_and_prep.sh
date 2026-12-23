#!/usr/bin/env bash
set -euo pipefail

export PATH="/usr/local/bin:$PATH"
export USE_CCACHE=1
export CCACHE_EXEC=/usr/bin/ccache
export CCACHE_DIR=/mnt/build/ccache

LINEAGE_DIR=/mnt/build/lineage
mkdir -p "$LINEAGE_DIR"
cd "$LINEAGE_DIR"

echo "[1/5] Initializing LineageOS 24.0 repo..."
if [ ! -d .repo/manifests ]; then
  repo init -u https://github.com/LineageOS/android.git -b lineage-24.0 --git-lfs --depth=1
fi

echo "[2/5] Installing me-cafebabe-aosp-mainline local_manifests..."
rm -rf .repo/local_manifests
git clone --depth=1 -b lineage-24.0 https://github.com/me-cafebabe-aosp-mainline/local_manifests.git .repo/local_manifests
# Keep only mainline core, remotes, external, dep-lineageos, and device-misc (includes snowcastle)
rm -f .repo/local_manifests/mainline-device-qcom.xml .repo/local_manifests/mainline-device-virt.xml
# Upstream local_manifests references a lowercase remote "mainline" that is
# not declared (the declared remote is "Mainline"); repo sync and the
# build-manifest target both fail on it.
sed -i 's/remote="mainline"/remote="Mainline"/' .repo/local_manifests/mainline.xml
cp /mnt/build/patches-j97/orchard-mesa.xml .repo/local_manifests/orchard-mesa.xml

echo "[3/6] Syncing LineageOS 24.0 + mainline repos..."
for attempt in 1 2 3 4 5; do
  if repo sync -c -j4 --force-sync --no-clone-bundle --no-tags; then
    break
  fi
  if [ "$attempt" -eq 5 ]; then
    echo "repo sync failed after $attempt attempts" >&2
    exit 1
  fi
  echo "repo sync attempt $attempt failed; retrying in 120s..." >&2
  sleep 120
done

# device/apple/snowcastle is kept from mainline-device-misc as a reference.
# Its utility sources are manual downloads (see its README), but Soong parses
# every Android.bp in the tree, so the paths must exist even for a j97 build.
echo "[3b/6] Populating snowcastle reference utilities..."
SC=device/apple/snowcastle/utilities
if [ ! -f "$SC/hcdpack/hcdpack.c" ]; then
  mkdir -p "$SC/hcdpack"
  curl -fsSL https://raw.githubusercontent.com/corellium/projectsandcastle/master/hcdpack/hcdpack.c \
    -o "$SC/hcdpack/hcdpack.c"
fi
if [ ! -d "$SC/makez2fw/makez2fw" ]; then
  tmp=$(mktemp -d)
  git clone --depth 1 --filter=blob:none --sparse \
    https://github.com/Pauli1Go/HoolockLinux-linux-firmware "$tmp/repo"
  git -C "$tmp/repo" sparse-checkout set makez2fw
  cp -a "$tmp/repo/makez2fw" "$SC/makez2fw/makez2fw"
  rm -rf "$tmp"
fi
if [ ! -d "$SC/hKernelFWExtractor/hKernelFWExtractor" ]; then
  tmp=$(mktemp -d)
  git clone --depth 1 https://github.com/HoolockLinux/hKernelFWExtractor "$tmp/repo"
  git -C "$tmp/repo" submodule update --init --depth 1
  cp -a "$tmp/repo" "$SC/hKernelFWExtractor/hKernelFWExtractor"
  rm -rf "$SC/hKernelFWExtractor/hKernelFWExtractor/.git" "$tmp"
fi
# ipsw prebuilt (blacktop/ipsw) required by snowcastle Android.bp.
IPSW_VER="${IPSW_VER:-3.1.761}"
IPSW_BIN="device/apple/snowcastle/prebuilts/ipsw/ipsw"
if [ ! -x "$IPSW_BIN" ]; then
  cache="/mnt/build/cache/ipsw_${IPSW_VER}_linux_arm64.tar.gz"
  mkdir -p "$(dirname "$cache")" /tmp/ipswex
  if [ ! -f "$cache" ]; then
    curl -fL --retry 3 -o "$cache.part" \
      "https://github.com/blacktop/ipsw/releases/download/v${IPSW_VER}/ipsw_${IPSW_VER}_linux_arm64.tar.gz"
    mv "$cache.part" "$cache"
  fi
  rm -rf /tmp/ipswex && mkdir -p /tmp/ipswex
  tar -xzf "$cache" -C /tmp/ipswex ipsw
  install -m 0755 /tmp/ipswex/ipsw "$IPSW_BIN"
fi

echo "[4/6] Restoring J97 board files and Android build glue for Orchard Mesa..."
mkdir -p device/apple/j97
cp -a /mnt/build/patches-j97/device-apple-j97/. device/apple/j97/
cp /mnt/build/patches-j97/BoardConfig.mk device/apple/j97/BoardConfig.mk
cp /mnt/build/patches-j97/device.mk device/apple/j97/device.mk
mkdir -p device/apple/j97/configs/kernel device/apple/j97/configs/modprobe
cp /mnt/build/patches-j97/j97.config device/apple/j97/configs/kernel/j97.config
cp /mnt/build/patches-j97/modules.load.normal device/apple/j97/configs/modprobe/modules.load.normal
mkdir -p device/apple/j97/prebuilt/gpu
cp /mnt/build/patches-j97/prebuilt/gpu/libvulkan_powervr_mesa.so device/apple/j97/prebuilt/gpu/libvulkan_powervr_mesa.so
mkdir -p device/apple/j97/prebuilts/firmware/apple
cp /mnt/build/patches-j97/prebuilts/firmware/apple/j96-fwstart.z2fw device/apple/j97/prebuilts/firmware/apple/j96-fwstart.z2fw
cp /mnt/build/patches-j97/prebuilts/firmware/apple/t7000-smartio.bin device/apple/j97/prebuilts/firmware/apple/t7000-smartio.bin
cp /mnt/build/patches-j97/prebuilts/firmware/apple/gfx-t7000.bin device/apple/j97/prebuilts/firmware/apple/gfx-t7000.bin
cp /mnt/build/patches-j97/prebuilts/firmware/apple/gfx-t7000-border.bin device/apple/j97/prebuilts/firmware/apple/gfx-t7000-border.bin
cp /mnt/build/patches-j97/prebuilts/firmware/apple/j96-oscar.bin device/apple/j97/prebuilts/firmware/apple/j96-oscar.bin
cp /mnt/build/patches-j97/prebuilts/firmware/apple/vxd-fsa.bin device/apple/j97/prebuilts/firmware/apple/vxd-fsa.bin
cp /mnt/build/patches-j97/orchard-mesa-android/Android.mk external/mesa/android/Android.mk
cp /mnt/build/patches-j97/orchard-mesa-android/mesa3d_cross.mk external/mesa/android/mesa3d_cross.mk
# Soong only allowlists external/mesa/android/Android.mk; a top-level
# external/mesa/Android.mk is rejected by androidmk_denylist.go.
rm -f external/mesa/Android.mk
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/u_thread-android.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/u_thread-android.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/g5p-const-texel.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/g5p-const-texel.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/g9p-view-index-callback.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/g9p-view-index-callback.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-android-wsi.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-android-wsi.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-anb-swapchain-bind.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-anb-swapchain-bind.patch)
fi
# Advertise the Android WSI extensions without probing u_gralloc: inside the
# minigbm allocator service libui's V2 allocator client cannot associate the
# in-process V3 allocator binder, so GraphicBufferMapper aborts.
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-ahb-extension-probe.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-ahb-extension-probe.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-shared-image-probe.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-shared-image-probe.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-dmabuf-mmap-fallback.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-dmabuf-mmap-fallback.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-g5p-bresenham-fill.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-g5p-bresenham-fill.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-android-allow-nonconformant.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-android-allow-nonconformant.patch)
fi
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-a8-noperspective-smooth.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-a8-noperspective-smooth.patch)
fi
# A8 fragment: a sample whose LOD bias is a constant takes the plain implicit-level sample
# (the backend has no biased A8 fragment form; the bias shifts only the mip level).
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-a8-const-bias.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-a8-const-bias.patch)
fi
# Report VK_ANDROID_external_memory_android_hardware_buffer import support and
# fill VkAndroidHardwareBufferUsageANDROID in
# vkGetPhysicalDeviceImageFormatProperties2, which Android's loader/ANGLE query
# before importing gralloc buffers.
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/pvr-ahb-usage-props.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/pvr-ahb-usage-props.patch)
fi
# Close the temporary renderonly scanout PRIME FD in zink resource_create() after
# resource_object_create() duplicates it; otherwise every SCANOUT allocation leaks
# one dmabuf FD in the minigbm allocator service.
if (cd external/mesa && git apply --check /mnt/build/patches-j97/orchard-mesa-android/zink-scanout-close-ro-fd.patch); then
  (cd external/mesa && git apply /mnt/build/patches-j97/orchard-mesa-android/zink-scanout-close-ro-fd.patch)
fi
# Orchard Mesa lives in external/mesa (AOSP's zstd visibility only knows
# external/mesa3d), and j97's generic_init is also a libzstd consumer.
if (cd external/zstd && git apply --check /mnt/build/patches-j97/orchard-mesa-android/zstd-visibility.patch); then
  (cd external/zstd && git apply /mnt/build/patches-j97/orchard-mesa-android/zstd-visibility.patch)
fi
# Lineage's build-manifest target calls `repo manifest -r`, which fails on
# local_manifests projects that are intentionally not synced (e.g. ModemManager).
# The revision field is not needed for the packaged build manifest.
if (cd vendor/lineage && git apply --check /mnt/build/patches-j97/lineage-build-manifest-no-revision.patch); then
  (cd vendor/lineage && git apply /mnt/build/patches-j97/lineage-build-manifest-no-revision.patch)
fi
# Scudo: Apple A8/T7000 (ARMv8.0-A) lacks the CRC32 extension. Building
# libscudo with -mcrc inlines unconditional crc32cx into malloc/free paths,
# trapping to the kernel emulator (el0_undef) on every allocation.
if (cd external/scudo && git apply --check /mnt/build/patches-j97/scudo-arm64-disable-hardware-crc.patch); then
  (cd external/scudo && git apply /mnt/build/patches-j97/scudo-arm64-disable-hardware-crc.patch)
fi
# minigbm gbm_mesa: keep the DRM fd open (drv->fd) and treat powervr as a
# separate-DC GPU, so the allocator opens the KMS node instead of allocating
# on the render-only PowerVR node.
if (cd external/minigbm-upstream && git apply --check /mnt/build/patches-j97/minigbm-upstream-gbm-mesa-fd.patch); then
  (cd external/minigbm-upstream && git apply /mnt/build/patches-j97/minigbm-upstream-gbm-mesa-fd.patch)
fi
# zink dlopen()s libvulkan.so inside the allocator service; the APEX
# namespace needs it in its link to the system namespace.
if (cd external/minigbm-upstream && git apply --check /mnt/build/patches-j97/minigbm-upstream-apex-require-vulkan.patch); then
  (cd external/minigbm-upstream && git apply /mnt/build/patches-j97/minigbm-upstream-apex-require-vulkan.patch)
fi
# minigbm gbm_mesa: lazily import gbm_bo on map (needed by drmfb-composer3
# CPU conversion on GPU-only client targets) and guard unmap.
if (cd external/minigbm-upstream && git apply --check /mnt/build/patches-j97/minigbm-upstream-lazy-import-map.patch); then
  (cd external/minigbm-upstream && git apply /mnt/build/patches-j97/minigbm-upstream-lazy-import-map.patch)
fi
# minigbm gbm_mesa: wire bo_release = gbm_mesa_bo_destroy so per-bo dup'd
# dmabuf FDs (GbmMesaBoPriv::fds) are closed even when drv_bo_release() sees
# another bo referencing the same inode.
if (cd external/minigbm-upstream && git apply --check /mnt/build/patches-j97/minigbm-upstream-gbm-mesa-bo-release.patch); then
  (cd external/minigbm-upstream && git apply /mnt/build/patches-j97/minigbm-upstream-gbm-mesa-bo-release.patch)
fi
# drmfb composer: 2D NEON device compositor + YUV (YV12/NV12) DEVICE path.
# Supersedes the old neon-channel-swap; embeds BGRA client-target fallback.
# The patch is re-applied cleanly after each repo sync (tree is reset by repo sync).
if (cd hardware/mainline/common && git apply --check /mnt/build/patches-j97/drmfb-composer-device-neon-yuv.patch); then
  (cd hardware/mainline/common && git apply /mnt/build/patches-j97/drmfb-composer-device-neon-yuv.patch)
fi
if (cd hardware/mainline/common && git apply --check /mnt/build/patches-j97/drmfb-composer-scan-alpha-opt.patch); then
  (cd hardware/mainline/common && git apply /mnt/build/patches-j97/drmfb-composer-scan-alpha-opt.patch)
fi
if (cd hardware/mainline/common && git apply --check /mnt/build/patches-j97/drmfb-composer-blit-opt.patch); then
  (cd hardware/mainline/common && git apply /mnt/build/patches-j97/drmfb-composer-blit-opt.patch)
fi
if (cd hardware/mainline/common && git apply --check /mnt/build/patches-j97/drmfb-composer-hw-overlay-zerocopy.patch); then
  (cd hardware/mainline/common && git apply /mnt/build/patches-j97/drmfb-composer-hw-overlay-zerocopy.patch)
fi
# Skia GrGLCaps: keep sample count 1 for color-renderable formats when
# ANGLE reports GL_NUM_SAMPLE_COUNTS=0 (non-MSAA GPUs such as Apple A8).
if (cd external/skia && git apply --check /mnt/build/patches-j97/skia-gl-non-msaa-sample-count.patch); then
  (cd external/skia && git apply /mnt/build/patches-j97/skia-gl-non-msaa-sample-count.patch)
fi
# Skia Vulkan: accept BGRA_8888 AHardwareBuffers (needed for BGRA client target
# direct scanout path with skiavkthreaded).
if (cd external/skia && git apply --check /mnt/build/patches-j97/skia-vk-bgra8888.patch); then
  (cd external/skia && git apply /mnt/build/patches-j97/skia-vk-bgra8888.patch)
fi
# ANGLE: report non-MSAA sample counts and accept YUV AHardwareBuffers on the
# Apple A8 GPU path (otherwise EGL config selection and YUV AHB imports fail).
if (cd external/angle && git apply --check /mnt/build/patches-j97/angle-non-msaa-and-yuv-ahb.patch); then
  (cd external/angle && git apply /mnt/build/patches-j97/angle-non-msaa-and-yuv-ahb.patch)
fi
# mainline/common: the optional ffmpeg Codec2 config prebuilt_etc used
# filename media_codecs_c2.xml, so its exported install rule collided with the
# j97 v4l2_codec2 PRODUCT_COPY_FILES target when TARGET_MEDIA_C2_HAL=v4l2_codec2.
if (cd device/mainline/common && git apply --check /mnt/build/patches-j97/mainline-ffmpeg-c2-xml-filename.patch); then
  (cd device/mainline/common && git apply /mnt/build/patches-j97/mainline-ffmpeg-c2-xml-filename.patch)
fi
# v4l2_codec2: stateless H.264 decode path plus 2 MiB input buffers and 8 V4L2
# input buffers so vxd does not exhaust CMA.
if (cd external/v4l2_codec2 && git apply --check /mnt/build/patches-j97/v4l2-codec2-stateless-h264.patch); then
  (cd external/v4l2_codec2 && git apply /mnt/build/patches-j97/v4l2-codec2-stateless-h264.patch)
fi

echo "[5/6] Cloning OrchardLinux/linux & OrchardLinux/m1n1..."
mkdir -p kernel/apple
if [ ! -d kernel/apple/orchard ]; then
  git clone --depth=1 -b main https://github.com/OrchardLinux/linux.git kernel/apple/orchard
fi

if [ ! -d /mnt/build/m1n1 ]; then
  git clone --depth=1 -b main https://github.com/OrchardLinux/m1n1.git /mnt/build/m1n1
fi

echo "[6/6] Sync and prep finished successfully."
