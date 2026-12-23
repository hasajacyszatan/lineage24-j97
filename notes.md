# J97 lab notes — LineageOS 24 on iPad mini 4

Working notebook: measurements, theories, experiment results, dead ends.
`AGENTS.md` holds the stable rules; this file holds the evolving truth.

Last updated: 2026-12-21 (added/reverted §4.18; added §16 HW decode status + freeze incident).

---

## 1. Device and environment facts

- **Target**: iPad mini 4 Cellular (`iPad5,2`, `j97`), Apple A8 / T7000. 2 cores (Typhoon), max 1512 MHz (`schedutil`), 2 GB RAM + zram swap.
- **OS**: LineageOS 24.0 / Android 17, `userdebug`, SELinux **Permissive**, `ro.apex.updatable=true`, empty `ro.boot.veritymode`.
- **ADB**: serial `<ADB_SERIAL>`, shell runs as **root** (`u:r:su:s0`).
- **Boot is tethered**: DFU → `scripts/boot_no_wifi_gpu.sh` (palera1n → orchard pongo → `artifacts/j97-wifi/m1n1-boot-fixed2.bin`). Any reboot/hang means DFU again.
- The iPad **drops off USB when it sleeps**; keep screen awake during work.
- `adb remount` works (writes `/vendor` as real ext4 rw) despite `avb_user_verity.c: ... Error loading footer from partition 'boot'`. Writes survive reboot, are lost when `vendor.img` is flashed.
- **Display**: 1536x2048, single DRM mode, `supportedRefreshRates [59.999786, 29.999893, 19.99993]`.
- **DRM**: `simpledrm`, **one plane** → SurfaceFlinger can never use device (overlay) composition; everything is client (GPU) composition plus a CPU scanout copy in the kernel (`drm_fb_memcpy_neon`).

## 2. Current state (2026-12-15 ~23:20)

| Area | State |
|---|---|
| Boot | OK, tethered (rebooted ~00:09; Wi-Fi `on boot` PCIe rescan confirmed working automatically across reboots) |
| Wi-Fi & Audio | Wi-Fi auto-connects on boot; `vendor.audio.mainline.primary_card=Speakers` persisted in `/vendor/etc/init/init.j97.rc` (`on early-boot`) fixing `Speakers` vs `Microphones` card index race |
| SystemUI / launcher | OK on UI (`DEVICE` composition v4 active: direct `dma-buf` `mmap` for RGB + `lockYCbCr` for YUV video) |
| Browser & Apps (`Jelly`, `NewPipe`, `F-Droid`, `MainlineAudioRouting`) | **Fixed & verified live (`2026-12-16 00:22`)**: all launch and stay alive (including `vendor.mainline.audio.routing` PID `4346`) with **0** `SIGTRAP`/`EGL_CONTEXT_LOST`/`fence status=-16` errors |
| ANGLE | Patched `/system/lib64/libGLESv2_angle.so` (`angle-non-msaa-and-yuv-ahb.patch`: `GL_NUM_SAMPLE_COUNTS=1` + CPU YUV420→`RGBA8` fallback) |
| Mesa Vulkan | Patched `/vendor/lib64/hw/vulkan.imagination.so` (`orchard-mesa-g5p-2pm-throttle.patch`: **1-slot** PM throttle per `pvr_drm_winsys`, eliminating `fence status=-16`) |
| Composer | `drmfb-composer3` **v4** (`out/fixes-v4/`, direct `dma-buf` `mmap` for RGB + `GraphicBufferMapper::lockYCbCr` for YUV + multi-rect damage) in `/vendor/bin/hw/…composer3-service.drmfb` |
| SurfaceFlinger | Patched `/system/bin/surfaceflinger` (`sf-yv12-guard.patch`: `BGRA_8888` on Vulkan + fixed `GaneshBackendTexture` `RasterFromPixmap` release proc) |
| Powersaving (live + `init.j97.rc`) | `201000000.gpu/power/autosuspend_delay_ms = 1000`, `cpufreq/policy0/schedutil/rate_limit_us = 20000` persisted in `on boot` of `init.j97.rc`; A8 `devfreq` does not start because `t7000.dtsi` has no GPU OPP table; A8 firmware DVFS is pinned by `a8_perf_min=a8_perf_max=1` (`.fixed_perf_state = true` is A7-only) |
| Refresh rate | **default 60 Hz** (`min_refresh_rate` / `peak_refresh_rate` deleted), `disable_window_blurs=1` |
| `/`, `/vendor` | Backups in `.snapshots/2026-12-15-pre-bgra/`, `.snapshots/2026-12-15-pre-device-comp/`, `.snapshots/2026-12-15-pre-angle-mesa-v3/`, and `.snapshots/2026-12-16-pre-v4/` |
| VM `<BUILDER>` | **RUNNING** |

Nothing has been flashed since the last ROM build. Live binary updates on `/system/bin/surfaceflinger` and `/vendor/bin/hw/…composer3-service.drmfb` persist across reboots until images are flashed, **but** runtime props (`debug.renderengine.backend=skiavkthreaded`, `vendor.hwc.drmfb.bgra_client_target=1`) are not persisted yet.

## 3. Wi-Fi: root cause and workaround

`CONFIG_BRCMFMAC=y` (built into the kernel) probes at **~0.63 s**, before `/vendor` is mounted:

```
[0.631] brcmfmac 0000:01:00.0: Direct firmware load for brcm/brcmfmac4350-pcie.bin failed with error -2
[0.632] brcmfmac 0000:01:00.0: brcmf_pcie_setup: Dongle setup failed
```

The driver never retries, so the PCIe function stays driverless and no `wlan0` appears.

**Fix (manual, per boot)**:

```sh
echo 1 > /sys/bus/pci/devices/0000:01:00.0/remove
echo 1 > /sys/bus/pci/rescan
svc wifi enable
```

After that: `Firmware: BCM4350/8 ... FWID 01-b2abcc1`, `wlan0` gets DHCP, `cmd wifi status` → `Wifi is connected to "MyWiFiSSID"`.

Notes:
- Reintroduced in `on boot` in `/vendor/etc/init/init.j97.rc` (live on device) and `device-apple-j97/configs/init/init.j97.rc` at user's explicit request (2026-12-15).
- The `txcap_blob` "could not find firmware" messages during rescan are harmless (optional blob).

**Regression after the 2026-12-16 flash:** the new build shipped **no** `/vendor/firmware/brcm/`
(the blobs only ever lived in `/vendor` because they were pushed by hand), so the `on boot`
rescan found nothing (`ueventd: firmware: could not find firmware for
brcm/brcmfmac4350-pcie.apple,zinfandelb-STEL*`, `brcmf_pcie_setup: Dongle setup failed`,
no `wlan0`).

Fixed live on 2026-12-16 21:12 (no rebuild):
```sh
adb remount
adb push firmware-j97/lib/firmware/brcm/. /vendor/firmware/brcm/     # 16 files, 1.35 MB
adb shell 'chown -R root:root /vendor/firmware/brcm; chmod 644 /vendor/firmware/brcm/*'
adb shell 'echo 1 > /sys/bus/pci/devices/0000:01:00.0/remove; echo 1 > /sys/bus/pci/rescan'
```
→ `Firmware: BCM4350/8 ... FWID 01-b2abcc1`, `wlan0` up, DHCP `192.168.0.1`, ping OK.

**Still to do (needs a build):** package the blobs in the vendor image. `PRODUCT_COPY_FILES`
cannot carry these names (commas break `$(call copy-one-file,…)` in Kati) and Soong
`prebuilt_etc` installs to `/vendor/etc/firmware`, which ueventd does **not** search
(it looks in `/etc/firmware`, `/vendor/firmware`, `/odm/firmware`, `/firmware/image`).
Open options: a Soong module that installs into `firmware/brcm`, or an init-time copy
into a tmpfs/overlay — decide before the next `vendor.img` flash, otherwise Wi-Fi is lost again.

## 4. Graphics performance investigation

### 4.1 Repeatable measurement recipes

Jank (app side), same test every time:

```sh
adb shell 'input keyevent KEYCODE_HOME; sleep 1
dumpsys gfxinfo com.android.launcher3 reset >/dev/null
for i in 1 2 3 4 5; do input swipe 768 1500 768 500 300; done; sleep 2
dumpsys gfxinfo com.android.launcher3 | grep -E "Total frames|Janky frames:|50th|90th"'
```

SurfaceFlinger side:

```sh
adb shell 'dumpsys SurfaceFlinger --timestats -enable; <swipes>; dumpsys SurfaceFlinger --timestats -dump'
```

Profiling (note: `cpu-cycles` is **not supported** on this kernel — use `task-clock`):

```sh
adb shell 'simpleperf record -e task-clock -f 1000 -p <pid> --duration 9 ...'
```

Composer cost per frame: `/proc/<pid>/stat` utime+stime delta vs `totalFrames` from timestats.

### 4.2 Results

**60 Hz, idle background load killed:**

| Metric | Value |
|---|---|
| Launcher janky frames | 95.8 % |
| p50 / p90 frame | 77 ms / 113 ms |
| GPU p50 (launcher) | 15–17 ms |
| SF `averageFrameDuration` | 34.2 ms (≈ 2 × 16.7 ms) |
| SF `averageRenderEngineTiming` | 7.96–8.14 ms |
| Composition | 77/77 client composition, 0 device composition |
| Jank attribution | 70 app-unattributed, 10 SF scheduling, 7 SF long GPU |
| Composer CPU | 5.4 ms per presented frame |

**30 Hz clamp (same test):**

| Metric | Value |
|---|---|
| Launcher janky frames | **24.1 %** |
| p50 / p90 | 65 ms / 93 ms |
| Frames presented | 142 (vs 272 at 60 Hz) |
| Composer total CPU | 1.35 s (vs 1.47 s) |

**Composer profile during swipes** (`simpleperf`, task-clock):

```
40.31%  __memcpy_aarch64_simd                              (libc)
26.03%  drmfb::DrmDevice::Present(...)                      (composer)
12.53%  drm_fb_memcpy_neon                                  (kernel)
 1.19%  el0_undef  + 0.93% do_el0_undef                     (kernel)
```

Composer **idle** (nothing happening): 3.5 % of one core (~346 ms / 10 s) — acceptable, no polling loop.

**Launcher profile during swipes**: 7.13 % `el0_undef` + 3.89 % `do_el0_undef` = **11 % of its CPU is trapped/emulated instructions**; also scudo alloc/dealloc ~7 %, kernel spinlocks ~4 %, `try_emulate_armv8_deprecated` 0.5 %.

**SurfaceFlinger profile**: 8.58 % `el0_undef` + 5.00 % `do_el0_undef` = 13.6 %.

### 4.3 Diagnosed bottleneck chain

Every frame writes the full 1536×2048×4 = **12.6 MB** three times:

1. GPU renders the client target (launcher 15 ms + SF RenderEngine 8 ms ≈ **23 ms of GPU per frame**),
2. composer does a NEON channel swap ABGR8888 (`34324241`) → XRGB8888 (`34325258`) in user space (**5.4 ms/frame**),
3. `simpledrm` copies that buffer into the firmware framebuffer in the kernel (`drm_fb_memcpy_neon`).

Since GPU work alone (23 ms) exceeds the 16.7 ms/60 Hz budget, **60 fps is impossible in this configuration**. SF therefore misses vsync and settles at `34.2 ms` cadence, which the launcher then sees as ~70 ms "frames" because of buffer-queue back-pressure.

Also real: **CRC32 traps**. Bionic is compiled expecting CRC32 but the A8 lacks it:

```
Mismatch between instruction set variant of device (ISA: a53,crc,…)
and features returned by the hardware (ISA: a53,-crc,…)
```

and `libc.so` contains **29 `crc32cx` instructions** in its executable segment. Kernel emulates each one (`el0_undef` → `do_el0_undef`), costing 5–13 % CPU in hot processes. **Root cause found (2026-12-16):** `external/scudo/Android.bp` compiles the whole `libscudo` for arm64 with `-mcrc` (not just `crc32_hw.cpp`), so `standalone/chunk.h` inlines unconditional `crc32cx` into every `malloc`/`free` path. **Fix:** `patches/scudo-arm64-disable-hardware-crc.patch` removes the arm64 `-mcrc`/`crc32_hw.cpp` stanza; Scudo falls back to its runtime-gated BSD checksum. Other `crc32` references (e.g. libaom's `-Xclang +crc`) are runtime-dispatched via `HWCAP_CRC32` and safe on A8. Full ROM rebuild launched in tmux on 2026-12-16 00:22 UTC.

### 4.4 Experiments performed

| Experiment | Result |
|---|---|
| NEON composer (`neon-channel-swap`) | Works, confirmed by log; 5.4 ms/frame |
| `debug.renderengine.backend=skiavkthreaded` | Works, no measurable gain |
| RGBX client-target composer (`out-j97/…drmfb.rgbx`, md5 `df425a06…`) | **Dead end**: SF aborts, `Failed to create a valid texture … format:2`, and on Vulkan `validate_backend_texture failed … no supported rendering path`. Skia Ganesh (GL *and* Vulkan) cannot render into `RGBX_8888`. |
| **BGRA_8888 direct scanout** (`skiavkthreaded` + `skia-vk-bgra8888.patch` + `drmfb-composer-bgra-client-target.patch`) | **Works (zero-copy in userspace)**: SF `RenderSurface` switches to `format 5` (`BGRA_8888` → `DRM_FORMAT_ARGB8888`), `drmfb` removes alpha to `DRM_FORMAT_XRGB8888` and imports directly into `simpledrm` via PRIME without CPU fallback. At 30 Hz: launcher p50 **65 ms → 38 ms**, GPU p50 **15–17 ms → 10 ms**, janky **23.28 %**, composer `utime` **0.41 ms/frame** (total `utime+stime` 3.8 ms/frame vs 9.5 ms/frame before), SF `averageFrameDuration` **22.2 ms**. At 60 Hz (limit removed): launcher janky **95.8 % → 58.89 %**, p50/p90 **48 ms / 89 ms** (vs 77 / 113 ms), SF `averageFrameDuration` **27.4 ms**, composer `utime` **0.29 ms/frame**. |
| **`DEVICE` composition + 2D NEON & YUV compositor in `drmfb` v1** (`drmfb-composer-device-neon-yuv.patch` + `disable_window_blurs=1`) | **Partial / regressed wallpaper**: all 4 UI layers ran as `Composition::DEVICE` (`averageRenderEngineTiming = 0.000 ms`, launcher GPU p50 **4 ms**), **but** `mapper.lock` on `gbm_mesa` routed through Mesa `softpipe` (`gbm_bo_map`) doing 4 full-buffer staging `memcpy`s and discarding 64-byte row stride alignment (skewed wallpaper), while `drmModeDirtyFB(nullptr, 0)` triggered an extra full 12.6 MB kernel copy before `AtomicCommit`. |
| **`DEVICE` composition `drmfb` v2** (`out/device-comp-v2/`, direct `dma-buf` `mmap` + `DMA_BUF_IOCTL_SYNC` + `ScaledLayerCache`, no `drmModeDirtyFB`) | **Fixes v1 compositor regressions**: bypasses `gbm_mesa`/`softpipe` staging, preserves real gralloc row stride, caches pre-scaled static `Wallpaper`, uses single persistent scanout buffer + multi-rect damage. Video & browser still crashed for app-side reasons (see §4.7). |
| 30 Hz clamp | **Best result so far**: 95.8 % → 24.1 % janky, halves GPU/scanout work |
| Kill background NewPipe (was playing audio) | Idle CPU 34 % → 166 % idle; jank barely changed (p50 69 → 65 ms) |
| CPU frequency check | Already at max 1512 MHz, `schedutil`; only thermal zone is battery at 28.4 °C → no throttling |
| GPU clock/voltage control | No `/sys/class/devfreq`/GPU regulator, but A8 firmware DVFS floor/ceiling **is exposed** as writable `/sys/module/powervr/parameters/a8_perf_min` / `a8_perf_max` (live values `3/3` after ~17:27, following reboot reset to `1/1`; `1=365`, `2=450`, `3=500 MHz`; applies at the next firmware boot). `apple_perf_state` is `0444` and clamped to `perf_state_max=1`, so it cannot select 2/3 |

### 4.5 Freeze incident (2026-12-15 11:02)

Device hung during heavy profiling: system-wide `simpleperf -a -f 700` on 2 cores plus swipes, with memory pressure `1729 MB / 1893 MB` used and 455 MB in zram (`pswpin 8207`). USB dropped, device came back in iBoot **Recovery Mode**, then booted again via DFU.

Lessons:
- never run system-wide sampling on this device; profile **one process** at a time at ≤1000 Hz;
- watch `free -m` and `pswpin`; kill background players before measuring;
- expect to need DFU after any hard hang.

### 4.6 Video playback crash diagnosis (2026-12-15 ~17:00–18:03)

Video playback crashes `SurfaceFlinger` on **both** `skiavkthreaded` and `skiaglthreaded`, for two related YUV (`YV12`) reasons:

1. **On `skiavkthreaded` (`tombstone_40`, `tombstone_41`)**:
   - `dmesg`: `powervr 201000000.gpu: firmware lockup recovery: arm 1 (the TA/3D watchdog), locked 3D`, `fragment submitted 5750 done 5749`, `EVENT_STATUS 0x0 (no MMU page fault)` → GPU reset.
   - `SurfaceFlinger` (`GaneshVkRenderEngine::flushAndSubmit`) aborts with `VK_ERROR_DEVICE_LOST`. Sampling a YUV (`VkSamplerYcbcrConversion`) video layer in Orchard Mesa G5P hangs the 3D fragment pipeline.
2. **On `skiaglthreaded` (`tombstone_42`, 17:15:43)**:
   - `SurfaceFlinger` (`GaneshBackendTexture::GaneshBackendTexture`) aborts with:
     `Failed to create a valid texture. […]:[896,480] isProtected:0 isWriteable:0 format:842094169`
   - `842094169 == 0x32315659 == 'YV12'` (`HAL_PIXEL_FORMAT_YV12` output from `c2.android.*` software video decoder). ANGLE + Orchard Mesa (`gbm_mesa` / `pvr_android.c`) fails to import 3-plane `YV12` AHardwareBuffer as an `EGLImage`.
3. **Long-uptime CMA/context loss (`tombstone_44`, `tombstone_45` at 2836 s uptime)**:
   - App `RenderThread` hit `EGL_CONTEXT_LOST` and SF later failed `GaneshBackendTexture` allocation for `[1536,2048] format:1`.

### 4.7 Post-v2 browser & video crash diagnosis (2026-12-15 19:47–22:25, `tombstone_04..20`)

Inspecting `tombstone_04..20` together with embedded logcat tails, `/proc/meminfo`, and `powervr.ko` / `vulkan.imagination.so` strings uncovered **four concrete root causes**:

1. **Browser (`org.lineageos.jelly` / WebView `libwebviewchromium.so`) `SIGTRAP` (`tombstone_08`, `tombstone_18`)**:
   - `VizWebView` aborts at `skia_output_surface_impl.cc:1218`:
     `Couldn't create surface: 0 4 0 32856 1536x2048` (`32856 == 0x8058 == GL_RGBA8`), `validate_backend_texture failed due to no supported rendering path`, `backend_format.isValid()=0`.
   - **Root cause**: Exact same non-MSAA issue worked around in system `external/skia` by `patches/skia-gl-non-msaa-sample-count.patch`. ANGLE (`/system/lib64/libGLESv2_angle.so`) filters `1` out of `kSupportedSampleCounts` and returns `GL_NUM_SAMPLE_COUNTS = 0` for `GL_RGBA8` on PowerVR G5P (no MSAA). WebView bundles its own `third_party/skia` without our Skia patch, so `fColorSampleCounts` stays empty and `GL_RGBA8` is marked unrenderable.
   - **Fix**: Patch ANGLE (`external/angle` → `/system/lib64/libGLESv2_angle.so`) so renderable formats with no MSAA counts > 1 report sample count `1` (`GL_NUM_SAMPLE_COUNTS = 1`, `GL_SAMPLES = {1}`). Unpatched Skia enters `if (count)`, strips `1` as MSAA, pushes `1` as non-MSAA, and marks `GL_RGBA8` renderable across WebView, Jelly, Chrome, and all bundled-Skia apps.

2. **Video in `TextureView` apps (`org.thunderdog.challegram` `tombstone_13..15`)**:
   - `RenderThread` aborts in `libhwui.so`:
     `E skia: ** ERROR ** Could not create EGL image, err = (0x300c)` (`EGL_BAD_PARAMETER`) → `AutoBackendTextureRelease.cpp Invalid GrBackendTexture. Width==896, height==1080` (also `896x480`, `1152x1080`).
   - **Root cause**: `TextureView` video never reaches HWC/`drmfb` as a YUV layer; the app imports decoded `YV12` / `YCbCr_420_888` `AHardwareBuffer`s into its own GLES context via `eglCreateImageKHR` in ANGLE (`/system/lib64/libGLESv2_angle.so`). Orchard Mesa G5P lacks multi-planar YUV AHB / `VkSamplerYcbcrConversion` support, so ANGLE returns `EGL_BAD_PARAMETER` (`0x300c`).
   - **Fix**: Add a CPU/NEON YUV (`YV12`/`NV12`/`YCbCr_420_888`) → `VK_FORMAT_R8G8B8A8_UNORM` staging import fallback in ANGLE (`HardwareBufferImageSiblingVkAndroid.cpp`). Works live via `/system/lib64/libGLESv2_angle.so` for all `TextureView` apps and `SurfaceFlinger` `SkiaGL` fallback without touching PowerVR's broken 3D YUV shaders.

3. **`NewPipe` (`tombstone_05..07`), `Glimpse` (`09..12`), `F-Droid` (`19..20`), `Settings` (`04`) `EGL_CONTEXT_LOST` — Geometry (TA) fence `-16` (`-EBUSY`)**:
   - **Not** CMA exhaustion (`/proc/meminfo` shows `CmaFree: 62708 kB / 65536 kB`, ANGLE heap usage ~24 MB, and `dmesg` shows no firmware lockup).
   - Pre-abort logcat in all of these tombstones shows:
     `E Fence: getSignalTime: sync_file_info contains an error: <-16> for fd: <...>`
     `E MESA: G5P: device lost: job=geometry fence status=-16 (Device or resource busy)`
     `ANGLE Warn: Internal Vulkan error (-4): The logical or physical device has been lost.` → `libhwui` aborts on `EGL_CONTEXT_LOST`.
   - **Root cause**: `powervr.ko` on A8 has `geom_oom_disabled` (no dynamic TA Parameter Buffer / freelist growth) and marks `pvr_apple_fence_faulted` (`-EBUSY = -16`) when a geometry (TA) job overflows the initial parameter buffer at `1536x2048` (or hits a G5P pipeline/program refusal such as `addr.add_shift` / `pipeline admitted without programs after a compile refusal`). Orchard Mesa immediately escalates `-16` on a single geometry fence into `VK_ERROR_DEVICE_LOST`, killing the app.
   - **Fix**: Increase initial TA Parameter Buffer / freelist size in Orchard Mesa `vulkan.imagination.so` (`/vendor/lib64/hw/vulkan.imagination.so`), fix/guard G5P empty-pipeline draws & `addr.add_shift`, and avoid escalating recoverable `-EBUSY` (`-16`) geometry fence errors into permanent `VK_ERROR_DEVICE_LOST`.

4. **`SurfaceFlinger` Scudo double-free (`tombstone_16`)**:
   - `AutoBackendTexture::CleanupManager::cleanup()` hit `Scudo ERROR: invalid chunk state` because our `GaneshBackendTexture::makeImage` fallback called `releaseImageProc(releaseContext)` synchronously while `AutoBackendTexture::LocalRef` also released its ref.
   - **Fix**: Pass `releaseImageProc` as the raster release callback to `SkImages::MakeFromRaster` (or revert `patch_sf_yv12.py` once ANGLE imports `YV12` cleanly).

### 4.8 A8 GPU clock/DVFS vs Cascadia A5/A10 (2026-12-16)

Question: which Project-Cascadia solution (A5 auto clock gating, A10 host-owned perf state / firmware-DVFS off) can be ported to A8?

- **A5 (`clock_mode=2`) — not portable / not needed.** It is SGX-specific per-module gating (`CLKGATECTL`/`CLKGATECTL2`). A8 is a Rogue G5P: `t7000_boot()` already sets PMGR `MISC_ACG` bit 0 ("clock gating enable"), and the firmware + runtime PM gate the core. The A8 driver's `gate_off_ms = 40` and `autosuspend_ms = 10000` cover the idle/re-power behaviour. There is no SGX-style module mask to port.
- **A10 host-owned Fender perf state — mechanism already present, not a new port.** `pvr_apple_request_power_state()` (shared `pvr_apple.c`) writes `FENDER_POWER_STATE`; A8's `T7000_CHIP_COMMON` has `.perf_state_max = 1`. A8 exposes three full-clock states: **1 = 365 MHz, 2 = 450 MHz, 3 = 500 MHz** (`t7000_mhz`; states 4–6 are the low-power rows). Default is pinned to state 1 because only its PLL5 lock is proven on Linux.
- **A8 already has its own firmware DVFS knob.** `a8_perf_min` / `a8_perf_max` (`/sys/module/powervr/parameters/…`, mode `0644`) set the firmware governor's CONTROL floor/ceiling at firmware boot; both default `1`. Live device **2026-12-16: `a8_perf_max` changed `1 -> 2 -> 3`** (500 MHz ceiling), **`a8_perf_min` changed `1 -> 2`** (450 MHz floor); GPU was `runtime_status=suspended` after both changes, so the 450–500 MHz range applies at the next firmware boot. **After the reboot (~17:23) the module reloaded defaults `1/1`**, confirming the sysfs writes are volatile; at ~17:26 `a8_perf_max=3` and `a8_perf_min=2` were applied live again (still volatile, no boot override yet). Rollback: `a8_perf_min=1` for the 365–500 MHz range; `a8_perf_max=2`/`1` lowers the ceiling. Watch for `Fender power state 3 not reached` / `dvfs failed (-110)` / lockup after the first GPU wake.
- **Shared devfreq simple_ondemand is compiled but inactive on A8**: `t7000.dtsi` `gpu@201000000` has no `operating-points-v2`/OPP table, so `pvr_apple_opp_init()` leaves `perf_state_min=0`, `perf_state_max=1`. A full host-side DVFS port needs an A8 OPP table and validation of states 2/3; the firmware-governor path above needs neither.
- **Risks:** code comment says states 2–3 are not qualified; A7 history is `Fender power state 3 not reached` / `dvfs failed (-110)` / one GPU hang. `t7000_r0_gate()` only permits host Rogue-register access in Fender state 1 + PLL5 locked, so fault/hang diagnostics are skipped while the firmware runs in 2/3 (doorbells tolerate PLL relock). A8 has no GPU thermal zone/cooling device, so no thermal cap.
- **Live observation 2026-12-16 after setting `a8_perf_min=2`, `a8_perf_max=3`:** debugfs `dri/201000000.gpu/apple_jobs` reported `a8 perf floor 2 ceil 3`; `pm_builds` reached 455, so the driver rebuilt the firmware with the new limits; no `Fender power state N not reached` / `dvfs failed` / firmware lockup in `dmesg`. Under UI swipes and a 5–6 s `screenrecord` load, sampled Fender state was only `0x0`, `0x1` and transient `0x11` (request bit set), **never `0x2`/`0x3`** — so state 2/3 operation is not confirmed. The `screenrecord --size 768x1024` probe triggered **three `SurfaceFlinger` RenderEngine aborts** (`Failed to create a valid texture. [768,1024] ... format:1`, 17:16:58/17:17:29/17:18:11), not a GPU firmware lockup; `dmesg` had no powervr error. Stress probing stopped; debugfs was mounted read-only for diagnostics. After reboot params reset to `1/1`; live values re-applied ~17:26 as `min=2 max=3`, then ~17:27 `min=3 max=3` (pinned 500 MHz), GPU `suspended`.

### 4.9 Prepared kernel patches for 60 FPS (2026-12-16 ~18:40 CET)

Two kernel patches prepared locally in `patches/` and copied to `/mnt/build/patches-j97/`.
**Not applied** to the active tree `/mnt/build/lineage/kernel/apple/orchard` (ROM build was still running);
both pass `git apply --check` against that tree (only the uncommitted CMA DTS change is present there).
The new ARM64 asm was assembled standalone with `clang --target=aarch64-linux-gnu`; no in-kernel compile was run yet.

1. **`j97-simpledrm-xbgr8888-direct-scanout.patch`** (Faza 1 kernel side):
   - `simpledrm` primary plane advertises `DRM_FORMAT_XBGR8888` in addition to `XRGB8888`
     when the boot scanout format is XRGB8888 and not `apple,extended-range-linear`
     (`drm_sysfb_build_fourcc_list()` with two native fourccs, `sdev->formats` is
     `DRM_SYSFB_PLANE_NFORMATS(2)`).
   - `drm_sysfb_get_blit_func()` maps XBGR8888 → XRGB8888 to new
     `drm_fb_xbgr8888_to_xrgb8888_wc` (WC/iomem) or `drm_fb_xbgr8888_to_xrgb8888`
     (generic `drm_fb_xfrm` fallback).
   - New ARM64 asm `drm_fb_memcpy_rbswap32_neon` (`drm_format_helper_arm64.S`): streaming
     `ldnp`/`stnp` 64 B/iter + `tbl` byte-index R/B swap directly into WC aperture;
     scalar head alignment and tail; `.rodata` index table.
   - Why XBGR8888 and not ABGR8888: `drm_sysfb_build_fourcc_list()` strips alpha via
     `to_nonalpha_fourcc()` (ABGR8888 → XBGR8888), and the composer does
     `RemoveAlphaFormat()` before `PlaneSupportsFormat()`. With XBGR8888 in the plane
     format list, SF's default `RGBA_8888` client target (mapper → DRM `ABGR8888`)
     is imported via PRIME `AddFB2` as XBGR8888 instead of `CreateCpuConversionFramebuffer()`.
     Removes the userspace `Present()` NEON R/B swap (5.4 ms/frame), the staging dumb
     buffer, and the composer's synchronous `sync_wait()` on the acquire fence
     (`PrepareFramebuffer()` is skipped when `cpu_conversion_` is false).
   - Boot/verify: after kernel rebuild, `drmfb` log should show direct import with
     `fourcc=34324258` (`'XB24'`) and no `CPU scanout conversion` line; check colors
     (no R↔B swap) and `dumpsys SurfaceFlinger --timestats`.

2. **`j97-gpu-a8-dvfs-3-3.patch`**: defaults `a8_perf_min` / `a8_perf_max` 1/1 → 3/3
   (500 MHz floor/ceiling at firmware boot). Gated in `scripts/prep_kernel_and_j97.sh`
   behind `APPLY_A8_DVFS_3_3=1` (default off; states 2–3 still unqualified per §4.8).
   Safe override without rebuilding: kernel cmdline `powervr.a8_perf_min=1 powervr.a8_perf_max=1`.

`scripts/prep_kernel_and_j97.sh` locally updated: simpledrm patch applied by default
after `git apply --check` (after the CMA patch), DVFS patch only with `APPLY_A8_DVFS_3_3=1`.
Not yet copied to the VM (`/mnt/build/scripts/` and `/mnt/build/patches-j97/scripts/`).

### 4.10 Kernel graphics & system fix plan (2026-12-16)

1. **Kernel graphics fixes:**
   - **Direct `XBGR8888` scanout in `simpledrm`** (`j97-simpledrm-xbgr8888-direct-scanout.patch`): eliminates userspace R↔B conversion and staging buffer copy on `CLIENT` fallback (`RGBA_8888` → `DRM_FORMAT_XBGR8888` converted in-flight to WC framebuffer via NEON).
   - **Eliminate `-EBUSY` (`-16`, `"no PM set"`) in `pvr_apple_s8003.c`**: instead of failing a geometry job with `-EBUSY` when both `vm->pm[0..1]` sets are busy, wait for an idle PM set (`s8003_pm_idle`), complementing the userspace 1-slot PM throttle in `orchard-mesa-g5p-2pm-throttle.patch`.
   - **GPU CMA pool (`t7000-j97.dts`)**: bump `linux,cma` from `64 MiB` (`0x4000000`) to `128–192 MiB` so multi-app + video buffers do not exhaust contiguous CMA.
   - **GPU runtime PM & DVFS stability**: lower default `autosuspend_ms` in `pvr_apple.c` from `10000` to `1000` ms for battery savings while keeping `.fixed_perf_state = true` (state 1 default) unless higher states pass thermal/PLL5 stability testing.
2. **Other kernel fixes:**
   - **Wi-Fi (`brcmfmac`) probe timing**: switch `CONFIG_BRCMFMAC=y` → `=m` in `j97.config` (loaded after `/vendor` mounts) so `brcmfmac4350-pcie.bin` loads cleanly on first probe without PCIe `remove`+`rescan`.
   - **`pstore` / `ramoops` in `t7000-j97.dts`**: reserve a small `ramoops` region so any future kernel hang/panic preserves logs across tethered DFU reboots.
   - **2 GB RAM pressure (`zram` / `vm` tuning)**: tune `vm.swappiness` / `page-cluster` and PSI LMK thresholds to avoid OOM/zram thrashing freezes when multiple heavy apps run concurrently.

### 4.11 Kernel, HW video HAL & UI smoothness changes applied in tree (2026-12-16, pending next build)

- **Kernel (`kernel/apple/orchard` on VM + `patches/`):**
  - `j97-simpledrm-xbgr8888-direct-scanout.patch` (with `adrp`/`add :lo12:` fix in `drm_format_helper_arm64.S` for `vmlinux` linking).
  - `j97-pvr-s8003-wait-pm.patch` (`pvr_apple_s8003.c` waits on `APPLE_ENGINE_FRAG` instead of returning `-EBUSY` `"no PM set"`), plus `external/mesa` queue throttle reverted on VM.
  - `j97-dts-cma128-ramoops.patch` (`t7000-j97.dts`: `linux,cma` bumped `64 MiB -> 128 MiB`, `ramoops` node added).
- **Stateless V4L2 H.264 HW decoder (`v4l2_codec2`):**
  - `patches/v4l2-codec2-stateless-h264.patch`: `StatelessH264Parser`, Request API (`MEDIA_IOC_REQUEST_ALLOC` / `MEDIA_REQUEST_IOC_QUEUE` / `VIDIOC_S_EXT_CTRLS`), `V4L2_PIX_FMT_H264_SLICE` + `FRAME_BASED` + `ANNEX_B` + `V4L2_MEMORY_MMAP` input + 256-byte `bytesperline` stride alignment in `V4L2Decoder.cpp`.
  - Enabled via `TARGET_MEDIA_C2_HAL := v4l2_codec2` and `TARGET_V4L2_CODEC2_USE_EXAMPLE_CONFIGURATION := false` in `device-apple-j97/device.mk`.
- **Video & UI smoothness:**
  - `patches/angle-non-msaa-and-yuv-ahb.patch`: ARM64 NEON (`vst4_u8`) vectorization of `ConvertYuv420PlanesToRgba8888`.
  - `patches/drmfb-composer-device-neon-yuv.patch`: `thread_local` YUV LUTs + 2-core `std::async` in `BlitYuv420Global` and `BlitRgb32Unscaled` (`RunParallelRows` for `height >= 240 && width >= 256`) in `LayerCompositor.cpp`.
  - `device-apple-j97/device.mk`: added `ro.surface_flinger.use_content_detection_for_refresh_rate=true`, `ro.surface_flinger.max_frame_buffer_acquired_buffers=3`, `debug.sf.latch_unsignaled=1`, `ro.surface_flinger.vsync_event_phase_offset_ns=2000000`, `ro.surface_flinger.vsync_sf_event_phase_offset_ns=6000000`, `ro.hwui.texture_cache_size=36`, `ro.hwui.layer_cache_size=24`.
  - `device-apple-j97/configs/init/init.j97.rc`: `schedutil/rate_limit_us` lowered `20000 -> 4000` µs (while keeping `autosuspend_delay_ms 1000` and `setprop vendor.audio.mainline.primary_card Speakers` in `on early-boot`).

### 4.12 SystemUI crash loop after 2026-12-16 flash (`SplitScreenController` NPE)

- **Symptom:** `com.android.systemui` (`wmshell.main`) repeatedly crashes with `NullPointerException: Attempt to invoke virtual method 'boolean com.android.wm.shell.splitscreen.SplitScreenController.isLeftRightSplit()' on a null object reference` at `DefaultWindowDecoration.getRelayoutParams` (`DefaultWindowDecoration.kt:505`).
- **Root cause:** `j97` sets `ro.config.low_ram=true` (2 GB RAM), so `ActivityTaskManager.supportsMultiWindow()` / `supportsSplitScreenMultiWindow()` returns `false` and `WMShellBaseModule` leaves `SplitScreenController` as `null`. Meanwhile `lse_desktop_experience` has `com.android.window.flags.enable_window_decoration_refactor=true` (`overridable: false`), so `DesktopModeWindowDecorViewModel` creates `DefaultWindowDecoration` on `sw768dp` + `freeform_window_management`, hitting `splitScreenController.isLeftRightSplit` without a null check.
- **Fix (without ROM rebuild + persisted in tree):**
  - Added `ro.config.force_multi_window=true` to `/vendor/build.prop` on device (backup at `/vendor/build.prop.bak`) so `ActivityManager.isMultiWindowForcedOn()` returns `true` and `SplitScreenController` is instantiated at boot.
  - Added `ro.config.force_multi_window=true` to `device-apple-j97/device.mk` and synced to `/mnt/build/lineage/device/apple/j97/device.mk` + `/mnt/build/patches-j97/device.mk`.

### 4.13 New-build graphics crashes during video/camera (2026-12-16 21:02–21:13, build 19:24 UTC)

Two independent crash classes, both already known in principle (§4.6/§4.7) but now much more
visible because the 2026-12-16 build bakes in the Vulkan paths that were previously live-only.

**A. `SurfaceFlinger` abort loop — GPU firmware 3D watchdog lockup → device lost (tombstone_30/32/33)**

Kernel resets line up 1:1 with the SF tombstones (boot ≈ 21:01:41):

| kernel | tombstone | SF pid |
|---|---|---|
| 188.6 s | 21:04:50 (`tombstone_30`) | 466 |
| 607.1 s | 21:11:48 (`tombstone_32`) | 5918 |
| 675.6 s | 21:12:57 (`tombstone_33`) | 12529 |

Every reset has the same decoded event (`pvr_apple_s8003.c` `t7000_event_fault()`):
`firmware fault event type=4`, `arm 1 (the TA/3D watchdog)`, `+0x24 0x81810581` → byte 1 = `0x05`
(3D has bit 2 set) → **`locked 3D`**, `fragment submitted N done N-1` (one fragment job never
retired), `fault: EVENT_STATUS 0x0` (no MMU page fault), `TA +0x72c 0x0` (no parameter-memory
OOM), then `[drm] *ERROR* Apple GPU job lost to firmware fault` + `resetting the GPU`.

SF then aborts in `GaneshVkRenderEngine::flushAndSubmit` → `VulkanInterface::onVkDeviceFault`:
`VK_ERROR_DEVICE_LOST (non-protected)`. Skia's Vulkan device-lost path is a deliberate `abort()`,
so **every GPU reset kills SurfaceFlinger** and init restarts SF + zygote (3 SF restarts this
boot, `dmesg`: `restart --only-if-running zygote`).

**B. App abort — YV12 video buffer into HWUI Vulkan (tombstone_31, Telegram)**

`dumpsys media.metrics`, 21:09:18 (2 s before the abort): `c2.android.avc.decoder`,
854×480, `rotation-degrees=90`, `pixel-format=842094169` (**0x32315659 = `HAL_PIXEL_FORMAT_YV12`**),
`component-color-format=2135033992` (`0x7F420888`, flexible YUV), `output-surface=1`.
Then `org.thunderdog.challegram` RenderThread aborts:
`AutoBackendTextureRelease.cpp Invalid GrBackendTexture. Width==896, height==480`
(896 = 854 aligned to 64).

HWUI's Vulkan backend imports the decoder AHB directly through Mesa Vulkan, **not** through
ANGLE, so the CPU YUV fallback in `patches/angle-non-msaa-and-yuv-ahb.patch` cannot help this
path; Mesa cannot create the YUV `VkImage` → invalid `GrBackendTexture` → `LOG_ALWAYS_FATAL`.

**What is new in this build**

- `debug.renderengine.backend=skiavkthreaded`, `vendor.hwc.drmfb.bgra_client_target=1`,
  `vendor.hwc.drmfb.device_composition=1` are now in the image (they were live-only before), so
  SF is on Vulkan and cannot survive a GPU reset; composition currently reports
  `usesDeviceComposition=true usesClientComposition=false`, all layers `DEVICE`.
- GPU runs at perf state **1/1 (365 MHz)**: the build has no `a8_perf_min/max` override
  (`j97-gpu-a8-dvfs-3-3.patch` still not applied, gated off).
- New live Mesa G5P refusals (counted in a 3-minute logcat window): 68× in Telegram,
  12× in the drmfb composer service, 10× in `system_server`:
  `G5P refuses: fragment shader … addr.add_shift` (A8 has no 64-bit address add),
  `pvr/g5p: pipeline admitted without programs after a compile refusal`,
  `G5P refuses: a draw of a pipeline without G5P programs`,
  `G5P transfer refused: no CPU mapping of a tracked memory binding covers 0x…`
  (`1536x2048` RGBA buffer→image copy, i.e. GPU readback for screenshots/recents).
  So draws are being dropped and readbacks refused even outside the crash moments.

**Load context at the crashes:** `org.lineageos.aperture.dev` held a 1080p AVC encoder
(10 Mbps, 2945 ms lifetime) from 21:11:17, i.e. 31 s before the 21:11:48 reset; MediaProvider
was decoding 1080p HEVC for thumbnails at 21:02:25/21:05:23/21:12:24/21:13:30. Both mix
YUV decode + GPU preview/composition on 2 cores.

**Not yet fixed.** Candidate directions (no decision taken): Mesa Vulkan YUV-AHB import or
staging fallback (fixes B for all HWUI-Vulkan apps), YUV handling in `drmfb` as `DEVICE`
(§plan Faza 3), avoiding the fatal `abort()` on device lost, and only then the XBGR/simpledrm
+ DVFS work. Reproducing with `adb logcat` + `dmesg -w` captured before the reset is the next
diagnostic step (the main log buffer had already rotated by the time it was inspected).

### 4.14 A8 VXD (FSA) firmware `vxd-fsa.bin` (2026-12-16 ~22:20 CET)

- Extracted from the cached kernelcache (`~/.cache/orchard/files/key-0dfd404e…`);
  `AppleVXD393` `__DATA_CONST __const` FSA record at DC `+0xfe0` (`REL_1667.0_4__FSA`,
  `13_01_2015-17:51:46`): image size `0x66dc` at `__TEXT __const +0x9b40`, extra
  block `0x820` at `+0x10244`.
- `AppleVXD393` builds the full **0xe000-byte MTX RAM image**: `0xcd` filler, image at
  offset `0`, extra block at `0x66e0`, magic `0x10101010` at `0xdffc`. The Orchard
  driver `apple-vxd-msvdx.c` uploads the firmware file linearly word-by-word into
  MTX RAM, so the file must be this full 56 KiB image (not the raw 0x66dc payload).
- Saved in `device-apple-j97/prebuilts/firmware/apple/vxd-fsa.bin`
  (sha256 `6b274c576a7952d7a4f22f65adf5b1041c4329c3dfc7ce761de53668cfd4a41e`,
  md5 `51028eabab0b927af62bca43d6287fa1`).
- Deployed live to `/vendor/firmware/apple/vxd-fsa.bin` (root:root 0644,
  `vendor_firmware_file`), `rmmod apple_vxd && insmod /vendor/lib/modules/apple-vxd.ko`
  → `/dev/video3` (`apple-vxd`) registered, Wi-Fi still connected. Not yet added to
  `device.mk` `PRODUCT_COPY_FILES` (new `vendor.img` still lacks it).

### 4.15 SurfaceFlinger texture crash after switching nav mode to gestures (2026-12-16 23:22)

- Two `SurfaceFlinger` aborts (`tombstone_37` 23:22:18, `tombstone_38` 23:22:47, 29 s apart,
  both on the `RenderEngine` thread) right after switching the navigation mode to gestural.
  Not a SystemUI crash — the `Process com.android.systemui has died` line at 23:23:26 was
  our own `killall com.android.systemui` applying the 3-button RRO overlay.
- Abort message (new SF build, md5 `30cfff272b8a356e39df7d0e18f888e7`):
  `Failed to create a valid texture. [0xb400…]:[440,8] isProtected:0 isWriteable:1 format:1`
  (440×8 `RGBA_8888`, `isWriteable:1`).
- Stack: `GaneshBackendTexture::GaneshBackendTexture()` → `GaneshGpuContext::makeBackendTexture()`
  → `SkiaRenderEngine::mapExternalTextureBuffer(buffer, isRenderable=true)`
  → `RenderEngineThreaded::mapExternalTextureBuffer()`.
  `isWriteable` is the `isOutputBuffer` / `isRenderable` flag (buffer used as a render target,
  e.g. the client target / a small animated surface); Vulkan/PowerVR texture creation fails for
  this tiny 440×8 buffer and returns an invalid `mBackendTexture`.
- Cause in our `patches/sf-yv12-guard.patch` hunk in
  `compat/GaneshBackendTexture.cpp`: the new guard only tolerates an invalid backend texture
  for `!isOutputBuffer && desc.width && desc.height` (`ALOGW` + `return` → `makeImage()` then
  returns the 1×1 black `RasterFromPixmap` placeholder). For `isOutputBuffer == true`
  the original `LOG_ALWAYS_FATAL(...)` still fires, so SF aborts and restarts in a loop
  (screen black during restarts). The YUV guard itself
  (`SkiaRenderEngine::mapExternalTextureBuffer`: skip `HAL_PIXEL_FORMAT_YV12`/`YCbCr_420_888`/
  `YCrCb_420_SP`) is intentional — it is what makes YUV layers in `CLIENT` composition render
  black instead of crashing.
- Fix options (not applied yet): also avoid `LOG_ALWAYS_FATAL` for invalid output textures
  (e.g. return with invalid texture and make `makeSurface()`/client-target path handle it, or
  skip caching that buffer), or avoid mapping tiny transient buffers. Rebuilding SF needs a
  focused build (`m surfaceflinger`) with `TARGET_RELEASE=cp2a` + `USE_CCACHE=1`.
- Related composer state: v5 composer (`c9b99c9d12ca3e7df67b79273e4ce263`) forced all layers to
  `CLIENT` when a video `SurfaceView` (YUV) was present because validation required
  `num_maps > 0` for every format though YUV uses `lockYCbCr` and never mmaps. Fixed in source
  (`patches/drmfb-composer-device-neon-yuv.patch`: require `num_maps > 0` only for RGB8888/565);
  rebuilt composer v6 (`out/fixes-v6/`, md5 `2f01425099220481a388322ecea13ce3`) is pushed to
  `/data/local/tmp/fixes-v6/` but not yet bind-mounted over the APEX binary.

### 4.16 Composer v7: YUV green-square fix & shadow FB for animations (2026-12-17)

- **Green square on YV12 video (`y0=00,00 cb0=00 cr0=00`):** `ImportLayerBuffer()` in
  `LayerCompositor.cpp` had an early-return `if (!buf->is_rgb32 && !buf->is_rgb565)` before
  the direct `dma-buf` `mmap` path, forcing `CompositeLayersToXrgb8888()` into
  `GraphicBufferMapper::lockYCbCr()` (whose `minigbm`/`softpipe` `gbm_bo_map` returned
  zero-filled staging memory). Fixed by enabling direct `dma-buf` `mmap` + `DmaBufSync` for
  `buf->is_yuv` and reading `buf->y_ptr`/`cb_ptr`/`cr_ptr` directly in `CompositeLayersToXrgb8888()`.
- **System animation lag (`WC` uncached reads + zoom cache thrash):**
  - Added cached CPU shadow framebuffer (`s_shadow_fb`) in `CompositeLayersToXrgb8888()` so
    alpha-blending (`vld4_u8`) reads hit L2/RAM instead of Write-Combined `dumb_maps_[0]`, then
    copies only `dirty_rects` to `dst_base` using `ParallelWorker`.
  - Gated `ScaledLayerCache` population on a 2nd consecutive hit with identical scaled geometry
    so zooming app windows during open/close animations don't allocate/copy 12.6 MB per frame.
  - Removed `debug.sf.latch_unsignaled=1` and `vsync_*_phase_offset_ns` from `device.mk` and
    `/vendor/build.prop`.
- **Deployed live (`out/fixes-v7/`, backup in `.snapshots/2026-12-17-pre-v7/`):**
  - QS / Notification Shade animation: `sfLongCpuJankyFrames` `45 -> 0`, `sfSchedulingJankyFrames`
    `44 -> 0`, `appUnattributedJankyFrames` `107 -> 1`.
  - App open/close animation: `sfLongCpuJankyFrames` `61 -> 32`.

### 4.17 minigbm-upstream direct `dma-buf` `mmap` for YUV/linear + SystemUI GC/AOT fix (2026-12-17)

- **Root cause of persistent green video (`YV12` all zeros even with direct consumer `mmap`):**
  In `external/minigbm-upstream/gbm_mesa_driver/gbm_mesa_internals.cpp`, `gbm_mesa_bo_create`
  allocates `YV12` (`wr->get_gbm_format() == 0`) as a `4096 x H` 2D `DRM_FORMAT_R8` linear BO,
  whereas `gbm_mesa_bo_import` / `gbm_mesa_bo_map` in the **producer** (`media.swcodec` /
  `c2.android.avc.decoder`) tried to import it into `softpipe` (`dri_gbm.so`) as a 1D
  `total_size x 1` texture (`645120 x 1 > PIPE_MAX_TEXTURE_SIZE = 16384`, `stride = 896`).
  `gbm_bo_import` returned `NULL` and `gbm_mesa_bo_map` returned `MAP_FAILED`, so the software
  decoder never wrote any pixels into the `dma-buf`.
- **Fix (`patches/minigbm-upstream-lazy-import-map.patch`, deployed live in `/vendor/lib64/libminigbm_gralloc_upstream.so`):**
  For all `DRM_FORMAT_MOD_LINEAR` and non-GBM-native (YUV) formats, `gbm_mesa_bo_map` /
  `gbm_mesa_bo_unmap` now directly `mmap()`s `priv->fds[0]` + runs `DMA_BUF_IOCTL_SYNC`,
  completely bypassing `softpipe` `gbm_bo_import`/`gbm_bo_map`.
- **SystemUI animation tail stalls (`25.3%` `MarkCompact` GC + `22.4%` `nterp` + `30/60 Hz` toggle):**
  - Raised Dalvik heap headroom (`dalvik.vm.heapstartsize=16m`, `heapminfree=4m`, `heapmaxfree=16m`,
    `heaptargetutilization=0.6`) and `pm.dexopt.first-boot/boot-after-ota=speed-profile` in
    `device.mk` and `/vendor/build.prop`; AOT-compiled `com.android.launcher3` and `org.schabi.newpipe`
    with `-m speed`; pinned `min_refresh_rate=peak_refresh_rate=60.0` (removed
    `ro.surface_flinger.use_content_detection_for_refresh_rate=true`).
  - `dumpsys gfxinfo com.android.systemui` during QuickSettings pull-down:
    - Frame p90: **`350 ms -> 85 ms`** (4.1× faster)
    - Frame p95: **`550 ms -> 97 ms`** (5.7× faster)
    - Frame p99: **`4950 ms -> 150 ms`** (33× faster)
    - GPU p50/p90/p95/p99: **`11 / 15 / 17 / 21 ms`** (was `4950 ms` at p99).

### 4.18 Live display resolution override (2026-12-21, tablet-only)

- **Change (adb, no reboot/build):** set WindowManager display size override to 70% linear, then reverted to full resolution on user request.
- **Path/property:** `wm size` override (WindowManager; persisted in `/data` settings, not `/vendor`/`/system`).
- **Before:** `Physical size: 1536x2048`, no override (`adb shell wm size` reported only physical size).
- **Applied (70%):** `adb shell wm size 1075x1434` → `Override size: 1075x1434` (70% linear: 1536×0.7=1075.2, 2048×0.7=1433.6).
- **Reverted (full):** `adb shell wm size reset` → `Physical size: 1536x2048`, no override (confirmed via `adb shell wm size`).
- **Backup/rollback:** no file backup needed; revert command is `adb shell wm size reset`.
- **Persistence:** `wm size` overrides survive reboot and image flashes (stored in `/data`); lost on data wipe/factory reset or explicit reset. Current state is **no override** (full resolution).
- **Repo/VM tree:** not reflected (runtime-only tablet setting).

## 5. drmfb composer facts

- Source: `hardware/mainline/common/interfaces/graphics/composer/drmfb/` (in the VM tree).
- Stock binary lives in the APEX: `/apex/com.android.hardware.graphics.composer/bin/hw/android.hardware.graphics.composer3-service.drmfb`, md5 `30654c618d1b5026f16408c73ed99647`.
- Vendor override: `/vendor/bin/hw/…drmfb` + `/vendor/etc/init/android.hardware.graphics.composer3-service.drmfb.rc` (`override`, `disabled`, `on early-init setprop vendor.hwc.drmfb.cpu_conversion 1`). The APEX rc trigger `apex.com.android.hardware.graphics.composer.ready=true` still starts it.
- **Vendor binary needs APEX NDK libs**: at early boot the vendor linker namespace does not include the composer APEX, so a binary in `/vendor` fails with `CANNOT LINK EXECUTABLE … library "android.hardware.graphics.composer3-V5-ndk.so" not found` (or `android.hardware.drm.common-V1-ndk.so` needed transitively by `composer3-V5-ndk.so`), composer restarts, and **SurfaceFlinger never starts**. Fix that is on the `vendor` partition: copy `android.hardware.graphics.composer3-V5-ndk.so`, `android.hardware.graphics.common-V7-ndk.so`, `android.hardware.common-V2-ndk.so`, and `android.hardware.drm.common-V1-ndk.so` into `/vendor/lib64/` (and ensure `/vendor/bin/hw/android.hardware.graphics.composer3-service.drmfb` has `hal_graphics_composer_default_exec` SELinux context).
- Runtime props: `vendor.hwc.drmfb.cpu_conversion`, `vendor.hwc.drmfb.debug_import`, `vendor.hwc.drmfb.swap_rb`, `vendor.hwc.drm.device`. All read at open; changing them needs a composer restart.
- Restart sequence that works:
  `setprop ctl.stop vendor.hwcomposer-3.drmfb` → replace binary → `restorecon` → `setprop ctl.start …` → `setprop ctl.start surfaceflinger`.
  (`onrestart restart surfaceflinger` only fires on crashes, not on `ctl.stop`, so SF must be started explicitly.)
- Logs to verify the fast path: `Opened /dev/dri/card0 … cpu_conversion=1`, `CPU scanout conversion fourcc=34324241 -> 34325258 path=neon-channel-swap`.
- Patches: `/mnt/build/patches-j97/drmfb-composer-neon-channel-swap.patch` (in tree, applied), `/mnt/build/out-j97/drmfb-composer-rgbx-client-target.patch` (built once, rejected — see §4.4).

## 6. Open questions / next steps

1. **Stay at 30 Hz** (or 20 Hz) — free win, already applied. Ask the user about perceived smoothness.
2. **Rebuild without CRC32** so bionic stops trapping (option: `TARGET_CPU_VARIANT` / `-mcpu` without `+crc`). Repo-wide, affects libc/AEPX `runtime`; expect a few hours plus a flash.
3. **BGRA_8888 zero-copy** — **achieved live via `adb`** with `skiavkthreaded` + `vendor.hwc.drmfb.bgra_client_target=1` (patches saved in `patches/skia-vk-bgra8888.patch` and `patches/drmfb-composer-bgra-client-target.patch`, also in `/mnt/build/patches-j97/`). Next: verify colors on screen are normal (no R↔B swap) and persist the two properties in `device.mk` / `init.j97.rc` if desired.
   *(Alternative for GL `skiaglthreaded`: `patches/j97-simpledrm-xbgr8888-direct-scanout.patch` prepared — adds XBGR8888 plane format + NEON R/B swap in the kernel copy so RGBA_8888 client targets import directly; see §4.9. Not applied yet.)*
4. **Composer-side composition** (flatten in the composer instead of the GPU) would remove the 8 ms RenderEngine cost — largest win, largest effort.
5. Unanswered: why the kernel logs non-zero `result 0x…` values in `A8 timeline raw:` lines (possible GPU faults), and what dominates the launcher's remaining ~65 ms frame time.
6. **A8 GPU clock experiment (not started):** try `a8_perf_max=2` (450 MHz) with `a8_perf_min=1`, then pin `2/2`; 500 MHz (`3`) only after stability. See §4.8. No reboot needed, but only if the user approves changing GPU power state. Patch to make 3/3 the default is prepared in `patches/j97-gpu-a8-dvfs-3-3.patch` (gated in `prep_kernel_and_j97.sh`).

## 7. Build-side history (moved out of AGENTS.md)

### 7.1 Orchard Mesa / Android glue

### 7.16 Android boot helper app (2026-12-18)

New application `app/` added to the repository. This Android application provides
a UI for:

- Selecting an m1n1 boot payload file
- Verifying MD5 checksums of payload, kernel, ramdisk and DTB (expected values
  pinned from the 2026-12-18 successful boot)
- Extracting kernel.gz, ramdisk.cpio.gz and the apple,j97 DTB from the payload
  at the offsets used by `scripts/boot_system.sh`
- Running ADB commands (devices check, wait for ADB, wait for boot completed)
- Displaying operation logs in the UI

The app is structured as a standard Android Studio project with Kotlin source,
AndroidManifest, layout XMLs and Gradle build files. It can be built with GitHub
Actions (`.github/workflows/build-android.yml`). The app runs on rooted Android
devices and assists in the boot verification/extraction workflow that complements
the `scripts/boot_system.sh` script used for actual iPad booting via orchard.

Changes:
- `settings.gradle` — added `:app` include
- `build.gradle` (root) — added build configuration
- `app/build.gradle` — Android application plugin, SDK 33, Kotlin 1.9.0
- `app/src/main/AndroidManifest.xml` — app manifest with launchable activity
- `app/src/main/res/layout/activity_main.xml` — UI layout with payload selection,
  checksum fields, extraction/ADB buttons and log area
- `app/src/main/res/values/strings.xml` — string resources
- `app/src/main/java/com/j97/bootsystem/MainActivity.kt` — Kotlin activity
  implementing payload selection, MD5 verification (compute MD5 of selected file
  and compare against expected values from boot_system.sh), asset extraction
  (kernel, ramdisk, DTB copied to /data/local/tmp/), and ADB command execution
  (devices check, wait for ADB, wait for sys.boot_completed)
- `.github/workflows/build-android.yml` — GitHub Actions workflow that assembles
  the release APK and uploads it as an artifact

This app does not itself boot the iPad — that requires the `orchard` binary and
physical DFU mode entry. Instead it provides the extraction/verification steps
that `boot_system.sh` performs, plus ADB wait logic, all from within an Android
application that can run on a rooted phone or tablet for convenience during the
development workflow.

- Mesa does **not** contain a PowerVR Gallium driver. `dri_gbm.so` is Mesa's GBM backend linking `libgallium_dri.so`; it is unrelated to the kernel driver and the Vulkan HAL.
- `BOARD_MESA3D_VULKAN_DRIVERS := imagination` builds Orchard's PowerVR Vulkan HAL from source as `/vendor/lib64/hw/vulkan.imagination.so` (`ro.hardware.vulkan=imagination`). The old `mesa-android-pvr7600.zip` prebuilt is not used; keep only as fallback.
- `BOARD_MESA3D_GALLIUM_DRIVERS := softpipe` provides the Gallium DRI backend for Mesa GBM without LLVM/llvmpipe. Orchard's Meson does **not** accept the `swrast` alias, only `softpipe`.
- GLES goes through ANGLE; graphics allocator is `minigbm-upstream` with `TARGET_MINIGBM_PLATFORM := gbm_mesa`, `TARGET_INITIAL_BRINGUP := false`.
- An empty `BOARD_MESA3D_GALLIUM_DRIVERS` breaks `minigbm-upstream`: the glue's placeholder rule `touch`es a non-existent `dri_gbm.so` and `llvm-strip` fails. Never fabricate `.so` files after Meson install; only declare modules Meson actually installs.
- Orchard Mesa installs `libvulkan_powervr_mesa.so`, but the HAL module must be `vulkan.imagination.so`: keep `MESA_VK_LIB_SUFFIX_imagination := imagination` and `MESA_VK_BIN_SUFFIX_imagination := powervr_mesa`. Never point `MESA3D_VULKAN_imagination_BIN` at `libvulkan_imagination.so` (0-byte placeholder → `llvm-strip` failure).
- `patches/orchard-mesa-android/u_thread-android.patch` guards glibc-only `pthread_setattr_default_np` with `!defined(__BIONIC__)`; `sync_and_prep.sh` reapplies it.
- `patches/orchard-mesa-android/g5p-const-texel.patch` keeps the A8 G5P texel checker const-correct with current NIR headers.
- `patches/orchard-mesa-android/zstd-visibility.patch` lets `//external/mesa` and `//vendor/mainline/services/generic_init` use `libzstd` (AOSP visibility only names `external/mesa3d`).
- `patches/orchard-mesa-android/pvr-android-wsi.patch` adds `VK_ANDROID_native_buffer` and `VK_ANDROID_external_memory_android_hardware_buffer` to `pvr_android.c` (ported from LinageOnIPhone `loi-mesa-a11`, based on `panvk_android.c`).
- Mesa entry point is `external/mesa/android/Android.mk` (allowlisted in `androidmk_denylist.go`). Do **not** add `external/mesa/Android.mk` — Soong aborts with "Found blocked Android.mk file".
- Orchard Mesa revision used: `24572dc0f885bcbd06d57cdeff51157b443e8e3c` (includes `src/imagination/g5p`, A8/T7000 BVNC 3.10.4.5). It is experimental, explicitly not Vulkan conformant, and refuses several A8 texture/render-target/multisample/LOAD operations.
- Host tools: `pdsc_precomp` and `pco_clc` must be built in a **native x86_64** Meson tree from the same Orchard commit and installed into `prebuilts/mesa-build-dep/bin`; the Android cross build uses `mesa-clc=system` and `precomp-compiler=system`. `precomp-compiler=enabled` tries to link host tools against Android libs and fails. `mesa_clc`, `vtn_bindgen2` and the wrapper/lib64 loader come from `prebuilts/mesa-build-dep`.
- VM needs `python3-mako` and `ninja-build` (Ninja 1.11.1); `scripts/setup_vm.sh` installs them.
- Obsolete AMD-related Meson args and the invalid `xmlconfig=enabled` option were removed from the local glue — do not reintroduce when syncing Orchard sources.
- `sync_and_prep.sh` also populates the snowcastle helper utilities (`makez2fw`, `hKernelFWExtractor`, `hcdpack`) whose `Android.bp` files Soong parses even though their sources are manual downloads.

### 7.2 Older build incidents

- A full build once stopped because the Mesa glue declared `dri_gbm.so` as a dummy output while Meson installed nothing (Gallium list empty). Fixed as described above.
- The ROM was previously built with a prebuilt PowerVR Vulkan HAL; it was switched to Orchard Mesa from source at the user's request, which is why the host-tool plumbing exists.

## 8. 2026-12-17: VM-slot exhaustion, composer v9, HW video decode status

- **Browser/GPU crash root cause (`EGL_CONTEXT_LOST` in Jelly `tombstone_43` at 13:22):**
  T7000 uses `T7000_SLOTS=8`, `T7000_SLOT_FIRST=1` => only **7 host VM slots**, while
  Android keeps 9–10 live Vulkan/RenderEngine VMs. The 8th+ VM submit fails with
  `-EBUSY`; dmesg: `job not submitted: every VM slot is taken (-16)`; Mesa reports
  `G5P: device lost: job=geometry fence status=-16` and aborts `RenderThread`.
  Debugfs `/sys/kernel/debug/dri/1/apple_jobs` confirms `a8 live vm_states 9..10`
  (remount debugfs with `mount -t debugfs none /sys/kernel/debug` after boot).
- **Kernel fix (built, not yet booted):** `patches/j97-pvr-s8003-vm-slot-reclaim.patch`
  adds `s8003_vm_reclaim_slot()`: when no free slot exists, take the slot of an idle,
  evictable VM (`t7000_vm_evictable()`), wait GPU idle, clear the slot in firmware
  (`s8003_slots_load(...,0,0)`), detach victim (`slot[0]=0`, `attached=0`,
  `t7000.built=0`), give slot to the requester; victim rebuilds PM on its next submit.
  Adds `slot_reclaims` statistic and `slots used/total reclaimed` to `apple_jobs`.
  `m kernel` succeeded (`EXIT_CODE=0`, kernel 2026-12-17 12:40, log
  `/mnt/build/logs/kernel-slot-reclaim-20261217-123630.log`). Patch copied to
  `/mnt/build/patches-j97/`; `scripts/prep_kernel_and_j97.sh` updated to apply it.
  `m m1n1-boot` was still running at 13:45 (`/tmp/current_boot_log` on VM); payload not
  yet assembled/deployed; reboot awaits explicit user approval.
- **Composer v9 (built, not yet deployed):** md5 `7bb6af16e637183518b19723f974655d`,
  237744 bytes at VM `out/target/product/j97/apex/com.android.hardware.graphics.composer.drmfb/bin/hw/android.hardware.graphics.composer3-service.drmfb`;
  non-owning `PreparedLayer::yuv_view` fixes YUV crash. Running composer is v8
  (md5 `54774de05ef2e8861d621eb06c474f2c`).
- **Live tuning active:** CPU `scaling_min_freq=600000`, `/data/local/tmp/touchboost`
  (1512000 for 1500 ms after touch), GPU `a8_perf_max=3`, `a8_perf_min=1`.
- **HW video decoding is NOT working / not exposed yet (verified 13:42–13:43):**
  `apple_vxd` module loads, `/dev/video3` = `apple-vxd`, and
  `android.hardware.media.c2-service-v4l2` is running, but dumping
  `android.hardware.media.c2.IComponentStore/default` shows **Supported components:
  NONE**. `V4L2ComponentStore::Create()` only registers decoders when
  `ro.vendor.v4l2_codec2.decoder.supported.{h264,vp8,vp9,hevc,av1}` are true; **none of
  these vendor props are set on the device** (and there is no `/vendor/etc/media_codecs*.xml`).
  Therefore all playback still uses software `c2.android.*` decoders (the source of the
  YV12/GPU crashes). The `v4l2-codec2-stateless-h264` patch is present in the tree but
  never enabled/exposed; vxd firmware was deployed live from `/vendor/firmware/apple/vxd-fsa.bin`.
  Next: set the vendor props (e.g. `ro.vendor.v4l2_codec2.decoder.supported.h264=1`) in
  `device.mk`, expose the component rank in media codecs XML, then run a real H.264
  decode test; do not claim HW decode works until the component is listed and decodes.

### 8.1 SurfaceFlinger crash-loop after first boot of slot-reclaim kernel (2026-12-17 14:32–14:35)

- **Symptom:** after booting `out/m1n1-boot-slot-reclaim.bin` (kernel `7.3.0-rc1+` build
  12:40), SurfaceFlinger restarted endlessly and aborted with
  `Could not initialize Vulkan RenderEngine!` / `init: Could not find any physical
  devices, bailing`. `/dev/dri` had only `card0` (simpledrm), no `card1`/`renderD128`.
- **Root cause:** the boot payload was new, but `/vendor/lib/modules` still held the
  `.ko` files from the 2026-12-16 20:34 build. The kernel rejected almost every old
  module at insmod with `failed to validate module [...] BTF: -22`, so `gpu-sched.ko`,
  `drm_exec.ko`, `drm_gpuvm.ko` and `powervr.ko` never loaded and Vulkan had no GPU
  device. Fresh matching modules were already in the VM build output at
  `/mnt/build/lineage/out/target/product/j97/vendor/lib/modules` (timestamps 12:44).
- **Fix applied live:** backed up old modules to
  `/data/local/tmp/modules-old-20261217.tgz` and locally
  `/tmp/opencode/j97-backups/modules-old-20261217.tgz`; remounted `/vendor` rw,
  pushed/extracted the VM modules into `/vendor/lib/modules`, fixed ownership/mode
  (`root:root 0644`) and `restorecon -RF /vendor/lib/modules`. Loaded
  `drm_exec.ko`, `gpu-sched.ko`, `drm_gpuvm.ko`, `powervr.ko` with `insmod`:
  `powervr 201000000.gpu: A8 GPU: CORE_REVISION 0x00030a00 CORE_ID 0x011b0405`,
  `[drm] Initialized powervr 1.0.0 ... on minor 1`, `/dev/dri/card1` and
  `/dev/dri/renderD128` appeared. SurfaceFlinger (pid 5042) and drmfb composer v9
  (pid 5063) started, `sys.boot_completed=1`, launcher focused.
- **Important:** `/vendor` writes survive reboot, but the old local `out/vendor.img`
  (2026-12-16) does not contain the new modules — flashing it again would recreate the
  crash loop. Always deploy the kernel and its matching `/vendor/lib/modules` together
  (new modules are in VM `out/target/product/j97/vendor/lib/modules`). Other old
  modules that failed BTF validation (bluetooth, v4l2-h264, etc.) were also replaced
  on disk but not reloaded live; they will load correctly on next boot.

## 9. 2026-12-17 (cd.): Mesa dmabuf fallback, patch audit, HW decoder fixes in progress

### 9.1 Launcher icons / NewPipe thumbnails fixed (Mesa)

- Root cause: PowerVR drm winsys `pvr_drm_winsys_buffer_map()` failed for
  imported/shared BOs; fixed by `patches/orchard-mesa-android/pvr-dmabuf-mmap-fallback.patch`
  (fall back to mmap via the dma-buf fd using `pvr_drm_winsys_buffer_get_fd()`).
  Applied in the VM Mesa tree; `m vulkan.imagination` succeeded
  (`/mnt/build/logs/vulkan-dmabuf-fallback-20261217.log`).
- New live HAL `/vendor/lib64/hw/vulkan.imagination.so` md5
  `b3330dba2a2cdaea08b8d0fa7ada8d15`; old HAL md5
  `f1f352fd7bc978bc277594d3a1a62bd1`, backups at
  `/tmp/opencode/j97-backups/vulkan.imagination.so.before-dmabuf-fallback` and
  `/data/local/tmp/vulkan.imagination.so.bak-dmabuf`. `restorecon` set
  `u:object_r:same_process_hal_file:s0`.
- **Never overwrite a mapped `.so` in place with `cp`:** deploying this HAL with `cp`
  over the running file caused SurfaceFlinger (old pid 5042) to crash in the old
  mapped inode on `unmapExternalTextureBuffer`, restarting the framework. The new SF
  (pid 8508), system_server (pid 8589) and launcher came up cleanly with the new HAL;
  user confirmed launcher icons and NewPipe thumbnails work, and G5P
  `transfer-refused` errors stopped after 14:50:12. Future live HAL replacements must
  write a temp file and atomically `mv`/rename it over the target, then `restorecon`.
- Composer v9 is live (md5 `7bb6af16e637183518b19723f974655d`; v8 backup at
  `/data/local/tmp/backup-composer-v8/`, `out/fixes-v9/`). Supersedes the "not yet
  deployed" status in §8.
- VM `/mnt/build/patches-j97/orchard-mesa-g5p-2pm-throttle.patch` differs from the
  local copy (md5 `46c8164b...`) and includes the dmabuf fallback hunk. The 1-slot PM
  throttle was intentionally reverted on the VM and is superseded by the kernel
  `j97-pvr-s8003-wait-pm.patch`; do not reapply it.

### 9.2 Patch audit resolutions and sync plumbing

- APPLIED and verified in the VM tree: `j97-pvr-s8003-vm-slot-reclaim.patch`,
  `j97-pvr-s8003-wait-pm.patch`, `j97-dts-cma128-ramoops.patch`,
  `drmfb-composer-neon-channel-swap.patch` / `drmfb-composer-device-neon-yuv.patch`,
  `skia-gl-non-msaa-sample-count.patch`, `skia-vk-bgra8888.patch`, all three
  `minigbm-upstream-*` patches, `scudo-arm64-disable-hardware-crc.patch`,
  `orchard-mesa-android/zstd-visibility.patch`,
  `lineage-build-manifest-no-revision.patch`, `v4l2-codec2-stateless-h264.patch`,
  `angle-non-msaa-and-yuv-ahb.patch`, and the Mesa patches (except noted drifts).
- DRIFT notes: `j97-gpu-cma-64mb.patch` is superseded by `j97-dts-cma128-ramoops.patch`
  (DTS has 128 MiB CMA at `0x8000000` + ramoops). `j97-simpledrm-xbgr8888-direct-scanout.patch`
  functionality is already in the kernel tree (`drm_fb_xbgr8888_to_xrgb8888_wc`,
  `drm_fb_memcpy_rbswap32_neon`); likely context drift. `orchard-kernel-android-j97.patch`
  drift: its `ANDROID_USB_CONFIGFS_UEVENT` changes are absent, but the prep script
  downloads current upstream Android patches (`ANDROID-usb-gadget-configfs-Add-Uevent...`),
  so it is likely obsolete; confirm before removing. `j97-gpu-a8-dvfs-3-3.patch` remains
  intentionally gated behind `APPLY_A8_DVFS_3_3=1`.
- `connectivity-494663.patch` was only local: copied to VM
  `/mnt/build/patches-j97/connectivity-494663.patch` and applied to VM
  `packages/modules/Connectivity` (1-line `ClatCoordinator` change; prep still has
  `repopick -f 494663`).
- `angle-non-msaa-and-yuv-ahb.patch` is now hooked in `scripts/sync_and_prep.sh`.
- `v4l2-codec2-stateless-h264.patch` regenerated (48448 bytes) to include the 2 MiB
  input size and 8 input buffers changes; hooked in `sync_and_prep.sh`.
- `sf-yv12-guard.patch` exists only locally (historical live SF patch); superseded by
  `drmfb-composer-device-neon-yuv.patch` (which embeds the BGRA fallback).
- Firmware packaging fixed: `j96-oscar.bin` copied into
  `device-apple-j97/prebuilts/firmware/apple/`; `j96-oscar.bin` and `vxd-fsa.bin`
  added to `device.mk` `PRODUCT_COPY_FILES` and to the sync script copy list; synced
  to the VM patch staging dirs and active `device/apple/j97` tree.

### 9.3 Hardware video decoder (built, not yet deployed/booted)

- Device props/XML already in the tree: `ro.vendor.v4l2_codec2.decoder.supported.h264=1`,
  `decode_concurrent_instances=4`, `debug.stagefright.c2-poolmask=0xf50000`;
  `configs/media/media_codecs_c2.xml` gives `c2.v4l2.avc.decoder rank="512"`.
- Three blockers found:
  1. `apple-vxd` did not register `V4L2_CID_MIN_BUFFERS_FOR_CAPTURE`, so v4l2_codec2
     `V4L2Decoder::getNumOutputBuffers()` `VIDIOC_G_CTRL` failed.
  2. `DecodeInterface.cpp` used 16 MiB × 16 V4L2 input buffers = 256 MiB CMA, exhausting
     the 128 MiB CMA pool and leaving partial/stuck buffers.
  3. Capture queue used `vb2_dma_contig_memops` and rejected non-contiguous
     gralloc/Mesa `drm_gem_shmem` dma-bufs (`contiguous chunk is too small`).
- Implementing patch `patches/j97-vxd-dma-sg-min-buffers.patch`:
  - `apple-vxd-v4l2.c`: register `V4L2_CID_MIN_BUFFERS_FOR_CAPTURE` (1..32, default 1)
    and account for it in `nctrls + 1`; switch both V4L2 queues to
    `vb2_dma_sg_memops`; `buf_init` maps the plane `sg_table` instead of a contiguous
    DMA address. `Kconfig` selects `VIDEOBUF2_DMA_SG`.
  - `apple-vxd-gart.c` / `.h`: VA bitmap allocator over the 4 GiB GART aperture (first
    fit from 256 MiB, preserves 64 KiB alignment for command buffers); new
    `apple_vxd_gart_map_sgt()` maps every scatterlist page into one contiguous device
    VA range; `map_at()` still supports the firmware identity VA and reserves bitmap
    pages; `unmap()` clears PTEs and bitmap pages.
  - `v4l2_codec2`: `DecodeInterface.cpp` sets `kInputBufferSizeFor1080p = 2 MiB`
    (comment fixed) and `V4L2Decoder.h` sets `kNumInputBuffers = 8` (comment updated).
- Capture still wants 25 buffers (output delay 16 + 4 + 3 + 2) × ~4.7 MiB ≈ 118 MiB of
  system memory; the GART scatter aliases avoid CMA contiguity. The device currently
  has `apple_vxd` loaded (refcount 0) and `videobuf2-dma-sg.ko` on disk, so a live
  module swap + media.c2 service restart may be possible after building; reboot still
  requires explicit user approval. Do not claim HW decode works until the component is
  listed and a real H.264 decode succeeds.
- Build note: the VM `lunch lineage_j97-userdebug` combination is invalid; use
  `breakfast j97 userdebug || lunch lineage_j97-cp2a-userdebug` (as in
  `scripts/build_rom.sh`). No rebuilt kernel/module/payload or v4l2 service deployed yet.
- Still pending in this workstream: `apple_z2.c` touch-controller boot retry
  (`n1_boot_pending`/capped exponential backoff 1/2/4/8/16/30 s), silent Android audio
  root cause, sensors currently mock until `apple-oscar` loads on next boot.

## 10. 2026-12-18: live VXD module swap, touch watchdog prep, rebuild state

### 10.1 Live changes on the iPad (`j97`)

Supersedes the "not yet deployed" status for the VXD module in §9.3. Only the following
changes were made on the device itself; the touch watchdog and vendor config changes
below are **not** live on the tablet yet.

- Backed up the previous live files to `/data/local/tmp/backup-vxd-20261218/`:
  - `apple-vxd.ko` old md5 `86e3aa71925e53c877521f0bf8411598`
  - `modules.dep` md5 `2c4f2bef04c25e6122e7c59d166ed87f`
  - `android.hardware.media.c2-service-v4l2` md5 `5e4dd9ee88ef3f09ff303f84a06b2cfc`
- Stopped only `android-hardware-media-c2-v4l2-hal`, verified its process was gone,
  `rmmod apple_vxd`, remounted `/vendor` rw (it is currently still mounted `rw`), and
  replaced the module files atomically via temp file + `mv`, `root:root 0644`,
  `restorecon`:
  - `/vendor/lib/modules/apple-vxd.ko` -> md5 `75198745392f69f7b6618559706fa0da`
  - `/vendor/lib/modules/videobuf2-dma-sg.ko` -> md5
    `024b101edf7583558b01625835a13644`
  - `/vendor/bin/hw/android.hardware.media.c2-service-v4l2` was left on disk unchanged
    (already md5 `5e4dd9ee88ef3f09ff303f84a06b2cfc`), only restarted.
- Loaded `videobuf2-dma-sg.ko` first, then `apple-vxd.ko` with `insmod`; live
  `apple_vxd` build-id is `14530afd39a71fd25ef62e00a329b9a23d0fd784`, matching the
  freshly built module in local `out/fixes-v10/`. Restarted
  `android-hardware-media-c2-v4l2-hal` (pid 2608 at the time).
- Set `ro.vendor.v4l2_codec2.decoder.supported.h264=1` live with `setprop`. After the
  restart, `dumpsys android.hardware.media.c2.IComponentStore/default` lists
  `c2.v4l2.avc.decoder` (`video/avc`, rank 128).
- **Live test result — HW decode still not confirmed:** playing
  `/sdcard/Movies/test_h264_baseline.mp4` in VLC after forcing a cold start showed
  CCodec logs for `[c2.android.avc.decoder#449]` (`MediaCodec via NDK opened`, first
  picture decoded), i.e. VLC still selected the software decoder. The v4l2 store had no
  active components when dumped afterward. A real `c2.v4l2.avc.decoder` decode/frame
  output is still required before claiming hardware decoding works.
- **Not persistent across reboot yet:**
  - `ro.vendor.v4l2_codec2.decoder.supported.h264=1` is only a live prop; the
    installed vendor build.prop lacks it, so it will disappear on reboot unless the
    vendor image is rebuilt or set early by init.
  - `/vendor/lib/modules/modules.dep` is still the old file (md5
    `2c4f2bef04c25e6122e7c59d166ed87f`); it does not reflect the new
    `apple-vxd` -> `videobuf2-dma-sg` dependency. Manual loading worked live, but
    boot-time ueventd/modprobe ordering must be updated (or init must explicitly load
    dma-sg first) before the next reboot.

### 10.2 Touch watchdog / restart retry (repo and VM only, not live)

- Added kernel patches and hooks:
  - `patches/j97-z2-j71t-restart-retry.patch` — retry full `apple_z2_j71t_boot()`
    after runtime resync failure with capped 1/2/4/8/16/30 s backoff.
  - `patches/j97-z2-touch-watchdog.patch` — sysfs `watchdog`/`restart`/`state`
    attributes and 10 s unlock / 20 s stuck-contact restart logic in `apple_z2.c`.
  - `scripts/prep_kernel_and_j97.sh` applies both.
- Added userspace watchdog:
  - `device-apple-j97/configs/init/touch-watchdog.sh` — logs via `log -t
    touch-watchdog`, arms kernel watchdog after unlock, disarms on lock/screen off,
    and unbinds/rebinds `spi0.0` if the touch input node disappears.
  - Service + `sys.boot_completed=1` trigger in `init.j97.rc`; copy rule in
    `device.mk`.
  - Synced to VM staging `patches-j97/` and active VM `device/apple/j97/` tree.
- **Not live on device:** the current booted kernel has no
  `/sys/bus/spi/devices/spi0.0/{watchdog,state}` and `/vendor/bin/touch-watchdog.sh`
  / updated vendor init rc are not installed on the tablet. Requires rebuilt
  kernel/modules/payload and vendor image deployment (or controlled live push) later.
- Also added `patches/mainline-ffmpeg-c2-xml-filename.patch` and hooked it in
  `scripts/sync_and_prep.sh` to resolve the mainline/common ffmpeg Codec2 XML filename
  collision with j97's v4l2 Codec2 config.
- **VM build state:** after the VM restart, `/mnt/build/lineage/out` is an empty,
  root-owned local-SSD mount (`md0`). The kernel rebuild failed with `Permission
  denied` creating `/mnt/build/lineage/out/.microfactory_Linux_intermediates` and
  `Don't have a product spec for: 'lineage_j97'`. Fix ownership
  (`sudo chown <USER>:<USER> /mnt/build/lineage/out`) and rebuild with
  `source build/envsetup.sh && lunch lineage_j97-cp2a-userdebug`; expect a longer
  full rebuild because `out` was lost. Build log:
  `/mnt/build/logs/kernel-touch-watchdog-20261218.log` (`EXIT=1`).
- Local `out/fixes-v10/` artifacts remain only local (`out/` ignored):
  `apple-vxd.ko` `751987...`, `videobuf2-dma-sg.ko` `024b101...`, `apple_z2.ko`
  `f34c71...`, media service `5e4dd9...`, plus `MD5SUMS`.

## 11. 2026-12-18: tablet reboot aftermath, build-vs-live difference record, VM parity

### 11.1 Reboot aftermath (15:53–15:55, not initiated by assistant)

- The iPad rebooted around 15:53; after boot `sys.boot_completed=1`, Wi-Fi
  `wlan0` got `192.168.0.1/24` (wifi OK).
- `/vendor` disk files persisted (1217 files, including new `apple-vxd.ko`
  `75198745392f69f7b6618559706fa0da`, `videobuf2-dma-sg.ko`
  `024b101edf7583558b01625835a13644`, composer v9, `media_codecs_c2.xml`,
  firmware). `apple-vxd.ko` failed at boot:
  `apple_vxd: Unknown symbol vb2_dma_sg_memops (err -2)` because old
  `modules.dep` (`2c4f2bef04c25e6122e7c59d166ed87f`) does not order
  `videobuf2-dma-sg` before `apple-vxd`, so neither `apple_vxd` nor
  `videobuf2_dma_sg` is loaded. `ro.vendor.v4l2_codec2.decoder.supported.h264`
  was a live-only prop and is empty again; `c2.v4l2.avc.decoder` is not exposed.
- Touch watchdog sysfs still absent (`/sys/bus/spi/devices/spi0.0/watchdog`
  invalid); touch works via existing `apple_z2`.
- Hardware H.264 decode is **still not working/confirmed** until boot loading
  and persistent prop are fixed and a real `c2.v4l2.avc.decoder` decode is seen.

### 11.2 Complete tablet-vs-build difference inventory

- Added `notes-build-differences.md` with full hashes and file lists:
  - `/vendor`: image 1192 files vs live 1217; **108 differing common files**
    (`build.prop`, 4 libs: `vulkan.imagination.so`,
    `libminigbm_gralloc_upstream.so`, `android.hardware.common-V2-ndk.so`,
    `android.hardware.graphics.common-V7-ndk.so`; and 103 `lib/modules/*.ko`)
    plus **25 live-only files** (composer v9 + rc, `media_codecs_c2.xml`,
    `apple/vxd-fsa.bin`, `apple/j96-oscar.bin`, 14 `brcm` firmware files,
    2 composer/drm NDK libs, `build.prop.bak`, empty `modules.load`); 0
    image-only.
  - `/system`: 6180 files on both sides; **3 differing**: `bin/surfaceflinger`
    (`30cfff27...` live vs `fd992938...` image), recompiled
    `Launcher3QuickStep.odex`/`.vdex`; all other hashes match the image
    (including ANGLE libs, `libhwui.so`, `libgui.so`, `build.prop` files).
  - Runtime differences (live prop, sysfs, `/data/local/tmp` helpers/backups)
    listed as not part of build images.

### 11.3 AGENTS.md parity rules + VM/local state verification

- Added mandatory section to `AGENTS.md`: keep local repo ↔ VM staging
  (`/mnt/build/patches-j97`) ↔ active `/mnt/build/lineage` tree identical,
  verify md5/diff before/after builds, and **unconditionally record every
  tablet-only live change in `notes.md` + `notes-build-differences.md`**.
- Verified after sync (15:05 UTC):
  - active `/mnt/build/lineage/device/apple/j97` = local `device-apple-j97`
    (34/34 identical md5); `/mnt/build/patches-j97/device-apple-j97` identical.
  - local `patches/` (44 files) all present/identical in
    `/mnt/build/patches-j97`; VM has extra root staging copies
    (`BoardConfig.mk`, `device.mk`, `init.j97.rc`, `j97.config`,
    `modules.load.normal`, media, Vulkan prebuilt, firmware prebuilts,
    `m1n1.bin`) matching local device tree hashes, plus VM-only helpers.
  - local `scripts/` 13 shared files identical in `/mnt/build/scripts`;
    VM keeps 6 extra VM-only scripts.
  - patched trees in VM: kernel `apple_z2.c` has retry+watchdog markers;
    ANGLE, v4l2_codec2, mainline/common patches applied (`git status` clean to
    expected modified set).
- **VM kernel build in progress:** started 14:56 UTC in tmux `kbuild` via
  `/mnt/build/scripts/build_kernel_touch_watchdog.sh` after fixing
  `out` ownership (`chown <USER>:<USER>`); log
  `/mnt/build/logs/kernel-touch-watchdog-20261218b.log`. At 15:05 UTC
  `soong_build` generating `out/soong/build.lineage_j97.ninja` (bootstrap 99%,
  siso reporting memory stall warnings; process alive). Wait for completion,
  inspect errors, copy new payload/modules to local `out/`, verify md5s,
  update `scripts/boot_no_wifi_gpu.sh` default payload and notes.

## 12. 2026-12-18: minimal iOS-critical partition backup (while in recovery)

- Device was in Lineage recovery (`adb` serial `<ADB_SERIAL>`, root, `ro=1` aux
  ASP namespaces). Saved a minimal raw backup to
  `artifacts/ipad-j97-ios-partitions-20261218/` (gitignored, mode 700 dir /
  600 files), not a full disk image.
- Contents = all nine auxiliary ASP namespaces (`asp0n2..asp0n10`, 7,864,320 B)
  plus primary/backup GPT metadata from `asp0n1` (2 × 32,768 B); total raw
  image data **7,929,856 B (7.5625 MiB)**. Every dump SHA-256 matched between
  tablet and host; `SHA256SUMS` verifies locally; `MANIFEST.txt` records
  layout/restore caveats; `device-sha256.txt` holds device-computed hashes.
  - `asp0n2-llb.img` 1,040,384 B `0f705ace89d4cd78f2fe5186a6ac6f30334293b9f66db07167542a6c75469c0a`
    — IMG4 LLB tag `illb`, `iBoot-7459.140.15`.
  - `asp0n3-fw-iboot.img` 4,194,304 B `810110d5fe838680139d833842adf5d8cdd32328607819f374a3685eae658527`
    — IMG4 FW tag `ibot` (iBoot).
  - `asp0n4-utildm.img` 8,192 B `a8ef99555f80c93cb07c8a7f900b683af9924307d72448d066ab7cd63fb9dbf5`
    — UTILDM.
  - `asp0n5-dm.img` 131,072 B `2cc312132755c59c87248b3a4edfb58fdc092f45070c999e24353008e1d62dfb`
    — DM (opaque factory/device-map data).
  - `asp0n6-ctrlbits.img` 131,072 B `d11711922fc75cdf29b1da4a5cb7b672d9e9fbdd967c4274d98babea4a04865e`
    — CTRLBITS (control/calibration data, `iPCB`/factory markers).
  - `asp0n7-efface.img` 131,072 B `764fa206b09ea768e822b6e450b4996da948c1fc40a5b2055e7c5ea28431f618`
    — EFFACE (effaceable security storage).
  - `asp0n8-nvram.img` 131,072 B `4b0fe59a059b609924ffef8fb1a7e98fcd26de86550353c2bc221fc85daea5a5`
    — NVRAM variables (`nvram` magic, boot-args/backlight).
  - `asp0n9-syscfg.img` 1,048,576 B `3ff9fb50bec38d0b0d2c2b6f6197814008c82a0eed79b64764420082776811f1`
    — SYSCFG, device-unique serial `<ADB_SERIAL>`, RF/BT/Wi-Fi calibration.
  - `asp0n10-paniclog.img` 1,048,576 B `30e14955ebf1352266dc2ff8067e68104607e750abb9d3b36582b8af909fcb58`
    — PANICLOG, all zero bytes (empty).
- GPT metadata validation/correction: `asp0n1` uses 4096-byte GPT logical blocks
  (disk GUID `34ad7a60-f3da-4649-b36b-990e7872b1e9`, 3,906,250 blocks =
  16,000,000,000 B). The initial 34/33 × 512-B dump did not contain the entry
  arrays; re-dumped first and last 32 KiB. Both header CRCs and entry CRC32
  `0x4166722d` are valid, primary/backup tables match, and device/host SHA-256
  match:
  - `asp0n1-gpt-primary.img` 32,768 B `e548269eb7ad46eca3624c2e9f2cc99c840751dbfe0f46a407a1feb6eae9b77f`
    (blocks 0..7; MBR block 0, header LBA 1, entries LBA 2..5).
  - `asp0n1-gpt-backup.img` 32,768 B `f04e0ce3756b1a10fc34164d31cec0440496deb682d8910777ea4aced5e098c1`
    (blocks 3906242..3906249; entries LBA 3906245..3906248, header 3906249).
  - Table: p1 `Container` APFS 11,299,954,688 B (start 6), p2 `system`
    2,147,483,648 B, p3 `vendor` 268,435,456 B, p4 `metadata` 16,777,216 B,
    p5 `userdata` 2,267,303,936 B.
- **Explicitly not backed up:** `asp0n1p1` APFS `Container` (~10.5 GiB) and
  `p2..p5` (`system`/`vendor`/`metadata`/`userdata`) — no full user-area dump.
  A complete iOS restore still needs the APFS/system content via Apple
  IPSW/DFU or a separate user-area backup, plus these unique auxiliary dumps.
- Restore caveat: auxiliary namespaces are read-only in the Linux ASP driver;
  restoring them needs a low-level ASP raw-write path (m1n1/host-side) that is
  not implemented/tested yet. GPT metadata offsets are recorded in
  `MANIFEST.txt`. Backup contains device-unique serial/calibration/security
  data; keep private and uncommitted.
- VM kernel build actually **failed** at 15:11 UTC (`EXIT=1`, log
  `/mnt/build/logs/kernel-touch-watchdog-20261218b.log`, tmux server gone):
  12 compile errors in `drivers/input/touchscreen/apple_z2.c`, notably
  `use of undeclared identifier 'restart_store'` from
  `static DEVICE_ATTR_WO(restart);` and `no member named 'watchdog_touched' in
  'struct apple_z2'` (lines 6827/6958). Touch watchdog/retry patch integration
  needs fixing before a new kernel/payload can be built; hardware H.264 still
  blocked as in §11.1.

## 13. 2026-12-18 16:15–16:45: repartition for Android + 2.5 GiB swap, zram 25%, watchdog kernel rebuilt

### 13.1 Full `asp0n1` repartition and Android install (authorized destructive)

- User explicitly authorized deleting APFS/iPadOS container, old Android and
  installing Android using all 16 GB `asp0n1` ("nie ważne rób jak chcesz byle
  działało"); later corrected swap request: 2.5 GiB **disk swap partition** +
  **zram 25%** (not 2.5 GiB zram).
- Pre-wipe backups (gitignored `artifacts/`, dirs mode 700 / files 600):
  - `artifacts/ipad-j97-ios-partitions-20261218/` — minimal iOS-critical
    auxiliary partitions + GPT metadata (see §12), SHA-256 verified.
  - `artifacts/pre-wipe-20261218/vendor-live.img` 268,435,456 B sha256
    `b33981fbc0ff1102d2ab344df9d8b16e7ba6368c7490ae9b07a21bc29c7fa973`
    (pre-wipe live `/vendor` raw partition).
  - `system-live-files/`: live `/system/bin/surfaceflinger`
    (sha256 `c0048cb7…`, mode 755 0:2000, SELinux `surfaceflinger_exec`) and
    recompiled `Launcher3QuickStep.odex` / `.vdex` (sha256 `dce76a04…` /
    `92acd0c0…`, mode 644 1000:50098), plus `stat.txt`/`sha256.txt`.
  - `asp0n1-gpt-old-primary.img` / `asp0n1-gpt-old-backup.img` copied from
    §12 backup (old APFS/Android 5-part GPT).
- New 4096-byte-LBA GPT keeps disk GUID
  `34ad7a60-f3da-4649-b36b-990e7872b1e9` and original protective MBR; APFS
  `Container` and old Android are gone. Intermediate 4-part GPT stayed in
  `out/install-20261218/gpt/` (primary sha256 `a79c35a6…`, backup
  `b2d2c5b1…`); final 5-part GPT with swap is in
  `out/install-20261218/gpt-swap/`:
  - primary 24,576 B sha256
    `322d6b30958c27eae2b6e5472355f23ef6284d1d7b70e06acdfb682d23ed6a03`
  - backup 8-block blob 32,768 B sha256
    `d4d9539255f16b1757fb405a979bdd0e07f5a03c00e49784a788a890539a988c`
  - entries CRC32 `0x924ce9c5`, primary+backup header CRCs valid, host
    `fdisk -b 4096` validated. Device write readback byte-identical, then
    `blockdev --rereadpt` created `asp0n1p1..p5` and `/dev/block/by-name/*`.
- Final layout (all 4K blocks):

| part | name | LBA range | blocks | bytes | filesystem / UUID |
|---|---|---|---|---|---|
| p1 | `system` | 6..524287 | 524,282 | 2,147,459,072 | ext4, filled by `system-installed.img` |
| p2 | `vendor` | 524288..589823 | 65,536 | 268,435,456 | ext4, filled by `vendor-installed.img` |
| p3 | `metadata` | 589824..593919 | 4,096 | 16,777,216 | ext4 label `metadata`, `-m 0` |
| p4 | `userdata` | 593920..3250884 | 2,656,965 | 10,882,928,640 (~10.14 GiB) | ext4 label `userdata`, `-m 0`, UUID `9a08e37a-9a8d-4d28-86e4-41cb19abe7ac` |
| p5 | `swap` | 3250885..3906244 | 655,360 | 2,684,354,560 (2.5 GiB) | swap label `swap`, UUID `004cbf91-d657-4bfa-89b4-1e5d67ba25de` |

- Partition type GUIDs: p1–p4 Linux filesystem
  `0fc63daf-8483-4772-8e79-3d69d8477de4`, p5 Linux swap
  `0657fd6d-a4ab-43c4-84e5-0933c84b4f4f`. Unique GUIDs: p1
  `ecc344b7-d6e8-4b10-816f-34e138960b18`, p2
  `bc71330a-f9f4-40f5-b2ce-5b6514760557`, p3
  `c982939f-6b8e-48c3-8a17-8a725ab353ff`, p4
  `574604a9-44e1-4489-9fb1-1e645ba2e014`, p5
  `1c579c8e-101e-409b-a597-b3443c592b9c`.
- Installed images in `out/install-20261218/` (original baseline
  `out/system.img` / `out/vendor.img` kept untouched; all are gitignored):
  - `system-installed.img` 2,147,459,072 B sha256
    `ba08e4f62105f66d2dbab70434315786e9dad536eb304e2c3163200af07188fd`:
    baseline system + the 3 live files baked in, SELinux xattr preserved,
    resized to fill p1; flashed to p1 (~200 s), key md5s verified ro on device
    (`surfaceflinger` `30cfff27…`, odex `88172c2a…`, vdex `9605906f…`).
  - `vendor-installed.img` 268,435,456 B sha256
    `4ca4a7865e588fd5511cf99a1087b2333e43ce484f8911834cb7c95137e62093`:
    live vendor tree rsynced (`-aHAX --numeric-ids`) into baseline vendor,
    resized to fill p2; live fixes and 16 `brcm` Wi-Fi files preserved.
    Final image also has updated modules + persistent decode props + zram/swap
    fstab (see §13.3). Flashed p2 repeatedly (~16 s each), e2fsck clean,
    verified on device ro (`build.prop` md5 `3f4126a9…`, `apple-vxd.ko`
    `853ae13b…`, `videobuf2-dma-sg.ko` `f88b71ed…`, `apple_z2.ko`
    `59cfd78e…`, `modules.dep` `a9775eb5…`).
- p3 formatted ext4 metadata; p4 formatted ext4 `-m 0` (first full 13.57 GB,
  then recreated smaller when p5 swap was added; userdata was empty/not yet
  booted). Device test `swapon /dev/block/asp0n1p5` succeeded:
  2,621,436 KiB swap visible, then swapped off; p4 mounted ro clean (empty
  `lost+found` only). Android has **not yet been booted** after install.

### 13.2 Zram 25% + 2.5 GiB disk swap configuration

- Final `device-apple-j97/configs/fstab/fstab.zram` (md5
  `2cfcde46bd2238221d941ae2b95bacea`):
  - `/dev/block/zram0 none swap defaults zramsize=25%,swapprio=100` (25% of
    2 GiB RAM ≈ 512 MiB, preferred in RAM);
  - `/dev/block/by-name/swap none swap defaults swapprio=10` (2.5 GiB p5 disk
    swap; `fs_mgr_swapon_all` also calls `mkswap` each boot).
- Synced local ↔ VM staging `/mnt/build/patches-j97` ↔ active
  `/mnt/build/lineage/device/apple/j97`; baked into `vendor-installed.img`
  `/etc/fstab.zram` and flashed to p2; verified on device.
- Reboot verification still pending: check `/proc/swaps` shows zram ≈512 MiB
  priority 100 and p5 swap ≈2.5 GiB priority 10, and `/data` ≈10.1 GiB.

### 13.3 Touch watchdog patch fix, rebuilt kernel/payload, module deployment

- Fixed local `patches/j97-z2-touch-watchdog.patch` (md5
  `aa132401548f34ac8a91449554c09256`): added `bool watchdog_touched;` to
  `struct apple_z2`, renamed sysfs handlers to `state_show`, `watchdog_show`,
  `watchdog_store`, `restart_store` (matching `DEVICE_ATTR_*` macros). Synced
  patch to VM staging and fixed source (md5
  `128673fb41e89d46771c97f4bc40e121`) to active
  `kernel/apple/orchard/drivers/input/touchscreen/apple_z2.c`.
- VM rebuild (`build_kernel_touch_watchdog.sh`, log
  `/mnt/build/logs/kernel-touch-watchdog-20261218c.log`) completed
  successfully at 15:37 UTC (`EXIT=0`, 3:12), kernel and all modules built.
- Collected new payload to `out/m1n1-boot-touch-watchdog-20261218.bin`
  (21,151,091 B, md5 `d02136115c0d5237948677acedf7ec32`, sha256
  `84f65e770f58fec8962bd9bac10a24eda9ea59db1fa2ea1cc79e2bbf541dacf8`);
  updated `scripts/boot_no_wifi_gpu.sh` default to it (old payloads kept) and
  synced script to VM `/mnt/build/scripts` (md5 `8fcd415d…`).
- Built artifacts archived in `out/fixes-v11/` (gitignored) + `SHA256SUMS`:
  `kernel-touch-watchdog-20261218` md5 `f33626a6…`, `apple_z2.ko` md5
  `59cfd78e…` (watchdog/restart/state + retry strings present after fix),
  `apple-vxd.ko` md5 `853ae13b…`, `videobuf2-dma-sg.ko` md5 `f88b71ed…`,
  `modules.dep` md5 `a9775eb5…` (now orders `videobuf2-dma-sg` before
  `apple-vxd`, resolving the Unknown symbol failure source).
- Updated all `/vendor/lib/modules` files in `vendor-installed.img` and p2 from
  new build (`modules.blocklist` preserved, `modules.load` 0 B), and appended
  persistent `ro.vendor.v4l2_codec2.decoder.supported.h264=1`,
  `ro.vendor.v4l2_codec2.decode_concurrent_instances=4`,
  `debug.stagefright.c2-poolmask=0xf50000` to `/vendor/build.prop` (mode 600
  root, SELinux label preserved). `media_codecs_c2.xml` and 16 Wi-Fi firmware
  files verified present in p2.
- Next boot test needs DFU/Pongo payload (`scripts/boot_no_wifi_gpu.sh`);
  still must confirm Wi-Fi works, `/proc/swaps` (zram 25% + p5 2.5 GiB),
  `/sys/bus/spi/devices/spi0.0/{watchdog,state}`, `c2.v4l2.avc.decoder`
  loaded and actual HW H.264 decode. Until then H.264 remains unverified.
- `notes-build-differences.md` §4 records that old live-vs-baseline diffs are
  baked into `out/install-20261218/*-installed.img` (source + notes diff).

### 2026-12-18 — boot diagnosis, successful ibss boot, live navigation change

- Original failure to reach Pongo was not a payload problem: the tablet was in
  iBoot Recovery Mode (`05ac:1281`) while `scripts/boot_no_wifi_gpu.sh` starts
  with `palera1n -lp`, which waits for DFU against empty stdin. `checkm8` still
  ran, but Pongo never came up. `orchard dfu send pongo.bin` was also a dead end
  (`send: 238096 bytes`, device stayed `dfu`, `pwned: null`, `orchard wait pongo`
  timed out) because it does not exploit the boot ROM.
- Switched to `orchard run --ibss`, which works without iPadOS and where Pongo
  fails. First ibss attempt produced a black screen because the wrong DTB
  (`apple,j71`) was passed; m1n1 UART log:
  `ERROR: Kernel found but no devicetree for apple,j97 available.` and
  `No valid payload found`.
- Correct `apple,j97` DTB was recovered from
  `out/m1n1-boot-touch-watchdog-20261218.bin` at offset `0x39e146`
  (36556 B, md5 `3a43445dcf22d56b34a1e52d43e1ad66`) into
  `/tmp/opencode/j97-boot-assets/dtb-j97.img`. Assets used for the successful
  boot: kernel md5 `f33626a6ee0830b873f8f9ed3e422430`, ramdisk md5
  `77e82e59ae96f9e9452907257c637016`.
- Successful command (tablet back in DFU via the button sequence):
  `sudo -n /home/user/.local/bin/orchard --location 1-4 run --ibss --kernel /tmp/opencode/j97-boot-assets/kernel.gz --dtb /tmp/opencode/j97-boot-assets/dtb-j97.img --initramfs /tmp/opencode/j97-boot-assets/ramdisk.cpio.gz --bootargs "$ARGS" --timeout 180`
  (the full `ARGS` string is preserved in this session's boot log
  `/tmp/opencode/j97-ibss-boot3.log`). `orchard run` itself ended with
  `error: the device did not show up in linux mode in time`, `BOOT_EXIT=11`: it
  only watches DFU/recovery/Pongo/m1n1/Linux USB modes, while the tablet had
  already switched to ADB. ADB came up as
  `<ADB_SERIAL> device usb:1-4 product:lineage_j97 model:iPad_mini_4 device:j97`;
  `sys.boot_completed=1` after ~19 s.
- Verified live: watchdog sysfs present with `state=0`, `watchdog` =
  `armed=0 touched=0 active=0 age_ms=0 last_touch_ms=2407 restarts=0 booted=1
  pending=0 stopping=0`; `/proc/swaps` shows `zram0` 485996 priority 100 and
  `/dev/block/asp0n1p5` 2621436 priority 10; `/data` ~10 G.
- The display is **not black**: the user sees the boot animation looping. The
  earlier "black screen" description was imprecise. `sys.boot_completed=1` was
  reached once, so userdata creation is not the cause of the current loop.
- Direct proxy boot from m1n1 (`m1n1 write 0x80a00000 …` / `m1n1 call`) failed
  with `the proxy refused the request with status -3`, then dropped to recovery.
  Do not retry that path; use `orchard run --ibss` with the correct j97 DTB.
- **Navigation mode attempts, 2026-12-18 (all reverted / non-persistent):**
  `Settings.Secure/navigation_mode` was `2` (gestures). `adb shell settings put
  secure navigation_mode 0` showed `0` for ~1 s, then returned to `2` within
  6 s. The enabled RRO is `com.android.internal.systemui.navbar.gestural`;
  `com.android.internal.systemui.navbar.threebutton` is disabled. Switching
  overlays with `cmd overlay disable --user 0 …gestural` + `cmd overlay enable
  --user 0 …threebutton` and setting `navigation_mode=0` stayed at `0` for
  ~16 s, but the next framework restart restored `2` and the gestural overlay.
  Directly patching `/data/system/users/0/settings_secure.xml`
  (`navigation_mode` value byte `2` → `0`, same length, mode 600 system:system
  preserved, written via `cat >` into the existing file) also did not survive.
  `pm disable-user --user 0 com.android.internal.systemui.navbar.gestural`
  reported success but the package was enabled again after the next framework
  restart. Current live state: `navigation_mode=2`, gestural RRO enabled,
  threebutton RRO disabled, and the crash loop continues. Do not claim this
  change persists.

### 2026-12-18 — bootanimation/SurfaceFlinger crash loop (gesture navigation)

- Live state after the successful ADB boot: `sys.boot_completed=1`, but
  `dumpsys window windows` reports `mSystemBooted=false mDisplayEnabled=false`,
  no `com.android.systemui` process, and `init.svc.bootanim=running`. The
  boot animation keeps replaying `part1`; it is not userdata creation.
- SurfaceFlinger dies in a loop with:
  `F DEBUG: Abort message: 'Failed to create a valid texture. [0x…]:[440,8] isProtected:0 isWriteable:1 format:1'`
  Stack: `GaneshBackendTexture` → `GaneshGpuContext::makeBackendTexture` →
  `SkiaRenderEngine::mapExternalTextureBuffer` → `RenderEngineThreaded`. After
  SF dies, `BootAnimation` exits, zygote/system_server restart, and the cycle
  repeats about every 30 s (many distinct surfaceflinger/system_server PIDs).
- User observation: the `~440x8 format:1` texture appears only when gesture
  navigation is enabled. This is consistent with the gesture nav handle/pill.
- Attempted without reboot (all failed to stick): `settings put secure
  navigation_mode 0`; `cmd overlay` switch to
  `com.android.internal.systemui.navbar.threebutton`; direct
  `settings_secure.xml` value patch; `pm disable-user` of the gestural RRO
  package. SystemUI rewrites `navigation_mode=2` on each startup and the
  gestural overlay is enabled again. `ctl.stop bootanim` did not stop the loop
  because a framework restart starts it again.
- No `/system`, `/vendor`, composer or SurfaceFlinger files were changed.
  No reboot or DFU was performed during these attempts.
- Next step requires a persistent fix, not another runtime toggle: make the
  three-button mode the compiled/default navigation mode (resource/overlay or
  build-time config), or fix Skia/Ganesh import of that buffer. Modifying
  `/system` or rebuilding/flashing needs explicit user approval.
- Outstanding: Wi-Fi still not usable (`wlan0 DOWN`, `cmd wifi status` → broken
  pipe, `Could not find android.hardware.wifi.IWifi/default in the VINTF
  manifest`, several `txcap_blob` lookup failures before `TxCap blob found`).
  Codec service was not available at the time of the check, so
  `c2.v4l2.avc.decoder` and HW H.264 decode remain unverified. Diagnose live over
  adb only; do not reboot without asking.

### 2026-12-18 — boot_system.sh, SystemUI disable, touch firmware

- Added `scripts/boot_system.sh` (executable): a replacement for the
  palera1n/Pongo boot path. It detects DFU at `USB_LOCATION` (default `1-4`),
  offers `orchard dfu enter --wait 180` when the device is in recovery, extracts
  and verifies boot assets from `out/m1n1-boot-touch-watchdog-20261218.bin`
  (kernel `0x63a2d2` +12898664 md5 `f33626a6…`; ramdisk `0x128743a` +1722681
  md5 `77e82e59…`; DTB `0x39e146` +36556 md5 `3a43445d…`, root compatible
  checked to be `apple,j97`), then runs
  `orchard --location … run --ibss` with the full 2026-12-18 bootargs.
  `orchard run` exit 11 is tolerated when ADB and `sys.boot_completed=1` show up.
  Assets go to `~/.cache/j97-boot-assets` (overridable with `ASSET_DIR`).
  `bash -n` and a standalone extraction test passed. The script has **not** yet
  been used for a live boot.
- **Tablet-only change:** `com.android.systemui` was disabled for user 0 with
  `pm disable-user --user 0 com.android.systemui`, then `pm disable --user 0`
  (state `disabled`, `enabled=2` in `pm dump`; previously enabled). A running
  process remained alive after `am force-stop` and PID 807 was killed, but after
  that the bootanimation stopped and SurfaceFlinger stayed on the same PID for
  >50 s; user reports the tablet booted. This is a `/data` package setting: it
  survives a tethered boot, is lost on factory reset / `userdata.img` flash,
  and is not in the repo/VM tree. It needs to be re-applied manually after such
  a wipe. No backup file was needed (previous state: enabled).
- **Tablet-only change:** pushed the missing touch firmware
  `/vendor/firmware/apple/j96-fwstart.z2fw` from
  `device-apple-j97/prebuilts/firmware/apple/j96-fwstart.z2fw` (58900 B, md5
  `d9e176f893be55754280f1c9f382c365`), mode `0644 root:root`, SELinux context
  `u:object_r:vendor_firmware_file:s0`, via `adb remount` + `adb push`. Before
  this the kernel logged `Direct firmware load for apple/j96-fwstart.z2fw
  failed with error -2` and `touch did not start after resume: -2`, with
  watchdog `booted=0`. After writing `1` to
  `/sys/bus/spi/devices/spi0.0/restart`, dmesg showed `touch controller
  restarted after attempt 1`, watchdog `booted=1, restarts=1`, and the user
  confirmed touch works. This file survives reboot but is lost when
  `vendor.img` is flashed; the prebuilt exists in the repo but is not in
  `out/install-20261218/vendor-installed.img`, so it must be added to future
  vendor images. `notes-build-differences.md` §5 records it.

## 14. 2026-12-17/18: composer v8 record + new graphics/animation optimisation backlog

### 14.1 Composer v8 (L1 tiles + NEON scaled blit) — live deployment record (2026-12-17 01:04)

- Source: `LayerCompositor.cpp` (`patches/drmfb-composer-device-neon-yuv.patch`): `s_shadow_fb`
  (12.6 MB DRAM) removed; disjoint 128x32 tiles (16 KB, fits A8 64 KB L1D) built from the dirty
  rects, dynamic tile queue over both cores (`ParallelWorker::RunTiles`), per-tile top-to-bottom
  alpha classifier (`ScanRgb32AlphaRect`, NEON `vld4q_u8` + `vminvq/vmaxvq`) that drops layers below
  the first fully-opaque one and writes a single opaque layer straight to the WC scanout buffer;
  `ScaledLayerCache` is resolved once per layer on the main thread (`ResolveScaledCacheForLayer`)
  so workers are lock-free; `BlitRgb32ScaledRect` gathers 8 px and uses NEON opaque/blend paths.
- Binary: `out/fixes-v8/` md5 `54774de05ef2e8861d621eb06c474f2c` (221360 B). Pushed to
  `/vendor/bin/hw/android.hardware.graphics.composer3-service.drmfb` (`chmod 755`,
  `u:object_r:hal_graphics_composer_default_exec:s0`), backup of the previous v7 binary in
  `.snapshots/2026-12-17-pre-v8/` (gitignored). Survives reboot, lost on `vendor.img` flash.
  Later superseded by composer v9 (see §8 / `notes-build-differences.md`).
- Benchmarks (`SurfaceFlinger --timestats`, `dumpsys gfxinfo`, 60 Hz, device composition,
  RenderEngine 0 ms):

  | Test | frames | avgFrameDuration | jank | notes |
  |---|---|---|---|---|
  | Shade/QS swipes, **cold** (right after composer restart) | 151 | 20.6 ms | 90/144, sfLongCpu 27 | 52 missed |
  | Shade/QS swipes, **warm** | 210 | **15.9 ms** | 58/222, sfLongCpu 7 | 15 missed; SystemUI p50 32 / p90 48 / p99 150 ms, GPU p50 10 / p90 16 ms |
  | Settings open/close x3 | 205 | 18.8 ms | 192/272, sfLongCpu 79 | Launcher p50 48 / p90 150 ms (v7 had sfLongCpu 32 in a shorter run; re-measure) |
  | Launcher vertical swipes | 18 | 27.6 ms | 26/26 | Launcher p50 57 ms; touch controller crashed during this run (touch watchdog work) |

- Takeaways: warm vs cold = **-23 % frame time**; SystemUI is **app-CPU bound** (frame p50 32 ms
  while GPU p50 is 10 ms, `Slow UI thread` 36, `Slow issue draw commands` 33); SF buffer stuffing
  134/222 frames => composer `present` still blocks the SF main thread.

### 14.2 New optimisation ideas (not started; ranked by expected gain / risk)

Ground rules: live-only first; no reboot/flash without explicit user approval.

1. **Async composer present** (composer-only, live): return the present fence at once, compose on
   the persistent worker (core 2) while the SF main thread continues; retire fence signalled by a
   `sw_sync`/eventfd-backed sync_file after the scanout write. Targets `sfLongCpuJankyFrames` and
   `appBufferStuffing`. Check `CONFIG_SW_SYNC` first.
2. **Cold-start penalty = shader/pipeline + dex warm-up (-23 %)**: persist Mesa
   (`MESA_SHADER_CACHE_DIR` on `/data`), ANGLE blob cache and Skia pipeline cache; post-boot
   warm-up service (QS pull, drawer, one app open/close); AOT `-m speed -f` for
   SystemUI/Settings/system_server (`dalvik.vm.systemuicompilerfilter=speed`,
   `dalvik.vm.systemservercompilerfilter=speed`, `--compile-layouts`); USAP pool
   (`persist.device_config.runtime_native.usap_pool_enabled=true`).
3. **Cut main-thread work in SystemUI/Launcher (app-CPU bound)**: animator/transition/window
   animation scale 0.5 (half the frames to render), disable blur/shadows
   (`ro.surface_flinger.supports_background_blur=0`, `persist.sys.sf.disable_blurs`), predictive
   back animation off, launcher wallpaper depth/zoom effect off. Measure with the §4.1 test.
4. **Reduce thread contention on 2 cores**: cpuset `background`/`system-background` -> CPU1 only,
   `top-app` both; higher priority (`SCHED_FIFO`/nice) for the composer worker and SF `present`;
   disable cached-app compaction (`activity_manager.use_compaction=false`); raise
   `vm.watermark_scale_factor`, `vm.page-cluster=0` to avoid direct-reclaim stalls in animations.
5. **Hunt remaining trapped instructions** (was 11 % CPU): `objdump` the hot libs (`libhwui`,
   `libart`, `libc`, Skia, ANGLE, Mesa) for ARMv8.1+ opcodes (`ldadd*`, `casal`, `swp*`, `sdot`,
   fp16) and `crc32*`; verify the `el0_undef` rate with single-process `simpleperf stat -p <pid>
   -e task-clock` (never `-a`).
6. **Try native Skia-Vulkan HWUI** (`debug.hwui.renderer=skiavk`, zygote restart, reversible
   live): removes ANGLE GLES->Vulkan translation on RenderThread; risk = G5P refusals /
   `VK_ERROR_DEVICE_LOST`, so test SystemUI + Launcher only and revert on any device loss.
7. **Kernel `simpledrm` display path** (kernel rebuild + user-approved boot): honour
   `FB_DAMAGE_CLIPS` (copy only dirty rects) and, bigger, back the dumb BO directly with the
   firmware framebuffer (zero-copy scanout, removes ~3.5 ms CPU + 12.6 MB/frame; tearing risk is
   limited because only dirty tiles are written). Long-term: real display driver (vblank IRQ,
   planes/overlays for video and cursor).
8. **Vsync/frame pacing**: simpledrm has no vblank, so vsync is timer-based; measure jitter and
   re-test `max_frame_buffer_acquired_buffers`, SF/app phase offsets and
   `debug.sf.enable_adpf_cpu_hint=true` once idea 1 is in.
9. **Render-scale experiment**: `wm size 1344x1792` (87.5 %) or `1152x1536` (75 %) cuts GPU/app
   fill by 23-44 %; costs a composer upscale per frame (cached when static) and some sharpness.
10. **Touch-to-photon**: touch/CPU boost already live (`touchboost`); extend to a GPU/composer
    boost window and check `High input latency` (278 in the warm QS run).

## 15. 2026-12-19: J97 Booter app (Kotlin/Compose Material You)

- Replaced the old Java app with a new Android app in `app/` (`com.j97.booter`,
  Kotlin + Jetpack Compose, Material You dynamic colors on Android 12+ with a
  teal/indigo fallback, custom shapes/typography, animated DFU assistant dialog,
  progress screen, log console bottom sheet and settings screen).
- Package/build: `minSdk=29`, `targetSdk=34`, `compileSdk=34`, ABI `arm64-v8a`
  only, AGP 8.5.2 / Kotlin 1.9.24 / Compose BOM 2024.06.00 / CMake 3.22.1,
  root via `com.github.topjohnwu.libsu:core:5.2.2`. No Python, no `orchard`
  binary, no `palera1n -lp`/PongoOS, no partition writes/flashing and no
  modification of the iPad.
- Native layer (`native/CMakeLists.txt`): three PIE executables built with the
  NDK and staged into `app/src/main/jniLibs/arm64-v8a` as
  `libj97boot.so`, `libusbguard.so`, `libadb.so` (`extractNativeLibs=true`,
  launched from `nativeLibraryDir` so W^X is respected):
  - `libusbguard.so` — stops USB HAL/gadget services, forces host mode and
    watches `NETLINK_KOBJECT_UEVENT` (no `sleep 0.02` loop), always restores USB
    state on `STOP`/EOF/signals and reports `guard_ready` / `guard_restored`.
  - `libj97boot.so` — `devices --json`, `dfu-enter`, `run-ibss`; emits JSON
    events (`stage`, `done`, `error`) consumed by `J97BootRunner`.
  - `libadb.so` — serverless host ADB over raw usbfs; Kotlin `AdbProbe` always
    sets `ADB_SERVER_SOCKET=tcp:127.0.0.1:5038` and never touches port 5037.
- Kotlin state machine (`BootOrchestrator`) implements the appplan.md §5 flow:
  preflight (root, battery ≥ 25%, verified payload, verified boot-cache) →
  ARM_USB_GUARD → WAIT_DFU/ENTER_DFU (guided DFU dialog) → RUN_IBSS →
  WAIT_ADB (`device:j97`) → WAIT_BOOT_COMPLETED (`sys.boot_completed=1`),
  with USB restore in a `NonCancellable finally` block and a foreground
  service (`BootForegroundService`, dataSync + PARTIAL_WAKE_LOCK).
- Payload safety: SAF import of `payload.bin` + `meta.json`, MD5 verification
  of payload and of kernel/ramdisk/DTB slices, DTB header checks (magic,
  totalsize, offsets within totalsize) and `compatible == "apple,j97"` check
  before a payload can be activated (`.active` marker). Boot-cache SAF import
  requires `boot-cache/ibss` (or root) with `ibss.img4|ibss.raw|ibss.bin` and
  `kernelcache|restore|m1n1.macho|m1n1-restore|linux`.
- **Known limitation (same as `native/j97boot/README.md`):** the full
  Gaster/checkm8 exploit and iBSS/iBEC patching chain is **not** ported into
  the app. `run-ibss` expects already prepared `ibss`/`restore` assets in
  `boot-cache/ibss` (imported by the user); without prepared assets the app
  cannot generate a patched iBSS itself and the boot attempt fails early.
  This should be addressed by a future native port if fully standalone boot
  from an unpatched DFU device is required.
- Tests: JUnit suites `DtbValidatorTest` (6), `HashUtilsTest` (3),
  `PayloadExtractorTest` (6), `BootEventTest` (7) — 22 tests, all passing.
- Local verification 2026-12-19 (host Linux): system JDK 21 was headless
  (no `jlink`/`javac`) so Temurin JDK 17 was unpacked to `~/tools/jdk17`;
  NDK `26.1.10909125` was reinstalled via `sdkmanager` (previous directory was
  broken/empty). Build command:
  `JAVA_HOME=~/tools/jdk17 ANDROID_HOME=~/Android/Sdk ~/tools/gradle-8.7/bin/gradle --no-daemon -Pkotlin.compiler.execution.strategy=in-process :app:testDebugUnitTest :app:assembleDebug`
  → `BUILD SUCCESSFUL`; `app/build/outputs/apk/debug/app-debug.apk` (~21 MB)
  contains `lib/arm64-v8a/{libj97boot,libusbguard,libadb}.so` (ELF aarch64 PIE,
  NDK r26b, only bionic libc/libm/libdl, no glibc) and no `orchard` binary.
- GitHub Actions workflow `.github/workflows/android.yml` builds/tests on
  JDK 17 with SDK 34, build-tools 34.0.0, NDK 26.1.10909125, CMake 3.22.1,
  verifies the 3 libs / absence of `orchard`, and uploads debug+release APKs.
- **Boot-cache prepared and imported on phone (2026-12-19, live, phone only):**
  - Patched iBoot images from `sudo -n ~/.local/bin/orchard fw build j97
    --chain iboot --out /tmp/opencode/j97-fw` (open `hbootpatcher` applied by
    Orchard to iBSS+iBEC; outputs `ibss.img4`, `ibss.raw`, `ibec.img4`,
    `devicetree.img4`, `trustcache.img4`, `im4m.der`).
  - `restore` (rkrn IMG4) built without building Orchard: m1n1
    `m1n1-idevice.macho` (SHA-256 `15f782…`) +
    `chosen.bootargs=<558-byte DEFAULT_BOOTARGS from meta.json>\n` +
    `dtb-j97.img` + `kernel.gz` + `m1n1_initramfs` + u32le(ramdisk size) +
    `ramdisk.cpio.gz` + 4 zero bytes = 15,772,610 B, LZSS literal `complzss`
    (17,744,571 B), + `monitor-stub.macho` (SHA-256 `0f1646…`, 32,768 B),
    wrapped as `rkrn` IMG4 with `im4m.der` = `restore` 17,783,173 B
    MD5 `e7a49e8d7c57322deb358a3fd7f28133`
    SHA-256 `0f884178cf6d20f4d27dcd3916e4e681597b3c5c2f24bc5780c80fc46f0f6a0b`.
    Sources: `/root/.cache/orchard/files/{15f782…,0f1646…}`,
    `~/.cache/j97-boot-assets/{kernel.gz,ramdisk.cpio.gz,dtb-j97.img}` (MD5s
    match `Constants.kt`), `out/j97-payload-ready/meta.json`; script at
    `/tmp/opencode/build_j97_boot_cache.py`. The restore is payload/bootargs
    specific because `libj97boot.so run-ibss` sends it verbatim (labels
    `restore`, `devicetree.img4`, `trustcache.img4`, `ibss.img4`, `ibec.img4`).
  - Staged at `out/j97-boot-cache-ready/boot-cache/ibss/` (gitignored) and
    pushed to phone `/sdcard/Download/J97Booter/boot-cache/ibss/` via
    `adb push` (all 6 MD5s verified on phone). Imported via app SAF picker;
    phone app now shows `payload OK`, `boot-cache OK — ibss + restore obecne`,
    `root OK` (su granted to app in its manager; adb shell `su` still denied),
    battery 29%.
  - Current USB state (2026-12-19 02:20): phone USB host sees the iPad as
    `05ac:1281` (product_id 4737, `Apple Mobile Device (Recovery Mode)`,
    serial `CPID:7000 … ECID:00197C3928B98C26`) — i.e. phone host mode works
    and the iPad is in **Recovery**, not DFU (`05ac:1227` / product_id 4647).
    Need the Home+Power 10 s, release Power, keep Home ~10 s DFU sequence.
    Reminder: `libj97boot.so run-ibss` still contains no gaster/checkm8, so
    even in DFU the upload needs the boot ROM pwned separately (code 6).
  - **Fixed native helper launch (2026-12-19, app v1.0 debug live):** log
    `/sdcard/Download/J97Booter/j97-boot-20261219-022359.log.txt` showed
    `[usbguard!] env: exec --parent-pid: No such file or directory` — toybox
    `env` parsed the APK install path (`/data/app/~~...==/...`) as
    `NAME=VALUE` and tried to exec `--parent-pid`. Fixes:
    - `RootProcess.start`: dropped `env`; uses `export KEY='value'; exec 'exe' ...`
      (also fixes env passing/paths with `=`), and `Handle.signal` now sends
      `kill -SIG pid` as one shell line.
    - `RootShell.exec` changed to a single command line (libsu `Shell.cmd`
      treats each string as a separate shell command, so old multi-arg calls
      broke `devices --json`, `kill` and `adbCommand`).
    - `AdbProbe`: builds single quoted shell command with env prefixes + `exec`
      instead of `env` argv.
    - Rebuilt with JDK17/Gradle 8.7; `testDebugUnitTest` + `assembleDebug`
      passed; `adb install -r` success (data/boot-cache preserved).
  - Live verification after install: dashboard detected `Recovery (1-1)`;
    boot log 02:27:38 shows `guard_ready` (typec/port0, hal stopped
    `vendor.usb-gadget-hal,vendor.usb_default`, authorized_default=true),
    `dfu-enter` waiting for DFU, and uevent `USB autoryzowane: 1-1
    (05ac:1281)`. `write host to /sys/class/typec/port0/data_role` fails
    `Operation not permitted` (kernel/typec read-only) but hardware OTG host
    role is already active (`dumpsys usb` showed `data_role=host`,
    `power_role=source`, `connected=true` before USB HAL is stopped; after HAL
    stop `dumpsys usb` times out by design).
  - **DFU entry from the phone still fails (2026-12-19, no adb now):** the
    user confirms the Home+Power button sequence itself was performed
    correctly, and the same sequence had previously put the iPad into DFU on
    the PC (`orchard --location 1-4 ...`, 2026-12-18). So the earlier
    "dialog/timing only" explanation is **not established** and must not be
    assumed. The 02:27:38 log only shows repeated re-enumeration as
    `05ac:1281` (iBoot Recovery) about 2–3 s after each reset, never
    `05ac:1227`. Working conclusion: the phone's USB host path differs from a
    PC host. Two candidates to distinguish with the new diagnostics:
    (a) Exynos/Type-C host role or VBUS is not held across the iPad reset
    (writing `host` to `data_role` returns EPERM; the reference t3ra1n setup
    was only tested on Qualcomm DWC3 — see `redditpost.md`), so the boot ROM
    sees no host and falls through to iBoot, which then enumerates as
    Recovery; (b) the phone's DWC3 host fails to enumerate the boot ROM DFU
    device and the iPad falls back to Recovery.
  - **Changes prepared (built, NOT yet installed — no adb):**
    - `native/j97boot/j97boot.c cmd_dfu_enter` now implements Orchard's
      measured guided flow (`crates/flow/src/recovery.rs`): `dfu_ready` 3 s →
      `dfu_hold` 2 s, then **the phone itself sends recovery `reboot`**
      (`recovery_command(fd,"reboot",5000)`) while both buttons are held →
      `dfu_restarted` 2 s → `dfu_let_go` 12 s (poll DFU; DFU ~6 s after Power
      release) → `dfu_waiting` 40 s (poll DFU) → retry (`dfu_retry`) if the
      iPad came back in Recovery, bounded by `--wait`. No 10 s Power hold and
      no reliance on user timing; host reboot happens while the recovery
      session is already established.
    - `UiState.dfuPhase` added; `BootOrchestrator.handleNativeEvent` maps
      `dfu_*`/`enter_dfu` stage names into it (reset on start/reset/DFU
      detection). `DfuAssistantDialog` rewritten to a finite 3-step display
      driven by `dfuPhase` with per-phase countdowns (3/2/2/12/40 s) and
      vibration cues; infinite 10 s+10 s loop removed.
    - `BootOrchestrator.logUsbDiagnostics` logs Type-C `data_role`/
      `power_role` and filtered `dmesg` USB lines (`usb|typec|dwc3|xhci|05ac|
      1227|1281`, last 40) at `dfu-enter-start` and `dfu-enter-end`.
    - Rebuilt with JDK17/Gradle 8.7: `testDebugUnitTest` (22 tests) +
      `assembleDebug` → `BUILD SUCCESSFUL`. Changes uncommitted until notes
      update; not live-verified.
  - **Live test 2026-12-20 19:27: host-driven DFU entry works.** Log
    `boot-20261220-192658.log` on the phone: `dfu_ready` 3 s → `dfu_hold` 2 s
    → phone sent recovery `reboot` → `dfu_restarted` 2 s → `dfu_let_go` → at
    19:27:13.742 `USB autoryzowane: 1-1 (05ac:1227)` and `enter_dfu` succeeded,
    first attempt, ~14 s total. Start/end diagnostics show `data_role=[host]
    device`, `power_role=[source] sink` and the iPad re-enumerating as
    `05ac:1227` on `usb 1-1`, so Exynos Type-C role/VBUS is not a blocker.
    `run-ibss` then uploaded `ibss.img4` successfully and re-found DFU
    (~0.5 s), but **failed uploading `ibec.img4` with code 7** at
    19:27:15.682 (see next steps). Later attempts 19:28/19:31 fell back to
    Recovery (`05ac:1281`) on repeated retries; the 19:27 run proves the
    phone host path and flow can reach DFU.
  - **DFU dialog controls added (2026-12-20, built + installed):**
    `DfuAssistantDialog` now takes `onRestart`/`onCancel` and shows
    `Zacznij od nowa` (TextButton) and `Anuluj` (error Button).
    `BootOrchestrator.restartBoot()` cancels the running boot job, waits for
    its non-cancellable `finally` USB restore, then resets and calls
    `startBoot()` with fresh timers; it suppresses the `CANCELLED`/error flash
    (final state `IDLE`, clears `dfuPhase`). `Anuluj` uses existing
    `cancelBoot()` (restores USB then `CANCELLED`). APK rebuilt (unit tests
    22 pass), `adb install -r` success, dashboard launched cleanly (battery
    48%, root/payload/boot-cache OK).
  - **Next step for run-ibss:** diagnose `code=7 — DFU upload of ibec failed`
    after iBSS appears to upload and re-enumerate as DFU. Instrument
    `dfu_send_image`/`dfu_download` failure point (usb_open, GETSTATE,
    DNLOAD, status) and check the generated `ibec.img4`/retry timing; DFU
    entry itself is now confirmed working.
  - **Repeatable recovery -> DFU entry: native fixes (2026-12-20, built + installed):**
    - Root cause of "first time worked, later did not": `recovery_command()`
      always used vendor request 0, but iBoot only acts on leaving commands
      (`go`/`bootx`/`reboot`/`memboot`) as request 1 (Orchard
      `crates/usb/src/recovery.rs`). Our `reboot` never restarted the iPad;
      the 19:27 success came from the user's 10 s hardware reset. Later
      Recovery returns were misread as timeout/DFU failure. Also
      `recovery_send` used bmRequestType `0x40` instead of `0x41`, recovery
      opens never claimed interface 0, `PrepareRecovery` (`setenv auto-boot
      true` + `saveenv`) was missing, and a Recovery return waited 52 s
      before retrying.
    - `native/j97boot/j97boot.c`: leaving recovery commands use request 1
      and tolerate device disappearance (`ENODEV/EPIPE/ETIMEDOUT/EIO/ESHUTDOWN`)
      with stderr diagnostics; `recovery_send` uses `0x41`;
      `usb_open(d, iface)` claims interface 0 when passed 0 (matches
      Orchard `Port::open`; claim failure logged non-fatal);
      `recovery_open`/`recovery_prepare` (tolerates rejected `saveenv`)/
      `recovery_restart` added; `dfu_poll_state` detects Recovery during
      `dfu_let_go`/`dfu_waiting` and retries immediately via `dfu_retry`;
      `run-ibss` waits for a new DFU attachment (different `busnum`/`devnum`)
      before `sending_ibec` (code 7 if iBSS never re-enumerates); all DFU
      GETSTATE/GETSTATUS/DNLOAD/close failures log state number/name and
      errno.
    - `native/usbguard/usbguard.c`: parse Type-C bracketed active role
      (`[host] device` -> save `host`); skip writing `host` if already
      active (removes 5 s `Connection timed out`/EPERM `controller_mode_failed`
      at arm); skip redundant `authorized=1` writes; restore skips unchanged
      values and tolerates missing `ENOENT`/`ENODEV` paths (fixes
      `restore_mode_failed: Invalid argument` on `[host] device`).
    - Rebuilt: `:app:testDebugUnitTest` (22 pass) + `:app:assembleDebug`
      `BUILD SUCCESSFUL`; APK installed with `adb install -r` at 19:45 and
      launched (`MainActivity`).
    - Live partial check (19:45): new `usbguard` logged clean `guard_ready`
      with no `controller_mode_failed`; pressing `Zacznij od nowa` logged
      `guard_restored: ok=true` with no `restore_mode_failed` (previously
      `ok=false` + `Invalid argument`). At 19:45 OTG was unplugged
      (`/sys/bus/usb/devices` empty, `dumpsys usb` disconnected/`USB powered:
      false`), so repeated DFU entry with the new native code is not yet
      live-tested; next run should show `[j97boot] recovery reboot: rc=0`,
      `05ac:1227` ~6-9 s after `dfu_let_go`, immediate `dfu_retry` if
      Recovery returns, and clean `guard_restored: ok=true`.
  - **Manual (no-reboot) DFU flow (2026-12-20, code changed + built, NOT live-validated):**
    - User reported "nadal nie działa" for the host-reboot flow (`b3837b1`):
      after the first DFU success, later attempts returned to Recovery
      (`05ac:1281`) instead of DFU (`05ac:1227`) in logs
      (`boot-20261220-193633.log` / `fail1931.log`). User asked whether the
      recovery `reboot` request is necessary; Orchard's guided flow uses
      `RestartFromRecovery` but on this setup it made the iPad come back as
      Recovery.
    - Changed `native/j97boot/j97boot.c` `cmd_dfu_enter()` to a manual
      hardware-reset DFU sequence with no iBoot command (`reboot`/`setenv`/
      `saveenv` removed from DFU path). Flow: require `--location`; emit
      `dfu_ready` (3 s hands off), `dfu_hold` (hold Home+Power until the
      iPad drops off USB, 10 s + 3 s grace), detect reset by Recovery device
      disappearing, then `dfu_let_go` (release Power/keep Home, poll 12 s for
      DFU, detect Recovery return), then `dfu_waiting` (release Home, poll 30 s).
      On DFU -> `enter_dfu`/done. On Recovery return / no reset / timeout
      without DFU -> `dfu_retry`, wait 2 s, retry (max 3 attempts). Total
      deadline still `--wait` (default 180 s).
    - Updated `app/src/main/java/com/j97/booter/ui/DfuAssistantDialog.kt` to
      match: no "phone restarts iPad" text; step 1 explains 10 s hold until
      screen goes black / step change; retry-ready message when phase is
      `dfu_retry`; countdowns adjusted (`dfu_hold` 10 s, `dfu_waiting` 30 s).
    - Build: `JAVA_HOME=$HOME/tools/jdk17 ANDROID_HOME=$HOME/Android/Sdk
      ~/tools/gradle-8.7/bin/gradle --no-daemon
      -Pkotlin.compiler.execution.strategy=in-process :app:testDebugUnitTest
      :app:assembleDebug` -> BUILD SUCCESSFUL (22 unit tests pass, native
      arm64 `libj97boot.so` rebuilt).
    - Not installed/live-tested this session: phone `192.168.0.1:38101` was
      not reachable (`adb connect` connection refused). APK ready at
      `app/build/outputs/apk/debug/app-debug.apk`.
    - Phone state note (from 19:50): app data was cleared
      (`/data/user/0/com.j97.booter/files` only empty logs/adb-home/payloads/
      profileInstalled; no boot-cache). `/sdcard/Download/J97Booter/` still has
      `payload.bin`, `meta.json`, `boot-cache/ibss/*` for re-import via SAF.
    - Next validation (needs user + iPad): install APK, re-import payload/meta
      and boot-cache, run boot with OTG+Recovery iPad connected. Confirm logs
      show no `recovery reboot`, `iPad reset detected after ... ms of hold`,
      then `05ac:1227` DFU detected. If it returns to Recovery, compare button
      timing (Power released before reset vs after). After repeatable DFU,
      debug `run-ibss` `DFU upload of ibec failed (code 7)` and address the
      missing boot-ROM pwn/checkm8.

## 16. 2026-12-21: HW decode live status + freeze/recovery incident

### 16.1 HW video decode verified live (NewPipe) / VLC still software

- Before the freeze, `dumpsys media.metrics` on the live device showed NewPipe
  (`org.schabi.newpipe`, uid 10131) using **`c2.v4l2.avc.decoder`** for 1920x1080
  H.264 (profile 2, level 8192, 30 fps): 3054 frames over 100.5 s
  (`playback-duration-sec=94`), `pixel-format=35`
  (`HAL_PIXEL_FORMAT_YCbCr_420_888`), `output-surface=1`, latency avg ~212 ms.
  `apple_vxd`, `videobuf2_dma_sg`, `android-hardware-media-c2-v4l2-hal` are
  loaded and `IComponentStore/default` lists `c2.v4l2.avc.decoder` (store rank
  128). So HW H.264 decode **does work** for NewPipe/ExoPlayer on this build.
- VLC (`org.videolan.vlc`, uid 10128, pid 1314) requested
  `non-secure-codec/sw-video-codec` at 14:57:13 -> VLC used the software decoder
  (app codec preference, not a missing HW decoder). Telegram is not installed
  (`pm list packages` has no `org.thunderdog.challegram`).
- `/vendor/etc/media_codecs_c2.xml` still has
  `c2.v4l2.avc.decoder rank="512"` (C2 store reports rank 128; lower rank =
  preferred in MediaCodecList). ExoPlayer picks HW anyway; apps that follow the
  MediaCodecList rank (WebView/Jelly, some players) may still prefer
  `c2.android.avc.decoder`. Next: test lowering the XML rank and check VLC's
  hardware-acceleration setting.
- `mediacodeclist_generator --help` hung on the device for 120 s (host command
  killed by timeout); do **not** run it again on this device.

### 16.2 Freeze + Recovery/DFU state (2026-12-21 ~16:05 CET)

- While playing video, the iPad froze; host dmesg timeline:
  - ADB Android device `18d1:4ee7` (iPad mini 4) on USB 1-4 up since
    2060479.65 s, disconnected at 2061039.57 s.
  - Re-enumerated **7.6 s later** as `05ac:1281` Recovery Mode (2061047.15 s),
    i.e. the iPad reset/rebooted and fell back to iBoot Recovery (tethered
    boot).
  - Device was then put into DFU (`05ac:1227`, `PWND:[gaster]`) at
    2061093.69 s and is currently in pwned DFU at USB 1-4 (`orchard devices`:
    `dfu`, pwned `gaster`). No ADB available.
- No pstore/ramoops/logcat could be read while in Recovery/DFU; the previous
  boot's `/sys/fs/pstore/` (ramoops from `j97-dts-cma128-ramoops.patch`) must
  be checked after the next boot to classify panic vs. GPU/watchdog reset vs.
  manual reset. User chose to hold off booting for now.
- Possible contributor: the hung `mediacodeclist_generator` command above ran
  right before the disconnect (host timeout 120 s); not proven. Avoid that tool.
- Next: when user approves, run `scripts/boot_system.sh` (device already in
  pwned DFU, so it should skip `dfu enter`), then read `/sys/fs/pstore/*`,
  `dmesg` and `logcat` to diagnose the freeze; then enforce HW decode preference
  (rank + VLC/ExoPlayer settings) and verify with `dumpsys media.metrics`.

### 16.3 2026-12-21 15:08–15:12: post-boot check + live C2 rank fix (VLC HW decode)

- User booted the iPad ("wstał"); ADB serial `<ADB_SERIAL>` up, root
  (`u:r:su:s0`), `sys.boot_completed=1`. `/sys/fs/pstore/` is **empty**: `dmesg`
  shows `ramoops reserved-memory:ramoops: failed to locate DT /reserved-memory
  resource` then `ramoops: probe with driver ramoops failed with error -22`
  (1024 KiB reserved at `0x87f300000` is mapped but the driver cannot locate the
  DT node). So no post-mortem log of the freeze exists; fix the ramoops DTS
  probe separately before relying on pstore.
- Module/service state normal: `apple_vxd`, `videobuf2_dma_sg`,
  `v4l2_h264` loaded; `android-hardware-media-c2-v4l2-hal` running (pid 432);
  `IComponentStore/default` has `c2.v4l2.avc.decoder` rank 128 (XML 512).
  Software `c2.android.avc.decoder` (store `software`) also has rank 512, so
  rank tie was resolved alphabetically in favour of the software codec for
  apps that follow MediaCodecList ordering. VLC 3.7.2 "Automatic" hardware
  acceleration (`hardware_acceleration` absent from
  `/data/data/org.videolan.vlc/shared_prefs/org.videolan.vlc_preferences.xml`)
  consequently opened `non-secure-codec/sw-video-codec`; tested file
  `/mnt/sda1/DOWNLOADS/complete/Sherlock 1-3/sherlock.s01e03.bdrip.1080p.lizard.mkv`
  is H.264 High 1920x1080 yuv420p (`ffprobe`).
- **Live change** (verified same md5 in repo source):
  - `/vendor/etc/media_codecs_c2.xml`: `c2.v4l2.avc.decoder` `rank="512"` ->
    `rank="1"`. File size 752 -> 750 B; md5 before
    `2cf6a60e1669dee0d05c4d9a747c8e2f`, after `a0a9bd895cdf8c8e04c6f02c93c90673`.
  - Applied with `adb remount` (prints `avb_user_verity.c:90: ERROR: Error
    loading footer from partition 'boot'` but succeeds, `/vendor` ext4 rw) +
    `sed` to temp file + `chown root:root`/`chmod 644` + `mv` + `restorecon`
    (`u:object_r:vendor_configs_file:s0`).
  - Backups: on device `/data/local/tmp/media_codecs_c2.xml.bak-20261221`;
    local `.snapshots/2026-12-21-pre-hw-rank/media_codecs_c2.xml`.
  - Local source of truth `device-apple-j97/configs/media/media_codecs_c2.xml`
    also changed to `rank="1"` (same md5 `a0a9bd89...`).
  - Survival: `/vendor` live write survives reboot; lost when `vendor.img` is
    flashed (current `out/install-20261218/vendor-installed.img` still has
    rank 512) until rebuilt/re-synced. VM `<BUILDER>` is
    TERMINATED, so sync to `/mnt/build/patches-j97/` and active
    `/mnt/build/lineage/device/apple/j97/` is **pending** until the VM starts.
- **Verification (live)**: force-stopped VLC, cleared logcat, launched the same
  SMB MKV via `am start -a android.intent.action.VIEW -d 'smb://...' -t
  video/x-matroska -p org.videolan.vlc`; `dumpsys media.metrics` then shows VLC
  (uid 10137) opening **`c2.v4l2.avc.decoder`** 1920x1080 H.264 (profile 2,
  level 8192), and `dumpsys android.hardware.media.c2.IComponentStore/default`
  lists active component `c2.v4l2.avc.decoder`; no vxd errors in `dmesg`.
- HEVC note: kernel `apple-vxd.ko` contains HEVC support (`apple_vxd_hevc_*`),
  but HAL `libv4l2_codec2_v4l2.so` only has `StatelessH264Parser` (no
  stateless HEVC parser) and `ro.vendor.v4l2_codec2.decoder.supported.hevc` is
  unset, so HEVC stays software; enabling it requires a new v4l2_codec2 build.
- VLC prefs note: automatic hardware acceleration (`-1`) works after the rank
  fix; no VLC pref edit was needed. Values if fallback is required:
  `hardware_acceleration` in `org.videolan.vlc_preferences.xml`, `"-1"` auto,
  `"0"` disabled, `"1"` decoding, `"2"` full.

### 16.4 2026-12-21: tablet-only runtime permission grant

- Granted `android.permission.WRITE_SECURE_SETTINGS` to
  `com.draco.resolutionchanger` (Resolution Changer) live via
  `adb shell pm grant com.draco.resolutionchanger android.permission.WRITE_SECURE_SETTINGS`.
- Verified `dumpsys package com.draco.resolutionchanger`: install permission
  `WRITE_SECURE_SETTINGS: granted=true` (user 0).
- Survival: stored in `/data/system/users/0/runtime-permissions.xml` (live
  userdata); lost on data wipe/reinstall, not baked into ROM images.

### 16.5 2026-12-21 15:30–16:00: video playback failure root cause (NewPipe + Glimpse)

- **Symptom:** NewPipe live streams (`3jKb-uThfrg`, `dzntyCTgJMQ`; 854x480 and
  1280x720 H.264) and gallery (`org.lineageos.glimpse`, local
  `/data/media/0/Movies/…mp4`, 1280x720 H.264) both fail with ExoPlayer
  `DecoderInitializationException: Decoder init failed: c2.v4l2.avc.decoder`
  / `MediaCodec.native_start` `CodecException`. ExoPlayer releases after ~3.1 s
  while the HAL `start` binder call blocks 14–51 s (`V4L2Device: (OUTPUT_MPLANE)
  Requesting 16 buffers`, then `Queue 10: got 16 buffers` only much later).
  Not stream- or resolution-specific.
- **Kernel stack during stall:** `DecodeComponent` thread in
  `compaction_suit_allocation_order` <- `try_to_compact_pages` <- `compact_zone`
  <- `migrate_pages` <- `migrate_pages_batch` <- `__alloc_pages_slowpath`
  <- `__alloc_frozen_pages_noprof`. No `apple_vxd` errors in `dmesg`; `dmesg`
  was earlier overwritten by a PowerVR `pvr_vm_unmap_all` WARN storm (old
  SystemUI/`dev.vulcanlauncher` exit) and later by `logd: Compressed Log` noise.
- **Immediate cause:** `apple-vxd` V4L2 queues use `vb2_dma_sg_memops`;
  `vb2_dma_sg_alloc_compacted()` allocates each buffer with `alloc_pages()`
  trying high orders first (observed `GFP_KERNEL|__GFP_ZERO|__GFP_NOWARN` orders
  10,9,8,7 failing, then `GFP_USER|__GFP_ZERO|__GFP_NOWARN` orders 7..4
  succeeding). Under fragmentation each failed high-order attempt triggers
  direct reclaim/compaction. Trace (`mm_page_alloc`, order>=4) during the
  15:58 Glimpse start shows **10,959 allocations by `DecodeComponent` in ~18 s**
  (~2,000 successful chunks, ~212 MB) and `Requesting 16 buffers` took 22.3 s
  (15:58:34.42 -> 15:58:56.69) before buffers arrived. Trace data saved at
  `/tmp/opencode/trace1.txt`; stack sampler `/tmp/opencode/halstack2.sh`.
- **CMA hypothesis disproved for this path:** `cma_alloc_start/finish/release`
  tracepoints enabled during the stall fired **0** times; no `cma_alloc` in the
  path. `CmaFree` is near 0 because movable pages occupy the 128 MiB CMA area,
  not because VXD `dma_alloc_coherent`/GART consumed it. (`debugfs` was mounted
  at `/sys/kernel/debug` live for `dma_buf/bufinfo`; not persistent.)
- **Underlying cause — massive dma-buf leak:** `dma_buf/bufinfo` showed **1,123
  objects, ~5,980 MB logical** (5,288 MB `VRI[...]` buffers, 425 MB
  `screenshot`, 136 MB unnamed, 108 MB `LegacyFramebufferSurface`, 15 MB
  `Wallpaper`; many 12 MB full-screen buffers from dead activities/layers such
  as `BootAnimation`, old `MainActivity`, `resolutionchanger`, `Caption of
  Task=210`). Held by:
  - `android.hardware.graphics.allocator-service.minigbm_upstream` (pid 457):
    **1,028 -> 1,145 dma-buf fds** during the session (fd names
    `/dmabuf:VRI[MainActivity]…` etc.);
  - `android.hardware.graphics.composer3-service.drmfb` (pid 528): **154 -> 176
    dma-buf fds**.
  Both grow with every app/framework restart; apps force-stopping does not free
  them because the services hold the fds. Result: severe memory pressure
  (`MemFree` 67–95 MB, `MemAvailable` 160–287 MB, `Shmem` 757–824 MB, ~1 GB swap
  used, load 4–6, `system_server_lowmem` reports; after some reclaim at 15:59
  `MemFree` rose to ~925 MB / `Shmem` 243 MB but leaked fds remained).
  Snapshot: `/tmp/opencode/bufinfo.txt`.
- **Framework restarts:** around 15:37:48 and 15:44 (`SYSTEM_RESTART@…`,
  `system_server_lowmem@…` reports); current pids at 15:59: media C2 441,
  allocator 457, composer 528, SurfaceFlinger 7071, system_server 7158. User's
  later attempts: 15:50 NewPipe `start` 21.8 s / `release` 22 s; 15:53 Glimpse
  two concurrent `c2.v4l2.avc.decoder` instances blocked 14–20 s and 3.6 s;
  15:58 Glimpse again blocked 22.3 s on the first `REQBUFS`.
- **Logging live change (tablet-only):** `persist.log.tag` was `Settings`,
  which suppressed almost all logcat output (only explicitly tagged logs such
  as `APM_AudioPolicyManager` appeared). Set live with
  `adb shell setprop persist.log.tag V`; verified `getprop persist.log.tag` =
  `V`. `log.tag.APM_AudioPolicyManager=D` remains. Persistent property survives
  reboot (`/data/property/persistent_properties`), lost on data wipe, not in
  `vendor.img`/`system.img`; restore with `setprop persist.log.tag Settings`.
  Side effect: verbose logging increases logd compression activity/noise in
  `dmesg`. Recorded in `notes-build-differences.md` §5.
- **Next steps (no build/flash/reboot done):**
  1. Fix the dma-buf fd leak in minigbm-upstream allocator (and check composer
     import/free path); until then the leaked buffers can be released only by
     restarting the affected graphics services (risky — requires user approval;
     do not restart SurfaceFlinger/composer casually) or fixing the library.
  2. Workaround for decoder start: reduce high-order allocation stalls in
     `vb2_dma_sg_alloc_compacted()` (e.g. patch to allocate order-0/low-order
     pages or cap orders) and/or reduce input/capture buffer count/size; test
     whether freeing memory via a safe allocator restart makes `REQBUFS`
     instant.
  3. Keep hardware decoder preference (`media_codecs_c2.xml` rank 1) and do not
     run `mediacodeclist_generator` again.
  4. Sync pending `media_codecs_c2.xml` rank change to VM staging/active tree
     when `<BUILDER>` starts.


## 17. 2026-12-22: live lag diagnosis & targeted tuning (`j97`)

- **Baseline state (uptime 24 min, kernel `7.3.0-rc1+` Dec 18 15:10 UTC, load `1.47/1.42/1.40`):**
  - Top cumulative CPU: `drmfb-composer3` v9 (`7bb6af16e637183518b19723f974655d`, pid 505) **02:30 (10%)**, `[irq/67-apple-z2-irq]` **01:02 (4.1%, 24,324 IRQs on cpu0; dmesg `touch frame error -75, resynchronising`)**, `system_server` **00:57**, `surfaceflinger` **00:31**, `logd` **00:25** (spam: `MainlineSensorsIio` 400×, `ConnectivityService` 295×, `SQLiteTime` 218× in last 2000 lines), `com.android.systemui` **00:23**.
  - Memory pressure: `MemTotal 1898 MB`, `MemFree 71 MB` (`MemAvailable 395 MB`), **`Shmem 566 MB`**, `Unevictable 284 MB`, `CmaFree 10 MB / 128 MB`, **`zram0` 484 / 486 MB (99.7% full)** + disk swap `asp0n1p5` **19.6 MB** used, `vm.swappiness=60`, `vm.page-cluster=3`.
  - Animations off (`window/transition/animator = 0.0`); `debug.renderengine.backend=skiavkthreaded`, `vendor.hwc.drmfb.device_composition=1`, `60 Hz`.
  - `com.android.systemui` (`wmshell.main`) logged `Slow dispatch/delivery` **36–103 ms**; repeated `ART-GC ... performed_compaction:1` across `system_server`, `challegram`, `youtube.music`, `gms`.
- **Live changes applied (no reboot, no flash):**
  - `cmd package compile -m speed -f dev.vulcanlauncher` → `Success` (`status=speed`, `reason=cmdline`; was `verify`).
  - `cmd package compile -m speed -f com.android.settings` → `Success` (`status=speed`, `reason=cmdline`; was `verify`).
  - `echo 0 > /proc/sys/vm/page-cluster` (was `3`; volatile across reboot).
  - `echo 3 > /sys/module/powervr/parameters/a8_perf_max` (was `1`, `a8_perf_min` kept at `1`; volatile across reboot; takes effect on next GPU firmware wake).
  - `setprop` Dalvik heap props: `dalvik.vm.heapstartsize=16m` (was `8m`), `heapminfree=4m` (`512k`), `heapmaxfree=16m` (`8m`), `heaptargetutilization=0.6` (`0.75`). Note: `/vendor/build.prop` lines 134–137 already hold these values, and no other checked `*build.prop` had them; live props take effect only after the next `zygote64` restart / reboot.
  - Verified YouTube Music (`app.morphe.android.apps.youtube.music`) is no longer installed (`pm uninstall` returned `DELETE_FAILED_INTERNAL_ERROR`; subsequent `pm path` and `pm list packages -f | grep -i youtube` were empty). `app.revanced.android.gms` was left intact.
- **Not persisted / still open:** `page-cluster=0` and `a8_perf_max=3` are volatile sysctl/sysfs writes; `Shmem 566 MB` breakdown, `MainlineSensorsIio` log spam, and `apple-z2` `-75` IRQ load remain to be investigated.

### 17.1 Additional live tuning & critical `DMA-BUF` leak found (2026-12-22)

- **Live tweaks applied (no reboot, no flash):**
  - `setprop log.tag.MainlineSensorsIio S`, `SQLiteTime S`, `SQLiteCursor S`; `logcat -G 256K`.
  - `scaling_min_freq`: `300000 -> 600000` (volatile).
  - `/dev/cpuset/{background,system-background}/cpus`: `0-1 -> 1` (`foreground`/`top-app` kept `0-1`).
  - `device_config put activity_manager use_compaction false`, `max_cached_processes 12`, `max_phantom_processes 2147483647`; `settings put global settings_enable_monitor_phantom_procs false`.
  - `/proc/irq/67/smp_affinity` (`apple-z2-irq`): stayed `3` (AIC-GPIO does not allow moving to cpu1).
  - `am force-stop`: `com.android.printspooler`, `com.android.healthconnect.controller`, `org.lineageos.updater`, `com.android.wallpaper`, `org.fdroid.fdroid` (`MemFree` `71 -> 278 MB`, `MemAvailable` `395 -> 546 MB`).
  - Default `HOME` confirmed as `com.android.launcher3/.uioverrides.QuickstepLauncher` (`dev.vulcanlauncher` is secondary — left `launcher3` untouched).
  - Partial AOT run (`task-1932`) was truncated by a USB drop during `com.android.inputmethod.latin`; re-run needed for `inputmethod.latin`, `futon`, `challegram`, `vlc`.
- **CRITICAL root cause of RAM/CMA exhaustion (`DMA-BUF` leak):**
  - `dmabuf_dump`: **`dmabuf total: 2,957,000 kB`** (`PROCESS TOTAL 2,951,780 kB`), `CmaFree: 1,240 kB / 131,072 kB`, `Shmem: 543 MB`.
  - **`android.hardware.graphics.allocator-service.minigbm_upstream` (pid 448) holds 425 open FDs (410 `/dmabuf` FDs!)**, including stale buffers (`LegacyFramebufferSurface`, `VRI[resolutionchanger]#11`, `screenshot`, `MainActivity`, `NotificationShade`). Compare: `drmfb-composer3` = 51 FDs, `surfaceflinger` = 148 FDs.
  - Next step: audit `gbm_mesa_bo_destroy()` and `cros_gralloc/aidl/Allocator.cpp` in `external/minigbm-upstream` (check whether `GbmMesaBoPriv` / `priv->fds[]` are deleted/closed after Binder export), patch & rebuild `libminigbm_gralloc_upstream.so` / allocator binary.

### 17.2 Root cause & fix of 2.95 GB `DMA-BUF` FD leak (`zink` scanout PRIME FD) + AOT completion (2026-12-22)

- **Root cause found via `FD_TRACE` in `libgbm_mesa_wrapper.so`:**
  - `384x384` (non-`SCANOUT`): `pre=18 create=18 destroy=19 end=19` → **0 leaked FDs**.
  - `1536x2048` (`SCANOUT`): `pre=18 create=19 destroy=20 end=20` → **`gbm_bo_create()` leaked 1 `/dmabuf` FD per allocation**.
  - In `external/mesa/src/gallium/drivers/zink/zink_resource.c` (`resource_create()`), when `!whandle && screen->ro && (templ2.bind & PIPE_BIND_SCANOUT)`, `renderonly_scanout_for_resource(&templ2, screen->ro, &handle)` exports a PRIME FD via `drmPrimeHandleToFD`, `resource_object_create()` calls `os_dupfd_cloexec(whandle->handle)`, and the original `handle.handle` was **never closed**, leaking 1 FD inside `allocator-service` for every `SCANOUT` surface ever allocated.
- **Fix (`patches/orchard-mesa-android/zink-scanout-close-ro-fd.patch`, hooked in `scripts/sync_and_prep.sh`):**
  - Hoist `ro_scanout_fd` / `ro_handle` to `resource_create()` scope and `close(ro_scanout_fd)` immediately after `resource_object_create()` returns (both success and failure paths).
  - Reverted temporary `FD_TRACE` from `gbm_mesa_wrapper.c`, built `out/fixes-v12/libgallium_dri.so` (`md5 84fd37731cee113b70aeefcb4c3aee26`) and clean `out/fixes-v12/libgbm_mesa_wrapper.so` (`md5 917830295dbc4bd387f7635ef237fe2f`), deployed live to `/vendor/lib64/` (backups in `.snapshots/2026-12-22-pre-fdtrace/`).
- **Verified result on iPad (`allocator pid=13738`):**
  - `after start`: `total_fds=15 dmabuf=0`; after `3x screencap /dev/null`: **`total_fds=15 dmabuf=0`** (zero leak).
  - `dmabuf total`: `2,957,000 kB` → **`188,372 kB`** (184 MB).
  - `Shmem`: `566 MB` → **`200 MB`**; `CmaFree`: `1.2 MB` → **`70 MB`**; `MemAvailable`: `395 MB` → **`1,145 MB`**; `MemFree`: `71 MB` → **`430 MB`**.
- **AOT compilation completed:**
  - `com.android.inputmethod.latin` → `speed` (`Success`)
  - `io.github.landwarderer.futon` → `speed` (`Success`)
  - `org.thunderdog.challegram` → `speed-profile` (`Success`)
  - `org.videolan.vlc` → `speed-profile` (`Success`)

### 17.3 CPU contention diagnosis, persistent `init.j97.rc` tuning & composer priority (2026-12-22)

- **Diagnosis after `stop; start` (`dev.vulcanlauncher` foreground):**
  - `loadavg 7.24`, `PSI cpu some avg10=46.51%`, 19 runnable threads on 2 cores; `EventHub` (`InputReader`) logged `Slow read` 208–244 ms; `dev.vulcanlauncher` GPU p50 was 8 ms while frame p50/p90/p99 was 36/89/200 ms (`Slow UI thread: 72`, `Slow issue draw commands: 99`, 9× `GPU 4950ms`).
  - `stop; start` and earlier restarts had reset volatile tuning (`scaling_min_freq=300000`, `a8_perf_min/max=1/1`, `cpuset/{background,system-background}=0-1`), while `com.android.launcher3` (192 MB, 5.5% CPU) ran alongside `dev.vulcanlauncher`.
- **Live & persistent changes applied:**
  - Live: `scaling_min_freq=600000`, `a8_perf_min=2`, `a8_perf_max=3`, `cpuset/{background,system-background}/cpus=1`, `vm.page-cluster=0`, `renice -n -10` on all `drmfb-composer3` worker/binder threads (main thread is already `SCHED_FIFO` prio 2), `cmd package set-home-activity dev.vulcanlauncher/.MainActivity`, `am force-stop com.android.launcher3 com.android.settings`.
  - Persistent on tablet: updated `/vendor/etc/init/hw/init.j97.rc` (`md5 17bff646752a588538cfb6db6ef703ef`, `u:object_r:vendor_configs_file:s0`; backup in `.snapshots/2026-12-22-pre-init-rc/init.j97.rc`) to apply `cpuset` (`background`/`system-background`/`restricted` → `1` on `early-boot` and `sys.boot_completed=1`), `a8_perf_min=2`, `a8_perf_max=3`, `scaling_min_freq=600000`, `vm.page-cluster=0` on boot. Survives reboot, lost on `vendor.img` flash.
  - Persistent in repo & VM: updated `device-apple-j97/configs/init/init.j97.rc` with the same tuning and synced to `/mnt/build/patches-j97/` and `/mnt/build/lineage/device/apple/j97/configs/init/init.j97.rc`.

### 17.4 Removed `dev.vulcanlauncher` in favor of single `com.android.launcher3` (2026-12-22)

- Set `com.android.launcher3/.uioverrides.QuickstepLauncher` as default home (`cmd package set-home-activity`) and uninstalled `dev.vulcanlauncher` (`pm uninstall dev.vulcanlauncher` → `Success`; previously `/data/app/.../dev.vulcanlauncher-.../base.apk`).
- Verified `mCurrentFocus` is `com.android.launcher3/com.android.launcher3.uioverrides.QuickstepLauncher`, `Shmem 207 MB`, `Swap used 0 MB`, `MemFree 152 MB`.

### 17.5 Recents (`Overview`) freeze diagnosis & permanent ART heap / EGL blobcache fix (2026-12-22)

- **Diagnosis (`KEYCODE_APP_SWITCH` → `KEYCODE_HOME`, 2×):**
  - `SystemUI` was **not** the bottleneck (`1` frame, `0` jank, `7 ms` total, `3 ms` GPU, `30 ms` CPU in 3.21 s). All Recents rendering runs in `com.android.launcher3` (`QuickstepLauncher` + `Taskbar`).
  - **~509 ms freeze on `Overview -> Normal`:** `QuickstepLauncher` (`16` frames, `87.50%` janky, `p50=69 ms`, `p90=500 ms`, `p95/p99=550 ms`) hit `ART-GC ... young:0 performed_compaction:1` immediately followed by `Choreographer: Skipped 32 frames!` (`frame 38594` `IssueDrawCommandsStart -> SwapBuffers = 506.3 ms`, `DequeueBufferDuration = 15.9 µs`). Cause: `phone-xhdpi-2048-dalvik-heap.mk` was inherited **after** `PRODUCT_PROPERTY_OVERRIDES` in `device.mk`, leaving runtime `dalvik.vm.heap*` at `8m/512k/8m/0.75` (`Dalvik Heap Size = 10.1 MB`).
  - **25–97 ms frame stutter:** `SurfaceFlinger --timestats` showed `totalFrames=41`, `missedFrames=21`, `averageFrameDuration=36.341 ms`, `clientCompositionFrames=0`, `averageRenderEngineTiming=0.000 ms`, `appBufferStuffingJankyFrames=17`, `sfSchedulingJankyFrames=21`; `drmfb-composer3` used `530 ms` CPU in 3.21 s (`1536×2048` full-screen animation), causing `27–40 ms` `dequeueBuffer` stalls in `Launcher3`. Note: `drmfb-composer-device-neon-yuv.patch` (2D NEON + `FB_DAMAGE_CLIPS`) and `j97-simpledrm-xbgr8888-direct-scanout.patch` are already active.
  - **`GPU HISTOGRAM 4950ms=2`:** measurement artifact when `GpuCompleted` reported ~26.6 s earlier than `SwapBuffers` (`SwapBuffersCompleted` was `2.5–13.8 ms`; real `GPU p50=6 ms`, `p90=15–19 ms`).
  - **ANGLE warning:** `EGL blobcache multifile is not enabled` / `multifile size is not configured`.
- **Permanent changes applied:**
  - `device-apple-j97/device.mk`: moved `$(call inherit-product, frameworks/native/build/phone-xhdpi-2048-dalvik-heap.mk)` **before** `PRODUCT_PROPERTY_OVERRIDES` and added `ro.egl.blobcache.multifile=true`, `ro.egl.blobcache.multifile_limit=134217728`, `ro.egl.blobcache.multifile_entry_limit=1048576`.
  - `device-apple-j97/configs/init/init.j97.rc` & live `/vendor/etc/init/hw/init.j97.rc` (`md5 19e624ddaa4b0caaceff8795caf95f7c`, backup `.snapshots/2026-12-22-pre-heap-cache/init.j97.rc`): added `setprop` in `on init` (before `zygote` starts) for `dalvik.vm.heapstartsize=16m`, `heapminfree=4m`, `heapmaxfree=16m`, `heaptargetutilization=0.6`, `debug.egl.blobcache.multifile=true`, `multifile_limit=134217728`, `multifile_entry_limit=1048576`.
  - Applied live via `setprop` + `stop && start` (restarted Zygote/Launcher3 `pid 5464` without rebooting iPad).
- **Verified result (Recents enter/exit 2× after `wm dismiss-keyguard`):**
  - `Choreographer: Skipped 32 frames` (~509 ms freeze) **eliminated**; `ART-GC` in `droid.launcher3` (`pid 5464`) dropped to **`young:1`** only (no `young:0` full compaction).
  - `Launcher3` (`123` frames): `Janky frames: 51 (41.46%)`, `p50=25 ms`, **`p90=69 ms`**, **`p95=93 ms`**, **`p99=150 ms`** (was `500/550 ms`), `GPU p50=5 ms`, `p90=14 ms`, `p95=16 ms`, `p99=19 ms` (`4950ms=0`).

### 17.6 Fixed HW H.264 video playback (`c2.v4l2.avc.decoder`) in Gallery & NewPipe (2026-12-22)

- **Root cause:** `/vendor/lib64/libv4l2_codec2_{components,v4l2,common}.so` and `/vendor/bin/hw/android.hardware.media.c2-service-v4l2` on the tablet were still from `2026-12-16` (prior to the `2026-12-17` `patches/v4l2-codec2-stateless-h264.patch` update reducing `kNumInputBuffers` `16 -> 8` and `kInputBufferSizeFor1080p` `16 MB -> 2 MB`).
  - With `16 × 16 MB = 256 MB` on `CmaTotal=128 MB`, `(OUTPUT_MPLANE)Requesting 16 buffers` stalled for **18.78 s** (`20:26:33.333 -> 20:26:52.113`), tripping `CCodec`'s 3 s `start()` timeout (`previous call to start exceeded timeout`, `err 0x80000000/UNKNOWN_ERROR`) and aborting `ExoPlayer` in both `org.lineageos.glimpse` and `org.schabi.newpipe`.
- **Fix built & deployed live:**
  - Built `libv4l2_codec2_components`, `libv4l2_codec2_v4l2`, `libv4l2_codec2_common`, and `android.hardware.media.c2-service-v4l2` on `lineage24-j97-builder` (`04:51`), pulled to `out/v4l2-fix/`, backed up originals to `.snapshots/2026-12-22-pre-v4l2-fix/`, pushed to `/vendor/lib64/` and `/vendor/bin/hw/` with `restorecon`, and restarted `android-hardware-media-c2-v4l2-hal` (`pid 7855`).
  - `md5sum`: `android.hardware.media.c2-service-v4l2` `5e4dd9ee88ef3f09ff303f84a06b2cfc`, `libv4l2_codec2_common.so` `a361c00d0ead43ee3d7f0086f0e11384`, `libv4l2_codec2_components.so` `5167e8c655edc6d5d01ee4974894823c`, `libv4l2_codec2_v4l2.so` `cb043d9ada3d1f8b9d032fda8d14e6c3`.
- **Verified result (`org.lineageos.glimpse/.ViewActivity` on `content://media/external/video/media/39`):**
  - `(OUTPUT_MPLANE)Requesting 8 buffers` → `got 8 buffers` in **140 ms** (`20:34:49.033 -> 20:34:49.173`); `(CAPTURE_MPLANE)Requesting 25 buffers` → `got 25 buffers` in `<1 ms`; `V4L2Decoder: Set state Idle => Decoding`, active `SurfaceView(BLAST)`, zero `CodecException`/`Playback error`.

### 17.7 Kernel patch for non-contiguous `apple-vxd` side buffers (`j97-vxd-dev-buf-sg.patch`, 2026-12-22)

- **Observation on subsequent playback (`Glimpse` + `NewPipe`):**
  - `V4L2Decoder` requested `25` `CAPTURE_MPLANE` buffers (`1920x1088`); on each buffer, `apple_vxd_buf_init()` called `apple_vxd_dev_buf_alloc()`, which allocated a `1,060,864 B` (`259` contiguous pages) side buffer from `linux,cma` via `dma_alloc_coherent()`.
  - With `CmaTotal=128 MB` and `dmabuf total` ~`775–847 MB`, `cma_alloc(259 pages)` failed with `ret: -16` (`-EBUSY`) / `-12` (`-ENOMEM`) on capture buffer 2–3 (`apple-vxd 207f00000.video-codec: capture buffer 3: 1060864-byte side buffer: -12`), causing `(CAPTURE_MPLANE)VIDIOC_QBUF failed`.
- **Kernel fix (`patches/j97-vxd-dev-buf-sg.patch`, hooked in `scripts/prep_kernel_and_j97.sh`):**
  - Converted `apple_vxd_dev_buf_alloc()` / `apple_vxd_dev_buf_free()` in `drivers/media/platform/apple/vxd/apple-vxd-gart.c` (and `struct apple_vxd_dev_buf` in `apple-vxd.h`) from `dma_alloc_coherent()` (contiguous CMA) to per-page `alloc_page(GFP_KERNEL | __GFP_ZERO)` + `sg_alloc_table_from_pages()` + `dma_map_sgtable(..., DMA_BIDIRECTIONAL, 0)` + `vmap(..., pgprot_dmacoherent(PAGE_KERNEL))` + `apple_vxd_gart_map_sgt()`.
  - Eliminates all contiguous CMA allocations for `apple-vxd` side buffers and internal VXD buffers (`rendec`, `nalu`, `h264`/`hevc` state).
  - Synced to VM `/mnt/build/patches-j97/` and applied cleanly in `/mnt/build/lineage/kernel/apple/orchard` (`git apply --check` OK).
  - Fixed `R_AARCH64_ADR_PREL_LO21` out-of-range relocation in `patches/j97-simpledrm-xbgr8888-direct-scanout.patch` (`drm_format_helper_arm64.S`: `adr x3, .Lrbswap_idx` → `adrp` + `add :lo12:`).
  - Built `m kernel bootimage` on `lineage24-j97-builder` (`03:38`, succeeded) and downloaded to `out/kernel-vxd-sg/`: `kernel` (`13M`, `md5 5f3a45c0e9798149213d93793dffcb8a`), `boot.img` (`14M`, `md5 5ed999c8a32a5a4470ab601f65e805b9`). Ready to boot via DFU (`scripts/boot_system.sh`) when user requests.

### 17.8 Live `apple-vxd.ko` (no-BTF) test, `drmfb-composer3` profile, and `apple_adbe_drm` test DTB (2026-12-23)

- **Booting standalone `out/kernel-vxd-sg/kernel` with `2026-12-18` `ramdisk.cpio.gz` failed:** returned to DFU/recovery after `Starting m1n1` (`Waiting for Linux`), due to `modversions` / `ramdisk` module mismatch with `2026-12-18` assets. Reverted `scripts/boot_system.sh` to default `$ASSET_DIR/kernel.gz` (`2026-12-18`) and added `DTB_OVERRIDE` / `KERNEL_OVERRIDE` env var support.
- **Live `apple-vxd.ko` (`j97-vxd-dev-buf-sg.patch`) deployment:**
  - Rebuilt `apple-vxd.ko` (`m kernel`, `11:14`, `vermagic: 7.3.0-rc1+ SMP preempt mod_unload modversions aarch64`). Initial `insmod` failed with `failed to validate module [apple_vxd] BTF: -22` against `2026-12-18` `vmlinux`.
  - Stripped `.BTF` / `.BTF.ext` with `llvm-objcopy` (`out/vxd-sg-module/apple-vxd.nobtf.ko`, `176,160 B`), backed up original `/vendor/lib/modules/apple-vxd.ko` to `.snapshots/2026-12-23-pre-vxd-sg-ko/`, pushed & `insmod` succeeded (`apple_vxd 110592 0`), restarted `android-hardware-media-c2-v4l2-hal`.
- **`simpleperf` UI profiling (`task-clock`, 3 s UI swipe + Recents):**
  - `drmfb-composer3`: `1,293` samples (**~43% CPU**): `BlitRgb32Unscaled` `47.64%`, `ScanRgb32AlphaRect` `12.06%`, `drm_fb_memcpy_neon` `10.36%`, `__memcpy_aarch64_simd` `9.28%`.
  - `com.android.launcher3` (`status=speed`): `723` samples (**~24% CPU**), >`8.2%` in `ART MarkCompact` GC.
  - `surfaceflinger`: `172` samples (**~5.7% CPU**).
- **`apple_adbe_drm` investigation & test DTB:**
  - `CONFIG_DRM_APPLE_ADBE=y` and `CONFIG_APPLE_DART=y` are already compiled into the running kernel, and `drivers/gpu/drm/adbe/adbe_drv.c` includes the iPad mini 4 panel (`1536x2048`), `DRM_MODE_CONNECTOR_eDP`, and `DRM_FORMAT_XRGB8888`.
  - Built test DTB `out/dtb-j97-adbe.img` (`36K`, `md5 5cb1f6b595e07a6a0a3001d3d16c02cc`) by flipping `display-controller@206200000` (`disp0`) `status = "disabled"` → `"okay"`. Ready to test via `DTB_OVERRIDE="$PWD/out/dtb-j97-adbe.img" bash scripts/boot_system.sh`.

### 17.9 `apple_adbe_drm` active + `drmfb-composer3` `ScanRgb32AlphaRect` optimization (2026-12-23)

- **Booted with `apple_adbe_drm` (`out/dtb-j97-adbe.img`):** `card1-eDP-1` (`1536x2048`), `drm_fb_memcpy_neon` dropped from `10.36%` to **`0%`**, `drmfb-composer3` `simpleperf` (3 s UI swipe + Recents, `task-clock`) dropped `1,293 -> 968` samples (`-25%` CPU), with `ScanRgb32AlphaRect` at `14.77%` (`BlitRgb32Unscaled` `34.92%`, `BlitRgb32ScaledRect` `17.05%`, `CompositeLayersToXrgb8888::$_0` `3.62%`).
- **Optimization implemented (`patches/drmfb-composer-scan-alpha-opt.patch`, hooked in `scripts/sync_and_prep.sh`):**
  1. `ScanRgb32AlphaRect`: accumulated `vorrq_u8` / `vandq_u8` across the whole row and ran horizontal `vmaxvq_u32` / `vminvq_u32` reduction once per row instead of per 16-pixel chunk.
  2. `compositeTileRange`: skipped `ScanRgb32AlphaRect` whenever no visible layer below `l_idx` intersects the tile `[tx0, ty0, tx1, ty1]`; if additionally `active_count == 0` and a full-tile `PREMULTIPLIED` `kRgb32Unscaled` (`pa == 255`) covers the tile, classified it as `kFullOpaque` (`Fast path 1` directly to `dst_base` without `tile_buf`).
- **Built & deployed live:**
  - Built `android.hardware.graphics.composer3-service.drmfb` (`m -j8`, `lunch lineage_j97-cp2a-userdebug`, `19:08`) on `lineage24-j97-builder`, pulled to `out/drmfb-opt/android.hardware.graphics.composer3-service.drmfb` (`221,360 B`, `md5 56c50e9c8a5da437f5de799293f7841c`).
  - Backed up previous `/vendor/bin/hw/android.hardware.graphics.composer3-service.drmfb` (`237,744 B`, `md5 7bb6af16e637183518b19723f974655d`) to `.snapshots/2026-12-23-pre-drmfb-opt/`.
  - Pushed to `/vendor/bin/hw/android.hardware.graphics.composer3-service.drmfb`, restarted `vendor.hwcomposer-3.drmfb` (`pid 2615`) + Android framework (`stop && start`, `surfaceflinger pid 2761`).
- **Verified `simpleperf -p 2615 -e task-clock -f 1000 --duration 3` (UI swipe + Recents):**
  - Total samples dropped **`968 -> 870`** (`-10.1%` vs unpatched on `apple_adbe_drm`; `-32.7%` vs `1,293` on `simpledrm`).
  - **`ScanRgb32AlphaRect` disappeared completely from the profile** (was `14.77%`); `CompositeLayersToXrgb8888::$_0` dropped `3.62% -> 2.30%`; `DrawPreparedLayer` (including inlined `BlitRgb*`) `75.29%`.
  - `Launcher3` `gfxinfo` (59 frames post-restart): `p50=25 ms`, `GPU p50=1 ms`, `p90=5 ms`.

### 17.10 Fixed `v4l2_codec2` SPS `OUTPUT_MPLANE` sizing & `frame_cropping_flag` (`libv4l2_codec2_v4l2.so`, 2026-12-23)

- **Root cause of VLC green screen with video in top-left corner & oversized `2048x1088` buffers:**
  - `V4L2Decoder::startOutputQueue()` ignored `mH264Parser->codedSize()` and overwrote `mCodedSize` with `getFormatInfo()` (`1920x1088`), while `apple-vxd` does not implement `VIDIOC_G_SELECTION`/`VIDIOC_G_CROP` (`ioctl() VIDIOC_G_CROP failed`), so `mVisibleRect` fell back to `1920x1088`.
  - `apple_vxd_fill_decoded_pixfmt()` aligns `bytesperline` to 256 B (`ALIGN(1920, 256) = 2048`), causing `poolSize = 2048x1088` (`3,275.11 KiB` per buffer) even for 720p streams (`media/39`: `ffprobe` & SPS `674d401f...` = `1280x720`, `crop=(0,0,0,0)`). In VLC, 720p frames rendered in the top-left of `2048x1088` with zeroed YUV padding (`Y=0, U=0, V=0` = green).
  - Additionally, `StatelessH264Parser::parseSps()` did not parse `frame_cropping_flag`.
- **Fix (updated `patches/v4l2-codec2-stateless-h264.patch`, synced VM ↔ local):**
  - `StatelessH264Parser.{h,cpp}`: parse `frame_cropping_flag` and compute `visibleRect()` (handling `chroma_format_idc` and `frame_mbs_only_flag`); log `Parsed SPS: coded=... visible=... crop=...`.
  - `V4L2Decoder.cpp`: before `changeResolution()` (on first SPS or safe resize with no in-flight requests), release borrowed `inputBuffer`, stop/deallocate queues, update `OUTPUT_MPLANE` format to `spsCodedSize`, restart input queue; in `startOutputQueue()`, prefer `mH264Parser->codedSize()` and `mH264Parser->visibleRect()` over `getFormatInfo()` / `VIDIOC_G_CROP`.
- **Built & deployed live:**
  - Built `libv4l2_codec2_v4l2` (`m -j8`, `05:59`) on `lineage24-j97-builder`, pulled to `out/v4l2-sps-crop/libv4l2_codec2_v4l2.so` (`268,224 B`, `md5 18b6696d542d42a1f99e8664eb7011ac`).
  - Backed up previous `/vendor/lib64/libv4l2_codec2_v4l2.so` (`md5 cb043d9ada3d1f8b9d032fda8d14e6c3`) to `.snapshots/2026-12-23-pre-v4l2-sps-crop/`.
  - Pushed to `/vendor/lib64/libv4l2_codec2_v4l2.so` (`chmod 0644`, `restorecon`), restarted `android.hardware.media.c2-service-v4l2`.
- **Verified live:**
  - Glimpse (`media/39`): `Parsed SPS: coded=1280x720 visible=(0,0)1280x720 crop=(0,0,0,0)`, `startOutputQueue: req=1280x720 driver=1280x720 bpl=1280 visible=(0,0) 1280x720` (no `VIDIOC_G_CROP failed`), `Need 25 output buffers. coded size: 1280x720`. Note: Glimpse itself still stalled in `VideoFramePool::getVideoFrameTask()` (`Failed to fetch block, err=1` on stop) — separate from the SPS sizing bug (open issue).
  - NewPipe (`720p`): `SurfaceView(BLAST)` allocated **`w/h:1280x720`, `size:1363.11KiB`** (down from `2048x1088` / `3275.11KiB`, **-58% buffer memory**), VXD IRQ `79` actively climbing `1758 -> 2120` (`frameIndex = 383`, zero `picture refused` errors).
  - Note: never run `debuggerd -b` on `android.hardware.media.c2-service-v4l2` — it kills the HAL (`errcode=-32`).

### 17.11 Remaining smoothness optimization backlog (2026-12-23)

Current baseline after `apple_adbe_drm`, `ScanRgb32AlphaRect` opt, and `v4l2_codec2` SPS/crop fix: `drmfb-composer3` at **870 samples / 3 s** (`DrawPreparedLayer` `75.29%`, `__memset_aarch64` `5.40%`, `CompositeLayersToXrgb8888::$_0` `2.30%`; earlier un-inlined breakdown: `BlitRgb32Unscaled` `34.92%`, `BlitRgb32ScaledRect` `17.05%`, `PopulateScaledCache` `9.19%`), `Launcher3` `p50=25 ms` with `GPU p50=1 ms`.

1. **Userspace (no kernel/ROM rebuild):**
   - **Zero-copy scanout in `drmfb-composer3`:** pass single opaque fullscreen `XRGB8888`/`BGRX8888` layer straight to `apple_adbe_drm` primary plane (`drmPrimeFDToHandle` + `drmModeAddFB2`) instead of copying 12.6 MB on CPU in `DrawPreparedLayer`.
   - **Optimize `DrawPreparedLayer` (`75.29%`) & eliminate `__memset_aarch64` (`5.40%`):** tune NEON `BlitRgb32Unscaled` (`PREMULTIPLIED` path), `BlitRgb32ScaledRect`, and `PopulateScaledCache`; avoid zeroing `tile_buf` when a tile is fully covered/opaque; test write-combining `mmap` / prefetch and bypassing `tile_buf` for single-layer updates.
   - **Remaining video issues:** fix `Glimpse` stalling in `VideoFramePool::getVideoFrameTask()` (`Failed to fetch block, err=1` on stop) and `apple-vxd` `decode: picture refused (-22): a reference picture has no CAPTURE buffer` on seek/start in `VLC`; investigate `NewPipe` `latency_avg: 212 ms` reported in `dumpsys media.metrics`.
2. **Full ROM rebuild:**
   - **Drop `+crc` (`crc32cx`) in Bionic/system (`armv8-a` without `+crc`):** logcat still shows `Mismatch between instruction set variant of device (ISA: Arm64 Feature string: a53,crc,-lse,...) and features returned by the hardware (ISA: Arm64 Feature string: a53,-crc,-lse,...)`; removing `+crc` eliminates `el0_undef` → `do_el0_undef` traps (11–14% CPU in `SurfaceFlinger` and apps per §4.2).
3. **Kernel (`drivers/gpu/drm/adbe/adbe_drv.c` — requires matching kernel + modules build):**
   - **Enable hardware `overlay` (`layer 1`) on A8/T7000 (`adbe_hw_t7000`):** `adbe_drv.c` already implements `hw->overlay` (currently `true` only for A10 `adbe_hw_t8010`), supporting hardware-blended `ARGB8888` and hardware-scaled `NV12` (`ADP_FORMAT_NV12`, `L_SCALE_POS_X`/`L_SCALE_INV_X`). Driver comment notes A8 `AppleH7ADBE0` shares the same ADP control, parameter FIFO, layer, and blend CRC registers and format words — needs hardware verification on J97.
   - **Check native `XBGR8888`/`ABGR8888` format word on T7000:** currently `adbe_drv.c` exposes only `XRGB8888`, forcing `drmfb-composer3` to swap R↔B in software for every pixel from Android (`SkiaGL`/HWUI). Supporting `XBGR8888` would turn unscaled blits into plain `memcpy`.

### 17.12 Built `apple_adbe_drm` overlay/format-probe kernel + `drmfb-composer-blit-opt.patch` + `ibss` `boot_recovery.sh` (2026-12-23)

- **Kernel patch (`patches/j97-adbe-t7000-overlay-xbgr.patch`, hooked in `scripts/prep_kernel_and_j97.sh`):**
  - Enabled `.overlay = true` on `adbe_hw_t7000` (guarded by `apple_adbe_drm.t7000_overlay=0` cmdline fallback).
  - Removed `&& !adbe->scanout` restriction so `overlay` works with `dart-disp0` translated scanout, adding `ov_cur_fb` + `ov_retire[ADBE_HOLD_MAX]` retired via `adbe_hold_release()` after `ADBE_HOLD_FRAMES + 1` frame boundaries.
  - Added `/sys/module/apple_adbe_drm/parameters/` controls: `primary_format_override` (`0644`, runtime R/B swap bit probing, `0` = default `XRGB8888`), `xbgr_format` (`0444`, default `0`), and `abgr_format` (`0444`, default `0`).
- **Composer v2 patch (`patches/drmfb-composer-blit-opt.patch`, hooked in `scripts/sync_and_prep.sh`):**
  - Replaced `ScaledLayerCache::bgra_bytes` `std::vector<uint8_t>` (`resize()` zeroing up to 12.6 MB = `__memset_aarch64` `5.40%`) with `std::unique_ptr<uint8_t[]>` + `bgra_cap` (uninitialized allocation).
  - Upgraded `BlitRgb32Unscaled` `blitBlendRows` from 8-px `vld4_u8` + `vmaxv`/`vminv` to 16-px fast-skip/fast-opaque via 64-bit OR/AND and `vqtbl1q_u8` + `vst1q_u8`.
  - Allowed bottom-most `PREMULTIPLIED` `pa == 255` full-tile layer to skip `FillSolidRect(tile_buf)` even when `active_count > 0` (under `StatusBar`/`Taskbar`).
  - Unrolled `FillSolidRect` NEON store loop to 64 B/iter.
- **Combined VM build succeeded (`m -j8 kernel bootimage android.hardware.graphics.composer3-service.drmfb`, `04:54`):**
  - Downloaded to `out/kernel-adbe-ov/`:
    - `kernel` (`md5 f56957a097689faabed53e9a55f83dff`)
    - `ramdisk.img` (`md5 e47626953bbe0acfa8078e660a3b6253`)
    - `boot.img` (`md5 9e6176cc1178ec858c1a009df03ab841`)
    - `j97-modules-adbe-ov.tar.gz` (`md5 e2ba51be1eba148d231ce6f8a917b524`, matching `7.3.0-rc1+` `.ko` set)
    - `dtb-j97-adbe.img` (`md5 5cb1f6b595e07a6a0a3001d3d16c02cc`)
  - Downloaded composer v2 to `out/drmfb-opt-v2/android.hardware.graphics.composer3-service.drmfb` (`md5 8709fea63246a0db9b317b9c505bd1f0`).
  - **Deployed via recovery (`asp0n1p2` = `/vendor`, 2026-12-23):** backed up previous 108 files of `/vendor/lib/modules` + composer v1 to `.snapshots/2026-12-23-pre-kernel-adbe-ov/`; verified 1:1 match of all 103 `.ko` names; pushed all 103 matching `7.3.0-rc1+` `.ko` (`apple-vxd.ko` `md5 57a54b4cef29ec51ec03d13aad0b13e1`) and composer v2 (`md5 8709fea63246a0db9b317b9c505bd1f0`), preserved metadata files, set ownership/perms, `sync && umount /mnt/vendor`.
  - Boot system with: `KERNEL_OVERRIDE="$PWD/out/kernel-adbe-ov/kernel" DTB_OVERRIDE="$PWD/out/kernel-adbe-ov/dtb-j97-adbe.img" bash scripts/boot_system.sh`.
- **Rewrote `scripts/boot_recovery.sh` based on `scripts/boot_system.sh`:**
  - Uses `orchard run --ibss` with pinned extraction offsets/MD5s from `out/m1n1-recovery.bin` (`md5 7a8c7617913f6e14e1c3e7cdde4131f5`): `kernel.gz` (`0x63a29f +12900228`), `ramdisk-recovery.cpio.gz` (`0x1287a23 +14689957`), `dtb-j97.img` (`0x39e113 +36556`, `apple,j97`). Synced to VM `/mnt/build/scripts/` and `/mnt/build/patches-j97/scripts/`.
  - Successfully booted recovery via retry loop (`iBSS` + `iBEC` + `m1n1`).

### 17.13 Booted new `apple_adbe_drm` kernel (`ramdisk.img` match) + UI benchmark (2026-12-23)

- **Boot root cause resolved:** booting `out/kernel-adbe-ov/kernel` with the old `2026-12-18` `ramdisk.cpio.gz` failed at `Waiting for Linux` because the ramdisk contains 5 `.ko` modules (`apple-sio-dma.ko`, `apple-sio.ko`, `apple_z2.ko`, `asp.ko`, `virt-dma.ko`) built for the old kernel. Passing matching `out/kernel-adbe-ov/ramdisk.img` + `out/kernel-adbe-ov/dtb-j97-adbe.img` booted cleanly (`7.3.0-rc1+ #2 Wed Dec 23 01:08:04 UTC 2026`).
- **Kernel state verified:**
  - `apple-adbe 206200000.display-controller`: `display DART quiet check passed: crc d275a746 alias d275a746 faults +0 attach 26us underrun attach=0`.
  - `/sys/module/apple_adbe_drm/parameters/`: `t7000_overlay=Y`, `dart_scanout=Y`, `primary_format_override`, `xbgr_format`, `abgr_format` all present.
  - `apple_vxd` and `apple_z2` loaded cleanly; zero `apple-adbe` faults/underruns in `dmesg`.
- **UI benchmark (`drmfb-composer3` v2, PID `519`; `surfaceflinger` PID `461`):**
  - **5× continuous swipe up+down (`Launcher3` + `SurfaceFlinger --timestats`):**
    - `totalFrames=145`, `missedFrames=137`, **`clientCompositionFrames=0`**, **`averageRenderEngineTiming=0.000 ms`**.
    - **`averageFrameDuration=32.469 ms`** (was `36.341 ms` on `simpledrm`, **-3.87 ms/frame**), **`appBufferStuffingJankyFrames=2`** (was `17`).
    - `Launcher3` `gfxinfo` (222 frames): `Janky frames: 182 (81.98%)`, `p50=40 ms`, `p90=69 ms`, `p95=73 ms`, `p99=89 ms`, `GPU p50=11 ms`, `p90=18 ms`.
    - `simpleperf -p 519 -e task-clock -f 1000 --duration 3` (`1,664` samples): `BlitRgb32Unscaled` `40.44%`, `BlitRgb32ScaledRect` `26.74%`, `PopulateScaledCache` `9.25%`, `ScanRgb32AlphaRect` `7.51%`, `DrawPreparedLayer` `4.27%`, `__memcpy_aarch64_simd` `3.61%`, `CompositeLayersToXrgb8888::$_0` `3.19%`, **`__memset_aarch64` `0.24%`** (down from **`5.40%`**).
  - **Swipe + Recents (`simpleperf`, 3 s, comparable workload):** `982` samples: `BlitRgb32ScaledRect` `26.99%`, `BlitRgb32Unscaled` `25.56%` (down from `34.92%` earlier), `DrawPreparedLayer` `15.99%`, `ScanRgb32AlphaRect` `11.00%`, `PopulateScaledCache` `3.67%` (down from `9.19%`), `__memcpy_aarch64_simd` `2.85%`, `CompositeLayersToXrgb8888::$_0` `1.63%` (down from `2.30%`).
  - **Key takeaway:** `__memset_aarch64` (`ScaledLayerCache`) is eliminated (`5.40% -> 0.24%`) and `BlitRgb32Unscaled` improved (`34.92% -> 25.56%`); remaining composer hotspots are `BlitRgb32ScaledRect` (`26.99%`) and the fact that `drmfb-composer3` still composites on CPU instead of using the newly exposed `apple_adbe_drm` `overlay` plane / zero-copy scanout.

### 17.14 Built `drmfb-composer3` v3: hardware overlay (`plane[37]`) + primary zero-copy (2026-12-23)

- **Live pre-disconnect diagnostics confirmed on `7.3.0-rc1+ #2` (`sys.boot_completed=1`):**
  - Booted cleanly via `orchard run --ibss` with `out/kernel-adbe-ov/{kernel,dtb-j97-adbe.img,ramdisk.img}` (note: `orchard` keeps waiting for Linux USB mode after Android ADB comes up — kill after `sys.boot_completed=1`).
  - `/sys/kernel/debug/dri/1/state`: `plane[35]` (`primary`, `XR24`, `1536x2048`, `pitch=6144`, `normalized-zpos=0`, `fb=48`, `dma_addr=0x75000000`) and `plane[37]` (`overlay`, `normalized-zpos=1`, `crtc=(null)`, `fb=0`) both exposed on `crtc[44]` (`eDP-1`).
  - `/sys/module/apple_adbe_drm/parameters/`: `t7000_overlay=Y`, `dart_scanout=Y`, `dart_scanout_verify=N`, `primary_format_override=0`, `xbgr_format=0`, `abgr_format=0`.
  - `dmesg`: `display DART quiet check passed: crc 2edf5de0 alias 2edf5de0 faults +0 attach 26us underrun attach=0 first=1 q2=0x0 r=0x0` (zero pipe errors, zero underruns, zero DART faults).
  - Current live composer v2 `dumpsys`: `DRM fd=6 backend=atomic modifiers=1 syncobj=0 firmware=0 ... swapRb=0 cpuConversion=1`, `display=0 eDP-1 connected=1 ... connector=46 crtc=44 plane=35`.
- **Kernel constraints verified in `drivers/gpu/drm/adbe/adbe_drv.c`:**
  - `plane[35]` (primary, `zpos=0`): `XRGB8888`, `XRGB2101010` (plus `XBGR8888` only if `xbgr_format` param set), no scaling, `pitch % 64 == 0`, `pitch <= 32768`, linear modifier.
  - `plane[37]` (overlay, `zpos=1`): `ARGB8888`, `NV12` (plus `ABGR8888` only if `abgr_format` param set); **no XRGB** (alpha byte always counts on blended layer 1); `src` in `[32, 4096]`, scale `1/4x..4x`, `addr % 64 == 0`, `pitch % 64 == 0`, `pitch <= 32768`; properties `pixel blend mode` (`Pre-multiplied`/`Coverage`), `COLOR_ENCODING` (`BT.601`/`BT.709`), `COLOR_RANGE` (`limited`/`full`).
- **Incremental patch (`patches/drmfb-composer-hw-overlay-zerocopy.patch`, `md5 67f80ece79ae91e4a7c3a648527bdadd`, hooked in `scripts/sync_and_prep.sh`, synced VM ↔ local):**
  - `LayerCompositor.{h,cpp}`: save `modifier`, `num_planes`, `plane_fds`, `plane_pitches`, `plane_offsets`, and cached `std::shared_ptr<DrmFramebuffer>` on `LayerBuffer` (sole handle owner stays `LayerBuffer`); propagate `buffer_dirty` on `CompositeLayer`.
  - `ComposerClient.cpp`: pass `cl.buffer_dirty` and `geometry_dirty` (`!state->geometry_dirty_rects.empty()`) into `DrmDevice::PresentComposite()`.
  - `DrmDevice.{h,cpp}`:
    - Discover `overlay_plane_id` (`DRM_PLANE_TYPE_OVERLAY` on the active CRTC) in `FindPipeline()`; resolve `pixel blend mode`, `COLOR_ENCODING`, `COLOR_RANGE` enum values via `GetEnumProperty()` and cache `primary_formats`/`overlay_formats` in `DiscoverProperties()`; expose `overlayPlane`, `lastPriZC`, `lastOv` in `Dump()`.
    - Add `ImportLayerFramebuffer()` (`drmPrimeFDToHandle` + `drmModeAddFB2`, validating non-protected, linear modifier, 64 B pitch/offset alignment, `pitch <= 32768`, `FLEX_YCbCr_420` → `NV12` when 2-plane interleaved CbCr).
    - `PresentComposite()`: guarded by runtime props `vendor.hwc.drmfb.hw_overlay` (default `1`), `vendor.hwc.drmfb.zero_copy` (default `1`), `vendor.hwc.drmfb.debug_overlay` (default `0`). Offloads 1 unoccluded layer to `plane[37]` (preferring `NV12`/`FLEX_YCbCr_420` video first, then largest eligible `ARGB8888`/`ABGR8888` with `PREMULTIPLIED`/`COVERAGE` blend), and scans out a 1:1 fullscreen opaque top remaining layer directly on `plane[35]` when format matches. Skips `CompositeLayersToXrgb8888()` when overlay is unchanged and no remaining layer/geometry is dirty. Runs `DRM_MODE_ATOMIC_TEST_ONLY` on config changes (omitting `IN_FENCE_FD` on test commits) and falls back cleanly to software `composite_fb` with overlay disabled if test/commit fails. Clears overlay plane on `SetPower(false)` and drops active FB refs.
  - Note: Android `RGBA_8888` (`ABGR8888`) layers will automatically qualify for zero-copy/overlay once `xbgr_format`/`abgr_format` are confirmed via live `primary_format_override` probing.
- **Built artifact (deployed 2026-12-23, `be5197e`):**
  - Clean incremental build (`lunch lineage_j97-cp2a-userdebug && m -j8 android.hardware.graphics.composer3-service.drmfb`, `02:21`, 0 warnings/errors).
  - Downloaded to `out/drmfb-opt-v3/android.hardware.graphics.composer3-service.drmfb` (`238,192 B`, `md5 975b77efc64a7ab3589e4cc9d552b8e6`).
  - `git apply --check` passed on a clean worktree with the 3 prior `drmfb` patches applied.
- **Default boot script updated (`26dd0bb`):**
  - `scripts/boot_system.sh` now defaults to standalone `out/kernel-adbe-ov/{kernel,ramdisk.img,dtb-j97-adbe.img}` with pinned MD5 checks and DTB `compatible == "apple,j97"` check (passing a monolithic `m1n1` payload as `$1` still works). Note: VM `lineage24-j97-builder` was powered off, so sync `scripts/boot_system.sh` to `/mnt/build/scripts/` and `/mnt/build/patches-j97/scripts/` on next VM start.
- **Live deployment & verification (2026-12-23):**
  - Backed up composer v2 (`md5 8709fea63246a0db9b317b9c505bd1f0`) to `.snapshots/2026-12-23-pre-drmfb-overlay/android.hardware.graphics.composer3-service.drmfb`.
  - Pushed v3 (`md5 975b77efc64a7ab3589e4cc9d552b8e6`) to `/vendor/bin/hw/android.hardware.graphics.composer3-service.drmfb` (`chmod 0755`, `restorecon`), restarted `drmfb-composer3` + `stop && start`.
  - `dumpsys android.hardware.graphics.composer3.IComposer/default`: **`overlayPlane=37`** discovered cleanly (`plane=35 overlayPlane=37 lastPriZC=-1 lastOv=0(-1)`); zero `apple-adbe` faults/underruns/FIFO errors in `dmesg`.
  - **5× swipe UI benchmark (`Launcher3` + `SurfaceFlinger --timestats`):**
    - `totalFrames=254`, `missedFrames=40`, `clientCompositionFrames=0`, `averageRenderEngineTiming=0.000 ms`, **`averageFrameDuration=20.449 ms`** (vs `32.469 ms` on v2).
    - `Launcher3 gfxinfo` (91 frames): `Janky: 41 (45.05%)`, `p50=34 ms`, `p90=150 ms`, `p95=200 ms`, `p99=700 ms`, `GPU p50=5 ms`, `p90=14 ms`, `p95=17 ms`, `p99=19 ms`.
  - **Why `lastPriZC=-1 lastOv=0(-1)` on UI and VLC:**
    - All 4 UI layers (`Taskbar`, `StatusBar`, `Launcher3`, scaled `Wallpaper BBQ wrapper`) are `RGBA_8888` (`ABGR8888`), while `apple_adbe_drm` exposes only `XRGB8888` (`plane[35]`) and `ARGB8888`/`NV12` (`plane[37]`).
    - VLC fullscreen playback (`layers=2`): `SurfaceView[VLC]` (`z=11`, `1536x2048`) outputs `RGBA_8888` (NOT `NV12`), under a static full-screen transparent `VRI-org.videolan.vlc` (`z=12`, `frame=140`).
    - `simpleperf` during VLC (`3 s`, `944` samples): `DrawPreparedLayer` **`51.17%`** (R↔B swap on `1536x2048`), **`ScanRgb32AlphaRect` `30.40%`** (re-scanning the SAME unchanged transparent `VRI-org.videolan.vlc` buffer every video frame!), `__memset_aarch64` `3.07%`.
- **Next steps:**
  1. **Switch/verify `vendor.hwc.drmfb.device_composition=0` (`CLIENT` / `RE Vulkan` / `BGRA_8888` zero-copy) permanently** after user tests real UI + video playback (`YV12` guard in place; watch for `VK_ERROR_DEVICE_LOST` on video).
  2. **Cache per-buffer `all_transparent` / tile alpha classification** in `LayerCompositor` (invalidated by `LayerBuffer::generation`) if `DEVICE` mode is ever kept as fallback (eliminates the `30.40%` `ScanRgb32AlphaRect` hotspot on static transparent layers).
  3. **Fix 1-line `adbe_drv.c` `primary_format_override` revert condition** (`adbe_primary_fmt_override || adbe_xbgr_format` skipped writing `ADP_FORMAT_XRGB8888` back when set to `0`, requiring a dummy non-zero transition before `0`).
  4. Sync `scripts/boot_system.sh` to VM on next VM boot.

### 17.15 `ADP_FORMAT` (`primary_format_override`) full bit-scan + `BGRA_8888` zero-copy `16.877 ms` breakthrough (2026-12-23)

- **Full single-bit scan of `ADP_FORMAT` (`0x053e4001`) on A8/T7000** (verified live via `org.lineageos.jelly` RGB/YCM probe page over `adb reverse tcp:8765`, auto-reverted via `0x053e4001` before `0`):
  - `bits [3:1]` (`0x053e4003/5/9`): hardware **flip / orientation / mirror**.
  - `bit 4` (`0x053e4011`): black → red; `bit 5` (`0x053e4021`): black → green; `bit 7` (`0x053e4081`): pixelization.
  - `bit 21` (`0x051e4001`), `bit 22` (`0x057e4001`): mandatory (changing either yields solid red screen).
  - `bits [27:24]`: pixel format (`1` = `XRGB2101010`, `4` = swapped colors + broken scaling, `5` = `XRGB8888`, `6`/`7` = solid red).
  - `bits 6, 8–20, 23, 28–31`: no visible change.
  - No pure R↔B swap (`XBGR8888`/`ABGR8888`) bit found in `ADP_FORMAT` (Orchard's `adbe_drv.c` also lists only `XRGB8888`, `XRGB2101010`, `NV12`, and 2-plane 10-bit).
  - Bug noted in `patches/j97-adbe-t7000-overlay-xbgr.patch`: `if ((adbe_primary_fmt_override || adbe_xbgr_format) && format != adbe->cur_format)` ignores revert to `0`; must transition via a dummy non-zero value → `0x053e4001` → `0`.
- **`BGRA_8888` zero-copy check (`vendor.hwc.drmfb.bgra_client_target=1`, `device_composition=0`):**
  - Confirmed `LegacyFramebufferSurface` already allocates `HAL_PIXEL_FORMAT_BGRA_8888` (`req fmt: 5`, `fourcc: 0x34325241` / `AR24`, `mod=0`, `pitch=6144`, `1536x2048`).
  - On `apple_adbe_drm` (`dart_scanout=Y`), **`CLIENT` (`RE Vulkan`, `BGRA_8888`)** bypasses the CPU copy/swap completely (`drmfb-composer3` `simpleperf`: **`156` samples / 4 s = 3.9% of 1 core**, `0%` `PrepareFramebuffer`/`memcpy`/`BlitRgb32*`/`ScanRgb32AlphaRect`!):
    - `5× swipe` (run 1, `drmfb` profile): `totalFrames=284`, `missedFrames=62`, **`averageFrameDuration=17.479 ms`**, `Launcher3` (420 frames) `Janky=44.76%`, `p50=32 ms`, `p90=61 ms`, `p99=89 ms`, `GPU p50=10 ms`, `p90=16 ms`.
    - `5× swipe` (run 2, `SF` profile `664` samples / 4 s): `totalFrames=253`, `missedFrames=60`, **`averageFrameDuration=17.874 ms`**, `Launcher3` (152 frames) **`Janky=26.32%`**, **`p50=27 ms`**, **`p90=53 ms`**, **`p99=85 ms`**, `GPU p50=6 ms`, `p90=17 ms`.
    - `swipe + Recents`: `totalFrames=220`, `missedFrames=32`, **`averageFrameDuration=16.877 ms`** (**59.3 FPS!**), `Launcher3` `Janky=35.35%`, `p50=29 ms`, `p90=69 ms`, `p99=105 ms`, `GPU p50=10 ms`, `p90=17 ms`.
  - Side-by-side `DEVICE=1` (v3 NEON, `5× swipe`): `totalFrames=277`, `missedFrames=68`, `averageFrameDuration=20.487 ms`, `Launcher3` `Janky=24.69%`, `p50=25 ms`, `p90=53 ms`, `p99=550 ms`, `GPU p50=3 ms`, `p90=10 ms`.
  - **Key takeaway:** On `apple_adbe_drm`, `CLIENT` (`BGRA_8888` zero-copy) beats `DEVICE=1` on `averageFrameDuration` (**`16.88–17.87 ms` vs `20.49 ms`**), `p99` (**`85–105 ms` vs `550–700 ms`**), and total CPU (`composer` + `SF` combined `~205 samples/s` vs `~315 samples/s` for `composer` alone). Switched live to `vendor.hwc.drmfb.device_composition=0` for user testing (2026-12-23, `target=50`, zero `apple-adbe` errors).

### 17.16 NewPipe video lag diagnosis (live on `device_composition=0`, 2026-12-23)

- **Display composition is NOT the bottleneck:** `drmfb-composer3` used only **`4.0%` CPU** (`surfaceflinger` `16.0%`), `averageFrameDuration=18.646 ms` across 2,904 frames.
- **Root cause #1 — Severe RAM/CMA starvation from leaked/accumulated `dma-buf`s (`775–951 MB`!):**
  - `/sys/kernel/debug/dma_buf/bufinfo`: `156–286` objects, **`775–951 MB`** total (peaked at `951,689,216 B` after 2× shade swipes!).
  - Top objects: `screenshot` (`18×` = **`208.4 MiB`**; `Launcher3` holds `24` screenshot FDs), `VRI[NotificationShade]#2..#74` (`22×` distinct `12 MiB` buffers = **`264 MiB`**, **0 mapped** in `drmfb-composer3` yet **22 open FDs** in `drmfb-composer3`!), `VRI[DesktopWallpaperActivity]#9` (`6×` = `72 MiB`), `[2177]` (`54 MiB`), `system` (`132×` = `17.4 MiB`), `SurfaceView[org.schabi.]` (`20×` = `14.1 MiB`).
  - `MemAvailable` collapsed to **`131–193 MB`** and **`CmaFree` collapsed to `4,096–4,204 kB` (`4 MB` out of `128 MB`!)**.
  - Consequence in `top`: **`kcompactd0` `26.0%` CPU**, **`kswapd0` `12.0%` CPU**, `108% sys` CPU, `3% idle`.
  - Consequence in `NewPipe`: `15,672` major faults + `84,697` minor faults, **4× `mark compact GC` in 3.6 s (`1088 + 637 + 435 + 396 ms = 2.55 s`!)** with heap pinned at `25–40 MB`, `gfxinfo` `p99=550 ms` / `GPU p99=4,950 ms`, ending in ANR (`Killing 12908:org.schabi.newpipe: user request after error`).
  - High FD counts observed during playback: `org.schabi.newpipe` (`344` dmabuf FDs), `c2-service-v4l2` (`228` dmabuf FDs, up from `8` at idle; also entered `D` state at `22%` CPU), `com.android.launcher3` (`139` dmabuf FDs), `surfaceflinger` (`73` dmabuf FDs), `drmfb-composer3` (`55`–`145` total FDs, **22 unmapped `NotificationShade` FDs**).
- **Root cause #2 — `v4l2_codec2` allocates `25` `CAPTURE_MPLANE` buffers even for 480p (`864x480`, `bpl=1024`) + `8× 2 MB` `OUTPUT_MPLANE`**, competing for the starved `4 MB` CMA pool.
- **Side effect:** During NewPipe's ANR, `system_server` ran `libdebuggerd_client` on `c2-service-v4l2` (`11276`), restarting it as `14095` (known `debuggerd` kill issue). Also `com.android.systemui` `wmshell.main` logged `IllegalStateException: Expected non-null transition state` in `DragToDesktopTransitionHandler`.
- **Next steps:**
  1. Trace and plug the unmapped **`NotificationShade` (22 FDs / 264 MB) + `c2-service-v4l2` (228 FDs) + `NewPipe` (344 FDs)** `dma-buf` FD leaks (`ComposerClient.cpp` `destroyLayer`/`buffer_slots`/`makeFromAidl` + `minigbm` `freeBuffer`).
  2. Reduce `v4l2_codec2` `CAPTURE_MPLANE` buffer count (or check why `Need 25 output buffers` is requested for H.264 480p) and verify CMA headroom stays healthy (`> 40 MB`).
  3. Notice: `device_composition=0` remains live for user UI testing; revert with `setprop vendor.hwc.drmfb.device_composition 1` if needed.

### 17.17 Isolated the `12 MB`-per-layer `dma-buf` FD leak in `drmfb-composer3` (2026-12-23)

- **Clean post-boot baseline** (`scripts/boot_system.sh` now defaults to `out/kernel-adbe-ov/{kernel,ramdisk.img,dtb-j97-adbe.img}`, verified MD5 + DTB `apple,j97`):
  - `MemAvailable: 736,704 kB`, `CmaFree: 68,412 kB`, `dma-buf: 62 objects, 191,918,080 B` (`183 MiB`), `HWC (530): 57 total / 46 dmabuf`, `SF (459): 133 / 71`, `c2-service-v4l2 (433): 6 / 0`.
- **Repro after 3× NotificationShade (`DEVICE=1`) + 5× NotificationShade (`CLIENT=0`) + Settings/SplashScreen/PlatLogo:**
  - `dma-buf` grew `183 MiB -> 311 MiB` (`96 objects`).
  - **Every destroyed `NotificationShade#2/#4/#5/#6/#7/#8/#10`, `settings#12`, and `Splash Screen android#14` left EXACTLY 1 open `flags=02` (`dup()` without `O_CLOEXEC`) `dmabuf` FD (`count: 1`, `12,582,912 B`, `0` mappings in `/proc/530/maps`!) inside `drmfb-composer3` (`PID 530`) — `9 × 12 MB = 108 MB` leaked in ~2 minutes!**
  - Meanwhile `SystemUI` and `SurfaceFlinger` had **`0`** `NotificationShade` FDs, proving `drmfb-composer3` is the **sole** owner (`count: 1`, e.g. `fd=33 ino=150 VRI[NotificationShade]#2`).
  - `PlatLogoActivity#0` left `0` FDs after pressing HOME (all 3 live `flags=02` FDs closed cleanly).
  - Live buffers (`LegacyFramebufferSurface`, `QuickstepLauncher`, `Taskbar`, `StatusBar`, `Wallpaper`) each have exactly 1 `flags=02` FD per active buffer (same `dup()` from `gbm_mesa_bo_import()` in `patches/minigbm-upstream-lazy-import-map.patch:494`).
  - `readelf -sW` confirmed `drmfb-composer3` calls `makeFromAidl` (not `dupFromAidl`), `importBufferNoValidate`, and `freeBuffer`.
  - **Root cause narrowed to:** an unbalanced `importBufferNoValidate` / `freeBuffer` or `cros_gralloc` / `gbm_mesa_bo_import` `dup()` leak (why `munmap()` ran in `~LayerBuffer()` while the `flags=02` FD remained open at `count: 1`). Needs VM inspection of `external/minigbm-upstream/{cros_gralloc,gbm_mesa_driver}` + `ComposerClient.cpp` (`setLayerBuffer`/`destroyLayer`).

### 17.18 Fixed `minigbm_upstream` `GbmMesaBoPriv` FD leak (`.bo_release`) + permanent `CLIENT` mode + Home double-tap (2026-12-23)

- **Root cause found in `external/minigbm-upstream/drv.c` + `gbm_mesa_driver/gbm_mesa_driver.cpp`:**
  - `drv_bo_destroy()` skips `backend->bo_destroy()` whenever `drv_bo_release()` returns `false` (another `bo` in the same process holds a reference to the same `inode`), then frees `struct bo`.
  - `backend_gbm_mesa` implemented `.bo_destroy = gbm_mesa_bo_destroy` **without `.bo_release`**.
  - Whenever the same `dma-buf` inode was imported twice in a process, the first `bo` freed leaked its `GbmMesaBoPriv` (owning `UniqueFd(dup(data->fds[plane]))` = `flags=02` 12 MB `dma-buf` FD) permanently.
- **Fix (`patches/minigbm-upstream-gbm-mesa-bo-release.patch`, `md5 af1fd8daca3d48acf994b559ec68bd77`, hooked in `scripts/sync_and_prep.sh`, synced VM ↔ local):**
  - Wired `.bo_release = gbm_mesa_bo_destroy,` in `gbm_mesa_driver/gbm_mesa_driver.cpp` (`gbm_mesa_bo_destroy` is already idempotent via `if (bo->priv)` + `bo->priv = nullptr`, and `gbm_mesa_bo_unmap` guards `if (priv)`).
  - Rebuilt `m -j$(nproc) libminigbm_gralloc_upstream` (`13:00` cold Soong analysis after scratch reset; `135,944 B`, `md5 11147dc8e9e47be849bcc3fae104e4b4`; downloaded to `out/minigbm-leakfix/libminigbm_gralloc_upstream.so`).
  - Backed up old `/vendor/lib64/libminigbm_gralloc_upstream.so` (`md5 049b4d18b44cf695aaf3776357bf5125`) to `.snapshots/2026-12-23-pre-minigbm-leakfix/libminigbm_gralloc_upstream.so`, pushed new `.so`, `chmod 0644`, `restorecon`, restarted UI (`stop && start`).
- **Verified live (after `6× NotificationShade` + `2× Settings` + `HOME` + `5× swipe`):**
  - `HWC` FDs dropped **`89 → 80`** (`dmabuf 70 → 65`), `SF` dmabuf FDs dropped **`80 → 70`**.
  - **`HWC flags=02 FDs with count=1`: `0` (EMPTY — leak completely eliminated!)**.
  - `dma-buf` total: **`73 objects, 180,613,120 B` (`172 MiB`, down from `775–951 MiB`!)**: `NotificationShade` = exact `3` (`36 MiB`), `QuickstepLauncher` = `3` (`36 MiB`), `LegacyFramebufferSurface` = `3` (`36 MiB`), `screenshot` = `2` (`24 MiB`).
  - `MemAvailable`: **`604–616 MiB`** (up from `131–193 MiB`).
  - `5× swipe` (`CLIENT` / `BGRA_8888` zero-copy): `totalFrames=245`, `missedFrames=47`, `averageFrameDuration=19.453 ms`, `Launcher3` `Janky=36.33%`, `p50=28 ms`, `p90=61 ms`, `GPU p50=9 ms`, `p90=16 ms`.
- **Other permanent changes applied in the same session:**
  - `vendor.hwc.drmfb.device_composition=0` made permanent in `device-apple-j97/device.mk` (`md5 fd9ac041443686dbc74d8cb3f443b9a1`) and `device-apple-j97/configs/init/init.j97.rc` (`md5 723569dab747bd234125863ba1cd3767`), pushed to `/vendor/etc/init/hw/init.j97.rc`, synced to VM (`9436c89`).
  - `settings put --lineage system key_home_double_tap_action 2` (`Action.APP_SWITCH` = Recents; previously `null`), verified readback `2` (persistent in `/data/system/users/0/`).
  - `scripts/boot_system.sh` synced to VM staging (`/mnt/build/scripts/` and `/mnt/build/patches-j97/scripts/`).
- **VM note:** after fresh VM start, `j97-scratch.service` created `/mnt/build/lineage/out` owned by `root:root`; ran `sudo chown kamil:kamil /mnt/build/lineage/out` before building.
