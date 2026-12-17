#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

# Inherit from those products. Most specific first.
$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit_only.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/full_base.mk)

# Inherit some common Lineage stuff.
$(call inherit-product, vendor/lineage/config/common_mini_tablet_wifionly.mk)

# Inherit from device (4K page size on Apple A8 / T7000)
TARGET_BOOTS_16K := false
$(call inherit-product, device/apple/j97/device.mk)

PRODUCT_NAME := lineage_j97
PRODUCT_DEVICE := j97
PRODUCT_BRAND := Apple
PRODUCT_MANUFACTURER := Apple
PRODUCT_MODEL := iPad mini 4 (Cellular)
PRODUCT_CHARACTERISTICS := tablet
