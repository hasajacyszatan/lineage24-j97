#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

USES_DEVICE_APPLE_J97 := true

# Inherit from mainline/common
include device/mainline/common/BoardConfigMainlineCommon.mk

# A/B
AB_OTA_UPDATER := false

# Architecture (Apple A8 / T7000 - 4K page size)
TARGET_ARCH := arm64
TARGET_ARCH_VARIANT := armv8-a
TARGET_CPU_ABI := arm64-v8a
TARGET_CPU_ABI2 :=
TARGET_CPU_VARIANT := generic

# Boot parameters
# Keep boot_devices=any, audit=0, panic=-1 explicitly even when TARGET_INITIAL_BRINGUP := false
BOARD_KERNEL_CMDLINE := \
    $(MAINLINE_COMMON_ANDROIDBOOT_PARAMS) \
    $(MAINLINE_COMMON_KERNEL_PARAMS) \
    androidboot.boot_devices=any \
    androidboot.fstab_suffix=normal \
    androidboot.hardware=j97 \
    androidboot.serialno=j97 \
    androidboot.verifiedbootstate=orange \
    androidboot.selinux=permissive \
    androidboot.mount_firmware=false \
    androidboot.mount_system=std_parts \
    androidboot.mount_userdata=std_parts \
    audit=0 \
    panic=-1 \
    console=tty0

BOARD_KERNEL_CMDLINE_BOOT := \
    sysctl.kernel.modprobe=/vendor/bin/modprobe_kernel
BOARD_KERNEL_CMDLINE_BOOT_DEBUG := \
    $(BOARD_KERNEL_CMDLINE_BOOT)
BOARD_KERNEL_CMDLINE_RECOVERY :=

# Display (iPad mini 4: 2048x1536 @ 7.9" = 326 ppi)
TARGET_SCREEN_DENSITY := 320

# Filesystem
TARGET_USERIMAGES_SPARSE_EXT_DISABLED := true
TARGET_USERIMAGES_USE_F2FS := true
TARGET_USERIMAGES_USE_EXT4 := true

# Kernel (OrchardLinux/linux apple-4k)
BOARD_INCLUDE_DTB_IN_BOOTIMG := true
BOARD_KERNEL_IMAGE_NAME := Image.gz
TARGET_DTB_LIST_WILDCARD := t7000-j97.dtb apple/*
TARGET_KERNEL_SOURCE := kernel/apple/orchard
TARGET_KERNEL_CLANG_COMPILE := true

TARGET_KERNEL_CONFIG_EXT := \
    kernel/apple/orchard/arch/arm64/configs/orchard_apple4k_defconfig \
    kernel/mainline/configs/fragments/android-base-pre/common.config \
    kernel/mainline/configs/fragments/android-base-pre/arm64.config \
    kernel/configs/b/android-6.12/android-base.config \
    kernel/mainline/configs/fragments/android-base-conditional/CONFIG_ARM64-y.config \
    kernel/mainline/configs/fragments/common.config \
    kernel/mainline/configs/fragments/y/fbcon.config \
    kernel/mainline/configs/fragments/n/disable-clang-hardening-features.config \
    kernel/mainline/configs/fragments/n/disable-rust.config \
    kernel/mainline/configs/fragments/n/faster-build-time.config \
    $(DEVICE_PATH)/configs/kernel/j97.config

# Kernel modules (asp.ko is ANS1 block storage on T7000!)
BOARD_RECOVERY_RAMDISK_KERNEL_MODULES_LOAD := \
    $(strip $(shell cat $(DEVICE_PATH)/configs/modprobe/modules.include.basic))
BOARD_VENDOR_RAMDISK_KERNEL_MODULES_LOAD := \
    $(strip $(shell cat $(DEVICE_PATH)/configs/modprobe/modules.include.basic))
BOARD_VENDOR_KERNEL_MODULES_LOAD :=
BOOT_KERNEL_MODULES := \
    $(strip $(shell cat $(DEVICE_PATH)/configs/modprobe/modules.include.basic))
RECOVERY_KERNEL_MODULES := \
    $(strip $(shell cat $(DEVICE_PATH)/configs/modprobe/modules.include.basic))
TARGET_AUTO_COLLECT_KERNEL_MODULE_DEPS := true

# Partitions (normal GPT scheme alongside shrunk APFS)
BOARD_FLASH_BLOCK_SIZE := 4096
BOARD_USES_METADATA_PARTITION := true
TARGET_COPY_OUT_VENDOR := vendor

BOARD_SYSTEMIMAGE_EXTFS_INODE_COUNT := -1
BOARD_SYSTEMIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_SYSTEMIMAGE_PARTITION_RESERVED_SIZE := 67108864
BOARD_VENDORIMAGE_EXTFS_INODE_COUNT := -1
BOARD_VENDORIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_VENDORIMAGE_PARTITION_RESERVED_SIZE := 67108864

# Platform
TARGET_BOARD_PLATFORM := j97

# Build Orchard Mesa's A8 PVR Vulkan driver and the software DRI backend
# required by minigbm's Mesa GBM allocator.
BOARD_MESA3D_VULKAN_DRIVERS := imagination
BOARD_MESA3D_GALLIUM_DRIVERS := softpipe
BOARD_MESA3D_GALLIUM_DRIVERS += zink

# Properties
TARGET_VENDOR_PROP += \
    device/mainline/generic/configs/properties/vendor_bluetooth_profiles.prop

# Recovery
TARGET_RECOVERY_DENSITY := xhdpi
TARGET_RECOVERY_FSTAB := $(DEVICE_PATH)/configs/fstab/fstab.normal
