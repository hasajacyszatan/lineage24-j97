# LineageOS 24 for iPad mini 4 (J97)

## Read this first

**`notes.md` in this directory is the project notebook and must be read before doing
any work here.** It holds the current device state, measurements, root causes,
experiment results (including dead ends) and the open task list. This file only
contains stable rules and environment facts.

**Agents MUST keep `notes.md` up to date.** After every non-trivial session (and
before finishing a task), update `notes.md` with the current device state, new
measurements, changes made, failed experiments/dead ends and next steps, and
commit it to git with the related change. Never leave only an uncommitted
`notes.md` update; do not defer note updates to a later session. Keep `AGENTS.md`
free of dated status reports.

## Working rules (user preferences — follow strictly)

- **Use git for edits.** Track changes to project files with git: if this directory is
  not a git repository yet, initialise one (`git init`) and make a baseline commit of
  the source/config files before editing; then commit every logical change with a
  descriptive message (and keep `notes.md` updates in the same or a follow-up commit).
  Never commit build outputs, backups or large binaries (`out/`, `.snapshots/`,
  `artifacts/`, `firmware-j97/`, `*.apk`); add them to `.gitignore` instead.
- **Do not start a ROM build, flash an image, or reboot the iPad unless the user
  explicitly asks.** Most fixes are applied live over `adb`.
- **Explain a change before applying it**; take a snapshot/backup first when a
  change touches `/vendor`, the composer or SurfaceFlinger.
- The iPad's boot is **tethered** (DFU + `scripts/boot_no_wifi_gpu.sh`); a hung
  device costs the user a manual DFU recovery. Treat restarts as expensive: batch
  changes, never restart the composer/SurfaceFlinger "just to check".
- **Wi-Fi must work after every boot.** PCIe `remove`+`rescan` is configured in
  `on boot` in `/vendor/etc/init/init.j97.rc` (see `notes.md` §3). Do not introduce
  any change that requires flashing without asking.
- Prefer runtime properties and `/vendor` files over rebuilds; remember that
  `/vendor` writes survive reboots but are lost when `vendor.img` is flashed.
- Profiling: **never** run system-wide sampling (`simpleperf -a`) on this 2-core
  device; it froze the tablet once. One process at a time, `task-clock`,
  `cpu-cycles` is unsupported.

## Device quick facts

- iPad mini 4 Cellular, `iPad5,2`, `j97`, Apple A8 / T7000, 2 cores @1512 MHz, 2 GB RAM + zram.
- LineageOS 24.0 / Android 17, `userdebug`, SELinux **Permissive**, adb shell is **root**.
- Display 1536x2048, `simpledrm` with a **single plane** ⇒ SurfaceFlinger always
  composes on the GPU and the kernel copies the frame again (`drm_fb_memcpy_neon`).
- `adb remount` works (real ext4 rw on `/vendor`) despite a verity-footer warning.

## Build machine

- GCE VM `<BUILDER>`, project `<PROJECT_ID>`, zone `<ZONE>`:
  `gcloud compute ssh <BUILDER> --project=<PROJECT_ID> --zone=<ZONE>`
- Storage:
  - `/mnt/build` — persistent 220 GB `pd-balanced` disk: source tree, `patches-j97`, `ccache`, `logs`, `out-j97`.
  - `/mnt/scratch` — 2×375 GB NVMe RAID-0, **ephemeral** (wiped on stop): `lineage/out` bind mount, mesa host tools, swap.
  - `j97-scratch.service` (`/usr/local/sbin/j97-scratch.sh`) recreates RAID-0, the `out` bind mount and swap on boot.
- Remote tree `/mnt/build/lineage`; persistent build inputs `/mnt/build/patches-j97`; logs in `/mnt/build/logs`.
- `j97-autostop.timer` powers the VM off after 1 h idle. This is intentional — **do not recreate the old periodic build watchdog**, the user asked for its removal.
- After a fresh start: `scripts/setup_vm.sh` (idempotent) → `scripts/sync_and_prep.sh` → `scripts/build_orchard_mesa_host_tools.sh` if scratch was lost.

## GPU configuration (summary)

- Kernel is OrchardLinux with the PowerVR A8 driver; Vulkan HAL is Orchard Mesa built
  from source and packaged as `/vendor/lib64/hw/vulkan.imagination.so`
  (`ro.hardware.vulkan=imagination`). GLES goes through ANGLE.
- `BOARD_MESA3D_VULKAN_DRIVERS := imagination`, `BOARD_MESA3D_GALLIUM_DRIVERS := softpipe`
  (Orchard Meson rejects the `swrast` alias), `minigbm-upstream` with
  `TARGET_MINIGBM_PLATFORM := gbm_mesa`, `TARGET_INITIAL_BRINGUP := false`.
- Rationale and all Mesa/Android glue pitfalls (placeholder `.so`, `vulkan.imagination`
  naming, host `pco_clc`/`pdsc_precomp`, blocked `external/mesa/Android.mk`) are documented
  in `notes.md` §7. Read it before touching the Mesa glue.

## Source-of-truth files

- `device-apple-j97/BoardConfig.mk` — board config, kernel source/config fragments, Mesa drivers.
- `device-apple-j97/device.mk` — ANGLE, minigbm, Vulkan HAL props, device packages, init rc packaging.
- `device-apple-j97/configs/init/init.j97.rc` — device init (cpuset, modprobe, mounts, zram).
- `device-apple-j97/configs/kernel/j97.config` — kernel fragment (contains `CONFIG_BRCMFMAC=y`, the Wi-Fi regression origin).
- `patches/orchard-mesa-android/` — Android glue for Orchard Mesa and its patches.
- `patches/*.patch` — minigbm, skia, connectivity and kernel fixes.
- `scripts/` — `setup_vm.sh`, `setup_scratch.sh`, `sync_and_prep.sh`, `autostop.sh`,
  `build_rom.sh`, `focused_build.sh`, `build_orchard_mesa_host_tools.sh`,
  `boot_no_wifi_gpu.sh`, `boot_recovery.sh`.
- `INSTRUKCJA.md` — partition layout and recovery/zip flashing flow.

Changes to these files are not enough on their own: copy them into
`/mnt/build/patches-j97` and the active remote tree, because `repo sync` overwrites
the tree.

## VM ↔ local parity and tablet-only changes (mandatory)

- **Keep the local repo and VM tree in identical state.** The local directory is
  the source of truth and must mirror the VM:
  - `device-apple-j97/` ↔ `/mnt/build/patches-j97/device-apple-j97/` and the active
    `/mnt/build/lineage/device/apple/j97/`;
  - `patches/` ↔ `/mnt/build/patches-j97/`;
  - `scripts/` ↔ `/mnt/build/scripts/` and `/mnt/build/patches-j97/scripts/`;
  - root staging copies in `/mnt/build/patches-j97/` (`BoardConfig.mk`, `device.mk`,
    `init.j97.rc`, `j97.config`, `modules.load.normal`, media/config/firmware prebuilts)
    must match the active device tree / local source.
  - VM-only extra scripts may exist, but shared files must never diverge. Never
    change a source-of-truth file only locally or only on the VM.
- **Verify parity before and after every VM build or sync.** Compare `md5sum`/`diff`
  of local files against VM staging and the active tree (remember `repo sync` can
  revert applied patches; re-check applied patch state and `git status` in patched
  trees). After a VM restart/scratch wipe, re-sync staging and active tree before
  building, and record any sync mismatch fixed in `notes.md`.
- **Every change applied only on the tablet MUST be recorded unconditionally and
  immediately in `notes.md`** (same session, committed with related changes): exact
  file/property/sysfs path, before/after hashes or values, backup location, how it
  was applied, whether it survives reboot or `vendor.img`/`system.img` flash, and
  whether/how it is reflected in the repo/VM tree. Also update the tablet-vs-build
  difference inventory (`notes-build-differences.md` / `notes.md`) for every live
  deployment and keep it current. Do not rely on memory or `/tmp`: if not recorded in
  the repo and committed, it is considered lost.

## Plan osiągnięcia 60 FPS

### Budżet klatki (16.67 ms) i zdiagnozowane wąskie gardła

Rozdzielczość 1536×2048×4 oznacza **12.6 MB na pełną klatkę**. Przy 60 Hz budżet
wynosi **16.67 ms**, tymczasem w obecnej architekturze każda klatka przekracza go
ponad dwukrotnie:

1. **Podwójna praca GPU (~22–25 ms > 16.67 ms):** aplikacja/HWUI renderuje klatkę
   przez ANGLE→Vulkan (**10–15 ms GPU p50**), po czym `SurfaceFlinger` (`RenderEngine`)
   renderuje cały ekran drugi raz na tym samym GPU (**8–10 ms GPU**). Dopóki oba
   etapy idą sekwencyjnie na GPU, 60 FPS jest matematycznie niemożliwe.
2. **Potrójny zapis 12.6 MB w pamięci:** wyjście `RenderEngine` → konwersja kanałów
   NEON `ABGR8888 → XRGB8888` w `drmfb-composer3` (**5.4 ms CPU**) → kopia w kernelu
   `simpledrm` (`drm_fb_memcpy_neon`, **~3.5 ms CPU**).
3. **Pułapki `crc32cx` w Bionic:** Apple A8 (ARMv8.0 bez `+crc`) emuluje w kernelu
   (`el0_undef` → `do_el0_undef`) 29 instrukcji `crc32cx` z `libc.so`, tracąc
   **11–14% CPU** w `SurfaceFlinger` i aplikacjach.
4. **Ścieżka wideo YUV (`YV12` / `0x32315659`):** dekodery programowe (`c2.android.*`)
   wystawiają bufory `HAL_PIXEL_FORMAT_YV12`, których `SkiaGL`/ANGLE nie importuje
   jako `EGLImage` (abort `SurfaceFlinger`), a `SkiaVK` zawiesza na nich jednostkę
   3D PowerVR (`VK_ERROR_DEVICE_LOST` / watchdog firmware'u).

---

### Faza 1 — Zero-copy w userspace i częściowy scanout (`simpledrm` + `drmfb`)

- **Cel:** zejście z kosztu `drmfb-composer3` z **5.4 ms do ~0.3 ms CPU/klatkę** na
  stabilnym `SkiaGL` oraz ograniczenie kopii w kernelu do zmienionego obszaru ekranu.
- **Zadania:**
  1. Dodać w `simpledrm` (`drivers/gpu/drm/sysfb/simpledrm.c`) obsługę formatów
     `DRM_FORMAT_ABGR8888` i `DRM_FORMAT_XBGR8888` (= natywny `RGBA_8888` z `SkiaGL`)
     z konwersją R↔B w NEON **w locie** podczas istniejącej kopii do bufora firmware'u.
  2. Przekazywać `surfaceDamage` z HWC3 jako `FB_DAMAGE_CLIPS` w atomowym commicie
     DRM (`DrmDevice.cpp`), tak aby `simpledrm` kopiował wyłącznie zmienione
     prostokąty zamiast pełnych 12.6 MB przy drobnych zmianach UI.

### Faza 2 — Zdjęcie `RenderEngine` z GPU (kompozycja `DEVICE` w `drmfb-composer3`)

- **Cel:** usunięcie **8–10 ms pracy GPU** w `SurfaceFlinger`, dzięki czemu całe
  16.67 ms budżetu GPU zostaje dla aplikacji (której GPU p50 już wynosi **10–14 ms**).
- **Zadania:**
  1. **Fast-path 1 warstwy (`Composition::DEVICE`):** gdy na ekranie jest pojedyncza
     widoczna nieprzezroczysta warstwa pełnoekranowa (lub warstwy pod nią są w pełni
     zasłonięte), oznaczać ją jako `DEVICE` i przekazywać jej dma-buf bezpośrednio
     do `simpledrm` (`RenderEngine` = **0 ms**).
  2. **Lekki kompozytor 2D NEON (damage-aware) dla typowego UI (2–4 proste warstwy):**
     składać na CPU (drugi rdzeń Typhoon, równolegle z pracą GPU nad kolejną klatką)
     warstwę aplikacji + statyczne paski systemowe (status bar 1536×56, nav bar) bez
     skalowania/rotacji wprost do bufora scanoutu, tylko w granicach `damage`.
  3. **Fallback do `Composition::CLIENT`:** zostawić wyłącznie dla złożonych animacji
     okien (skalowanie, obrót, wiele półprzezroczystych warstw).
  4. **Wyłączenie ciężkich efektów SF:** ustawić `ro.surface_flinger.supports_background_blur=0`
     oraz `disable_blurs=1` (eliminacja wieloprzebiegowego Kawase blur).

### Faza 3 — Bezawaryjne i szybkie wideo YUV (`YV12` / `NV12`) + pamięć GPU

- **Cel:** zero crashy `SurfaceFlinger` przy odtwarzaniu wideo i brak udziału GPU w
  konwersji YUV.
- **Zadania:**
  1. Obsłużyć warstwy `HAL_PIXEL_FORMAT_YV12` / `YCbCr_420_888` w `drmfb-composer3`
     jako `Composition::DEVICE` (konwersja YUV→XRGB8888 + skalowanie bilinear/nearest
     w NEON w obrębie prostokąta wideo), omijając wadliwy import YUV w ANGLE i
     Orchard Mesa Vulkan.
  2. Niezależnie poprawić w `minigbm` (`gbm_mesa`) / `pvr_android.c` obsługę importu
     wielopłaszczyznowych AHB (dla aplikacji próbkujących wideo we własnym GL/VK).
  3. Zwiększyć rezerwację CMA dla GPU z 64 MB (`j97-gpu-cma-64mb.patch`) do 128–192 MB,
     eliminując `EGL_CONTEXT_LOST` po dłuższym czasie pracy.

### Faza 4 — Eliminacja pułapek `crc32cx` i strojenie kolejki klatek (rebuild ROM-u)

- **Cel:** odzyskanie **11–14% mocy CPU** w gorących procesach i redukcja opóźnień
  kolejki buforów.
- **Zadania:**
  1. Zbudować Bionic i system bez `+crc` w docelowym ISA (`armv8-a` bez rozszerzenia
     CRC32), usuwając wszystkie pułapki `el0_undef` → `do_el0_undef`.
  2. Dostroić `ro.surface_flinger.max_frame_buffer_acquired_buffers=3` i offsety
     fazowe VSYNC (`vsync_event_phase_offset_ns` / `vsync_sf_event_phase_offset_ns`),
     aby zlikwidować back-pressure kolejki buforów.

### Faza 5 — Optymalizacja GPU po stronie aplikacji (ANGLE / Orchard Mesa G5P)

- **Cel:** zbicie ogona p90 czasu GPU aplikacji z **~21 ms poniżej 16 ms**.
- **Zadania:**
  1. Zweryfikować wykorzystanie `EGL_KHR_partial_update` / `EXT_discard_framebuffer`
     w HWUI→ANGLE→PowerVR, aby unikać pełnego ładowania kafelków (`LOAD_OP_LOAD`)
     przy częściowym przerysowaniu klatki.
  2. Zbadać komunikaty `A8 timeline raw: result 0x…` w sterowniku kernela i gorące
     shadery PCO na architekturze G5P.

---

### Kryteria odbioru 60 FPS (test referencyjny z `notes.md` §4.1 przy 60 Hz)

- `SurfaceFlinger --timestats`: `averageFrameDuration` **≤ 16.8 ms**, dominacja
  `deviceCompositionFrames` podczas przewijania UI i odtwarzania wideo.
- `dumpsys gfxinfo com.android.launcher3`: p50 **≤ 16.7 ms**, p90 **≤ 22 ms**,
  `Janky frames` **< 15%**.
- Odtwarzanie wideo (`YV12`/`NV12`): **0 crashy** `SurfaceFlinger` i `RenderThread`.
