#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

ifeq ($(USES_DEVICE_APPLE_J97),true)

M1N1_BIN_PATH := $(DEVICE_PATH)/prebuilts/m1n1.bin

ifeq ($(wildcard $(M1N1_BIN_PATH)),)
$(warning $(M1N1_BIN_PATH) is missing)
else

INSTALLED_M1N1_TARGET := $(PRODUCT_OUT)/m1n1.bin
$(INSTALLED_M1N1_TARGET): $(M1N1_BIN_PATH)
	$(transform-prebuilt-to-target)

define define-m1n1-blob
INSTALLED_M1N1_$(call to-upper,$(1))_TARGET := $(PRODUCT_OUT)/m1n1-$(1).bin
INSTALLED_M1N1_$(call to-upper,$(1))_TARGET_DEPS := \
	$$(INSTALLED_M1N1_TARGET) \
	$$(INSTALLED_M1N1_VARS_$(call to-upper,$(1))_TXT_TARGET) \
	$$(INSTALLED_DTBIMAGE_TARGET) \
	$$(PRODUCT_OUT)/kernel \
	$$(PRODUCT_OUT)/$(2)

$$(INSTALLED_M1N1_$(call to-upper,$(1))_TARGET): $$(INSTALLED_M1N1_$(call to-upper,$(1))_TARGET_DEPS)
	cat $$(INSTALLED_M1N1_$(call to-upper,$(1))_TARGET_DEPS) > $$@

.PHONY: m1n1-$(1)
m1n1-$(1): $$(INSTALLED_M1N1_$(call to-upper,$(1))_TARGET)
endef

$(eval $(call define-m1n1-blob,boot,ramdisk.img))
$(eval $(call define-m1n1-blob,boot_debug,ramdisk-debug.img))
$(eval $(call define-m1n1-blob,recovery,ramdisk-recovery.img))

endif # M1N1_BIN_PATH

endif # USES_DEVICE_APPLE_J97
