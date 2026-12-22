#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

DEVICE_PATH := device/apple/j97

# Graphics: Orchard Mesa's source-built PVR Vulkan HAL, ANGLE for GLES, Mesa GBM.
# Keep the framebuffer composer while the panel remains on simpledrm.
TARGET_INITIAL_BRINGUP := false
TARGET_ENABLE_EARLY_ADBD := true
TARGET_GRAPHICS := mesa
TARGET_GRAPHICS_EGL := angle
TARGET_GRAPHICS_VULKAN := mesa
TARGET_GRAPHICS_ALLOCATOR_HAL := minigbm-upstream
TARGET_MINIGBM_PLATFORM := gbm_mesa
TARGET_GRAPHICS_COMPOSER_HAL := drmfb-composer
TARGET_MEDIA_C2_HAL := v4l2_codec2
TARGET_V4L2_CODEC2_USE_EXAMPLE_CONFIGURATION := false
PRODUCT_VENDOR_PROPERTIES += \
    ro.hardware.vulkan=imagination \
    ro.vendor.v4l2_codec2.decoder.supported.h264=1 \
    ro.vendor.v4l2_codec2.decode_concurrent_instances=4 \
    debug.stagefright.c2-poolmask=0xf50000 \
    vendor.hwc.drmfb.bgra_client_target=1 \
    vendor.hwc.drmfb.device_composition=1

PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/configs/media/media_codecs_c2.xml:$(TARGET_COPY_OUT_VENDOR)/etc/media_codecs_c2.xml

# Dalvik heap (2 GB RAM) - inherit before overrides so j97 tuning wins
$(call inherit-product, frameworks/native/build/phone-xhdpi-2048-dalvik-heap.mk)

# RenderEngine: SkiaVK on Orchard Mesa (BGRA_8888 client target for direct scanout).
# Blur disabled: expensive on this 2-core GPU and drmfb compositor has no blur path.
PRODUCT_PROPERTY_OVERRIDES += \
    debug.renderengine.backend=skiavkthreaded \
    ro.surface_flinger.supports_background_blur=false \
    ro.surface_flinger.max_frame_buffer_acquired_buffers=3 \
    ro.hwui.texture_cache_size=36 \
    ro.hwui.layer_cache_size=24 \
    ro.egl.blobcache.multifile=true \
    ro.egl.blobcache.multifile_limit=134217728 \
    ro.egl.blobcache.multifile_entry_limit=1048576 \
    ro.config.force_multi_window=true \
    persist.sysui.disableBlur=true \
    dalvik.vm.heapstartsize=16m \
    dalvik.vm.heapminfree=4m \
    dalvik.vm.heapmaxfree=16m \
    dalvik.vm.heaptargetutilization=0.6 \
    pm.dexopt.first-boot=speed-profile \
    pm.dexopt.boot-after-ota=speed-profile

# Inherit from mainline/common
$(call inherit-product, device/mainline/common/mainline_common.mk)

# APEX
OVERRIDE_PRODUCT_COMPRESSED_APEX := false

# Bootanimation
TARGET_SCREEN_WIDTH := 300
TARGET_SCREEN_HEIGHT := 300

# Low-RAM optimizations for 2 GB RAM iPad mini 4
PRODUCT_PROPERTY_OVERRIDES += \
    ro.config.low_ram=true \
    ro.lmk.kill_heaviest_task=true

# Debugging
TARGET_ENABLE_FBKEYBOARD := true

# Health
TARGET_HEALTH_HAL := default-aidl

# Init
PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/configs/fstab/fstab.normal:$(TARGET_COPY_OUT_VENDOR)/etc/fstab.normal \
    $(DEVICE_PATH)/configs/fstab/fstab.zram:$(TARGET_COPY_OUT_VENDOR)/etc/fstab.zram \
    $(DEVICE_PATH)/configs/init/init.j97.rc:$(TARGET_COPY_OUT_VENDOR)/etc/init/hw/init.j97.rc \
    $(DEVICE_PATH)/configs/init/touch-watchdog.sh:$(TARGET_COPY_OUT_VENDOR)/bin/touch-watchdog.sh \
    $(DEVICE_PATH)/configs/init/ueventd.j97.rc:$(TARGET_COPY_OUT_RECOVERY)/root/vendor/etc/ueventd.rc \
    $(DEVICE_PATH)/configs/init/ueventd.j97.rc:$(TARGET_COPY_OUT_VENDOR)/etc/ueventd.j97.rc

PRODUCT_PACKAGES += \
    use_memfd.rc

$(call soong_config_set_bool,generic_init,enabled,true)
$(call soong_config_set,libinit,vendor_init_lib,//$(DEVICE_PATH):init_j97)
$(call soong_config_set,mainline_common_libinit,set_properties_from,devicetree)

# Images
PRODUCT_BUILD_BOOT_IMAGE := true
PRODUCT_BUILD_DEBUG_BOOT_IMAGE := true
PRODUCT_BUILD_RAMDISK_IMAGE := true
PRODUCT_BUILD_RECOVERY_IMAGE := true
PRODUCT_USE_DYNAMIC_PARTITION_SIZE := true

# Kernel
PRODUCT_OTA_ENFORCE_VINTF_KERNEL_REQUIREMENTS := false

# Kernel modules
PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/configs/modprobe/modules.blocklist:$(TARGET_COPY_OUT_RECOVERY)/root/lib/modules/modules.blocklist \
    $(DEVICE_PATH)/configs/modprobe/modules.blocklist:$(TARGET_COPY_OUT_VENDOR)/lib/modules/modules.blocklist

PRODUCT_PACKAGES += \
    modules.load.normal \
    modules.load.normal.recovery \
    modprobe_kernel

# Overlays
DEVICE_PACKAGE_OVERLAYS += \
    $(DEVICE_PATH)/overlays/overlay

PRODUCT_PACKAGES += \
    MainlineGenericWifiOverlay

# Page size
PRODUCT_CHECK_PREBUILT_MAX_PAGE_SIZE := true

# Permissions
PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.touchscreen.multitouch.jazzhand.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.touchscreen.multitouch.jazzhand.xml \
    frameworks/native/data/etc/android.hardware.wifi.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.wifi.xml \
    frameworks/native/data/etc/tablet_core_hardware.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/tablet_core_hardware.xml

# Ramdisk
PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/configs/fstab/fstab.normal:$(TARGET_COPY_OUT_RAMDISK)/fstab.normal \
    $(DEVICE_PATH)/prebuilts/firmware/apple/j96-fwstart.z2fw:$(TARGET_COPY_OUT_RAMDISK)/vendor/firmware/apple/j96-fwstart.z2fw \
    $(DEVICE_PATH)/prebuilts/firmware/apple/t7000-smartio.bin:$(TARGET_COPY_OUT_RAMDISK)/vendor/firmware/apple/t7000-smartio.bin \
    $(DEVICE_PATH)/prebuilts/firmware/apple/gfx-t7000.bin:$(TARGET_COPY_OUT_VENDOR)/firmware/apple/gfx-t7000.bin \
    $(DEVICE_PATH)/prebuilts/firmware/apple/gfx-t7000-border.bin:$(TARGET_COPY_OUT_VENDOR)/firmware/apple/gfx-t7000-border.bin \
    $(DEVICE_PATH)/prebuilts/firmware/apple/j96-oscar.bin:$(TARGET_COPY_OUT_VENDOR)/firmware/apple/j96-oscar.bin \
    $(DEVICE_PATH)/prebuilts/firmware/apple/vxd-fsa.bin:$(TARGET_COPY_OUT_VENDOR)/firmware/apple/vxd-fsa.bin

# Recovery
PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/configs/init/init.recovery.j97.rc:$(TARGET_COPY_OUT_RECOVERY)/root/init.recovery.j97.rc

# Shipping API level
TARGET_FOLLOWS_LATEST_SHIPPING_API_LEVEL := true

# Soong namespaces
PRODUCT_SOONG_NAMESPACES += \
    $(DEVICE_PATH) \
    device/mainline/generic \
    kernel/mainline/configs

# VINTF
TARGET_FOLLOWS_LATEST_VINTF_TARGET_LEVEL := true
