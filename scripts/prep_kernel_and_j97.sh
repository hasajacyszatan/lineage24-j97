#!/usr/bin/env bash
set -euo pipefail

LINEAGE_DIR=/mnt/build/lineage
KERNEL_DIR="$LINEAGE_DIR/kernel/apple/orchard"
M1N1_DIR=/mnt/build/m1n1
DEVICE_DIR="$LINEAGE_DIR/device/apple/j97"

echo "[1/4] Patching OrchardLinux/linux for Android..."
cd "$KERNEL_DIR"
git reset --hard HEAD
git clean -fd

if git apply --check /mnt/build/patches-j97/j97-gpu-cma-64mb.patch; then
  git apply /mnt/build/patches-j97/j97-gpu-cma-64mb.patch
fi

# simpledrm: accept XBGR8888 (opaque RGBA_8888) client targets directly on the
# primary plane and swap red/blue in the streaming NEON copy into the XRGB8888
# scanout buffer, so the composer no longer needs a full-frame CPU conversion.
if git apply --check /mnt/build/patches-j97/j97-simpledrm-xbgr8888-direct-scanout.patch; then
  git apply /mnt/build/patches-j97/j97-simpledrm-xbgr8888-direct-scanout.patch
fi

# A8 GPU: when all 7 host VM slots are taken, reclaim the slot of an idle VM
# (t7000_vm_evictable()) instead of failing submits with -EBUSY ("every VM slot
# is taken"), which caused EGL_CONTEXT_LOST / browser crashes.
if git apply --check /mnt/build/patches-j97/j97-pvr-s8003-vm-slot-reclaim.patch; then
  git apply /mnt/build/patches-j97/j97-pvr-s8003-vm-slot-reclaim.patch
fi

# A8 GPU DVFS: default the firmware governor floor/ceiling to 3/3 (500 MHz).
# Off by default until states 2-3 are qualified on A8; enable explicitly with
# APPLY_A8_DVFS_3_3=1 (or pass powervr.a8_perf_min=/a8_perf_max= on the cmdline).
if [ "${APPLY_A8_DVFS_3_3:-0}" = "1" ] && \
   git apply --check /mnt/build/patches-j97/j97-gpu-a8-dvfs-3-3.patch; then
  git apply /mnt/build/patches-j97/j97-gpu-a8-dvfs-3-3.patch
fi

# Apple VXD: expose V4L2_CID_MIN_BUFFERS_FOR_CAPTURE (v4l2_codec2 queries it
# before capture allocation), use vb2-dma-sg for output/capture queues, and map
# scatter/gather pages into a contiguous GART VA range so non-contiguous gralloc
# capture dma-bufs can be imported.
if git apply --check /mnt/build/patches-j97/j97-vxd-dma-sg-min-buffers.patch; then
  git apply /mnt/build/patches-j97/j97-vxd-dma-sg-min-buffers.patch
fi
if git apply --check /mnt/build/patches-j97/j97-vxd-dev-buf-sg.patch; then
  git apply /mnt/build/patches-j97/j97-vxd-dev-buf-sg.patch
fi

# Apple ADBE (A8/T7000): expose layer 1 hardware overlay (including with DART
# scanout via ov_cur_fb/ov_retire tracking) and add runtime/boot parameters for
# probing/enabling XBGR8888/ABGR8888 ADP_FORMAT words without breaking default
# XRGB8888 boot scanout.
if git apply --check /mnt/build/patches-j97/j97-adbe-t7000-overlay-xbgr.patch; then
  git apply /mnt/build/patches-j97/j97-adbe-t7000-overlay-xbgr.patch
fi

# Touch (J71T/J96): after the runtime resync fails and the full controller
# boot fails, keep retrying with capped 1/2/4/8/16/30 s backoff instead of
# leaving touch dead until resume.
if git apply --check /mnt/build/patches-j97/j97-z2-j71t-restart-retry.patch; then
  git apply /mnt/build/patches-j97/j97-z2-j71t-restart-retry.patch
fi

# Touch watchdog (J71T/J96): sysfs watchdog/restart/state attributes; arm after
# unlock and restart the controller if no touch report arrives within 10 s or
# an active contact stops reporting.
if git apply --check /mnt/build/patches-j97/j97-z2-touch-watchdog.patch; then
  git apply /mnt/build/patches-j97/j97-z2-touch-watchdog.patch
fi

PATCH_DIR=/tmp/android_kernel_patches
mkdir -p "$PATCH_DIR"

BASE_URL="https://android.googlesource.com/kernel/common-patches/+/refs/heads/main-kernel/android-mainline"
for p in \
  "ANDROID-usb-gadget-configfs-Add-Uevent-to-notify-userspace.patch" \
  "ANDROID-mm-memfd-ashmem-shim-Introduce-shim-layer.patch" \
  "ANDROID-mm-shmem-Use-memfd-ashmem-shim-ioctl-handler.patch"; do
  echo "Downloading $p..."
  curl -sS "${BASE_URL}/${p}?format=TEXT" | base64 -d > "$PATCH_DIR/$p"
  if git apply --check "$PATCH_DIR/$p" 2>/dev/null; then
    git apply "$PATCH_DIR/$p"
    echo "Applied $p cleanly."
  else
    echo "WARNING: $p did not apply cleanly with git apply, trying 3way/fuzz..."
    patch -p1 --fuzz=3 < "$PATCH_DIR/$p"
  fi
done

# Remove ASHMEM_C dependency from MEMFD_ASHMEM_SHIM in mm/Kconfig if present
python3 - <<'PY'
from pathlib import Path
p = Path("mm/Kconfig")
text = p.read_text()
if "MEMFD_ASHMEM_SHIM" in text:
    lines = text.splitlines(keepends=True)
    out = []
    in_block = False
    for line in lines:
        if "config MEMFD_ASHMEM_SHIM" in line:
            in_block = True
        elif in_block and line.startswith("config "):
            in_block = False
        if in_block and "depends on" in line and "ASHMEM_C" in line:
            line = line.replace("ASHMEM_C && ", "").replace("&& ASHMEM_C", "").replace("depends on ASHMEM_C\n", "")
        out.append(line)
    p.write_text("".join(out))
    print("Updated mm/Kconfig for MEMFD_ASHMEM_SHIM")
PY

echo "Applying SELinux permissive hack..."
curl -sS "https://github.com/LineageOS/android_kernel_virt_virtio/commit/a723c1431987aec6e44f5ef20c9424a95727adf8.patch" -o "$PATCH_DIR/selinux_permissive.patch"
if git apply --check "$PATCH_DIR/selinux_permissive.patch" 2>/dev/null; then
  git apply "$PATCH_DIR/selinux_permissive.patch"
else
  patch -p1 --fuzz=3 < "$PATCH_DIR/selinux_permissive.patch"
fi

echo "[2/4] Building OrchardLinux/m1n1..."
if ! command -v cargo >/dev/null 2>&1; then
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --default-toolchain stable --profile minimal
fi
export PATH="$HOME/.cargo/bin:$PATH"
rustup target add aarch64-unknown-none-softfloat
cd "$M1N1_DIR"
make clean || true
make -j"$(nproc)" USE_CLANG=1 ARCH=aarch64-linux-gnu-
mkdir -p "$DEVICE_DIR/prebuilts"
cp -v "$M1N1_DIR/build/m1n1.bin" "$DEVICE_DIR/prebuilts/m1n1.bin"

echo "[3/4] Applying LineageOS platform patches (Connectivity 494663 for 7.2+ kernels)..."
cd "$LINEAGE_DIR"
set +u
source build/envsetup.sh
set -u
repopick -f 494663 || echo "WARNING: repopick 494663 skipped or already merged"

echo "[4/4] Kernel and m1n1 preparation complete."
