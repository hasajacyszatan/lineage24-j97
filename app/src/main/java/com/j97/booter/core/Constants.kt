package com.j97.booter.core

/**
 * Reference constants copied 1:1 from scripts/boot_system.sh and appplan.md §1.
 */
object Constants {
    const val TARGET_DEVICE = "j97"

    const val DEFAULT_PAYLOAD_NAME = "m1n1-boot-touch-watchdog-20261218.bin"
    const val DEFAULT_PAYLOAD_ID = "m1n1-boot-touch-watchdog-20261218"
    const val DEFAULT_PAYLOAD_MD5 = "d02136115c0d5237948677acedf7ec32"

    const val KERNEL_OFFSET = 0x63a2d2L
    const val KERNEL_SIZE = 12898664L
    const val KERNEL_MD5 = "f33626a6ee0830b873f8f9ed3e422430"

    const val RAMDISK_OFFSET = 0x128743aL
    const val RAMDISK_SIZE = 1722681L
    const val RAMDISK_MD5 = "77e82e59ae96f9e9452907257c637016"

    const val DTB_OFFSET = 0x39e146L
    const val DTB_SIZE = 36556L
    const val DTB_MD5 = "3a43445dcf22d56b34a1e52d43e1ad66"
    const val DTB_EXPECTED_COMPATIBLE = "apple,j97"

    const val USB_VID_APPLE = 0x05ac
    const val USB_PID_DFU = 0x1227
    const val USB_PID_RECOVERY = 0x1281
    const val USB_VID_GOOGLE_ADB = 0x18d1

    const val TIMEOUT_WAIT_DFU_SEC = 180
    const val TIMEOUT_IBSS_SEC = 180
    const val TIMEOUT_WAIT_ADB_SEC = 120
    const val TIMEOUT_WAIT_BOOT_SEC = 120
    const val MIN_HOST_BATTERY_PCT = 25

    const val ADB_SOCKET = "tcp:127.0.0.1:5038"
    const val ADB_DEVICE_MARKER = "device:j97"
    const val BOOT_COMPLETED_PROP = "sys.boot_completed"
    const val TOLERATED_NO_LINUX_CODE = 11

    const val DEFAULT_BOOTARGS =
        "androidboot.init_fatal_reboot_target=recovery binder.devices=binder,hwbinder,vndbinder " +
            "binder.impl=rust firmware_class.path=/vendor/firmware/ log_buf_len=4M loop.max_part=7 " +
            "printk.devkmsg=on rw androidboot.boot_devices=any androidboot.fstab_suffix=normal " +
            "androidboot.hardware=j97 androidboot.serialno=j97 androidboot.verifiedbootstate=orange " +
            "androidboot.selinux=permissive androidboot.mount_firmware=false " +
            "androidboot.mount_system=std_parts androidboot.mount_userdata=std_parts audit=0 panic=-1 " +
            "console=tty0 sysctl.kernel.modprobe=/vendor/bin/modprobe_kernel"

    const val KERNEL_FILENAME = "kernel.gz"
    const val RAMDISK_FILENAME = "ramdisk.cpio.gz"
    const val DTB_FILENAME = "dtb-j97.img"
    const val META_FILENAME = "meta.json"
    const val PAYLOAD_FILENAME = "payload.bin"

    const val BOOT_CACHE_DIR = "boot-cache"
    const val IBSS_DIR = "ibss"

    val IBSS_ASSET_NAMES = listOf("ibss.img4", "ibss.raw", "ibss.bin")
    val RESTORE_ASSET_NAMES = listOf("kernelcache", "restore", "m1n1.macho", "m1n1-restore", "linux")

    const val PROBE_INTERVAL_MS = 2000L
    const val USB_GUARD_READY_TIMEOUT_MS = 10_000L
    const val USB_GUARD_RESTORE_TIMEOUT_MS = 10_000L
    const val MAX_UI_LOG_LINES = 500
}
