#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

ifeq ($(USES_DEVICE_APPLE_J97),true)

MAKE_M1N1_BLOBS_SH_PATH := $(DEVICE_PATH)/configs/scripts/make-m1n1-blobs.sh
INSTALLED_MAKE_M1N1_BLOBS_SH_TARGET := $(PRODUCT_OUT)/make-m1n1-blobs.sh
$(INSTALLED_MAKE_M1N1_BLOBS_SH_TARGET): $(MAKE_M1N1_BLOBS_SH_PATH)
	$(transform-prebuilt-to-target)

LOCAL_INCLUDE_IN_PRODUCT_OUT += \
    dtb.img \
    kernel \
    m1n1-vars-boot.txt \
    m1n1-vars-recovery.txt \
    make-m1n1-blobs.sh \
    ramdisk.img \
    ramdisk-recovery.img \
    system.img \
    vendor.img

ifneq ($(INSTALLED_M1N1_TARGET),)
LOCAL_INCLUDE_IN_PRODUCT_OUT += \
    m1n1.bin \
    m1n1-boot.bin \
    m1n1-recovery.bin
endif

INSTALLED_J97_TARGET := $(PRODUCT_OUT)/j97-normal-LineageOS-$(LINEAGE_VERSION).zip
INSTALLED_J97_TARGET_DEPS_PRODUCT_OUT := $(addprefix $(PRODUCT_OUT)/,$(LOCAL_INCLUDE_IN_PRODUCT_OUT))
LOCAL_SOONG_ZIP_EXEC := $(HOST_OUT_EXECUTABLES)/soong_zip

$(INSTALLED_J97_TARGET): $(INSTALLED_J97_TARGET_DEPS_PRODUCT_OUT) $(LOCAL_SOONG_ZIP_EXEC)
	$(call pretty,"iPad mini 4 (j97) output package: $@")
	$(LOCAL_SOONG_ZIP_EXEC) -o $@ -C $(PRODUCT_OUT) $(foreach f,$(INSTALLED_J97_TARGET_DEPS_PRODUCT_OUT), -f $(f))

.PHONY: j97 j97-deps
j97: $(INSTALLED_J97_TARGET)
j97-deps: $(INSTALLED_J97_TARGET_DEPS_PRODUCT_OUT)

endif # USES_DEVICE_APPLE_J97
