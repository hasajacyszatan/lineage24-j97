#!/bin/sh -e
cat m1n1.bin m1n1-vars-boot.txt dtb.img kernel ramdisk.img > m1n1-boot.bin
cat m1n1.bin m1n1-vars-recovery.txt dtb.img kernel ramdisk-recovery.img > m1n1-recovery.bin
