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
- `guide.md` — partition layout and recovery/zip flashing flow.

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

