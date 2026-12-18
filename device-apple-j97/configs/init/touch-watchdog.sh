#!/system/bin/sh
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#
# Touch watchdog for iPad mini 4 (j97 / j71t):
# - arms the kernel watchdog after unlock so a controller that is dead after
#   unlock is restarted when no touch report arrives within 10 s;
# - unbinds/rebinds the SPI driver if the touch input node disappears.

export PATH=/system/bin:/system/xbin:/vendor/bin

Z2_DEV=/sys/bus/spi/devices/spi0.0
Z2_DRV=/sys/bus/spi/drivers/apple-z2
WATCHDOG=$Z2_DEV/watchdog
DPMS=/sys/class/drm/card0-Unknown-1/dpms
EVENT_GLOB=/sys/class/input/event*

log_msg() {
    log -t touch-watchdog "$*" 2>/dev/null
}

find_touch_event() {
    for dir in $EVENT_GLOB; do
        [ -r "$dir/device/name" ] || continue
        case "$(cat "$dir/device/name" 2>/dev/null)" in
        "iPad5,1 Touchscreen")
            echo "/dev/$(basename "$dir")"
            return 0
            ;;
        esac
    done
    return 1
}

screen_on() {
    [ -r "$DPMS" ] || return 1
    [ "$(cat "$DPMS" 2>/dev/null)" = "On" ]
}

unlocked() {
    dumpsys window policy 2>/dev/null | grep -q 'showing=false'
}

disarm() {
    [ -w "$WATCHDOG" ] && echo 0 > "$WATCHDOG" 2>/dev/null
    last_unlocked=0
}

last_unlocked=0
missing_ticks=0

while true; do
    event=$(find_touch_event 2>/dev/null)
    if [ -z "$event" ] || [ ! -c "$event" ]; then
        missing_ticks=$((missing_ticks + 1))
        if [ "$missing_ticks" -ge 5 ]; then
            missing_ticks=0
            log_msg "touch input node missing; rebinding touch driver"
            echo 0 > "$WATCHDOG" 2>/dev/null
            if [ -e "$Z2_DEV/driver" ]; then
                echo spi0.0 > "$Z2_DRV/unbind" 2>/dev/null
                sleep 1
            fi
            echo spi0.0 > "$Z2_DRV/bind" 2>/dev/null
            sleep 3
            last_unlocked=0
        fi
        sleep 1
        continue
    fi
    missing_ticks=0

    if screen_on; then
        if unlocked; then
            if [ "$last_unlocked" -eq 0 ]; then
                if [ -w "$WATCHDOG" ]; then
                    echo 1 > "$WATCHDOG" 2>/dev/null
                    last_unlocked=1
                    log_msg "armed after unlock"
                fi
            fi
        else
            disarm
        fi
    else
        disarm
    fi
    sleep 1
done
