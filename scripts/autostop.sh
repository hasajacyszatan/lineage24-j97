#!/usr/bin/env bash
#
# Stop the j97 build VM when it has been idle for a while.
#
# The instance is the expensive part of this project (n2d-standard-8 plus the
# persistent disk), so it should not sit around running when nothing is being
# built or debugged. A systemd timer runs this check every few minutes; the
# instance is powered off (GCP turns that into TERMINATED) once nothing has
# touched it for IDLE_SECONDS.
#
# "Activity" means any of:
#   * an established SSH connection (gcloud compute ssh, plain ssh, IAP tunnel),
#   * a running build or long build-related tool (ninja/soong/kati/repo/ccache/...),
#   * a non-trivial CPU load (covers compiles that spawn short-lived processes).
#
# /mnt/build (sources, ccache, patches, out-j97) survives the stop. /mnt/scratch
# (out bind mount, Mesa host tools, swap) is recreated by j97-scratch.service on
# the next start, so a stop only costs the incremental build state.
#
set -u

STATE_DIR=/var/lib/j97-autostop
STAMP="$STATE_DIR/last-activity"
IDLE_SECONDS=${IDLE_SECONDS:-3600}

mkdir -p "$STATE_DIR"

activity=""

# A live SSH session counts even if the user is only reading a log in tmux.
if ss -Htn state established '( sport = :22 )' 2>/dev/null | grep -q .; then
    activity="ssh session"
fi

# Builds keep running after the shell that started them has gone away.
if [ -z "$activity" ] &&
   pgrep -f 'ninja|soong_ui|soong_build|kati|ckati|repo sync|mka\b|ccache|build_rom\.sh|build_orchard_mesa_host_tools\.sh' \
       >/dev/null 2>&1; then
    activity="build process"
fi

# Small builds (single module) can leave the load average near zero between
# polls, but a full build is always visible here.
if [ -z "$activity" ] && awk '{ exit !($1 >= 1.0) }' /proc/loadavg; then
    activity="cpu load $(cut -d' ' -f1 /proc/loadavg)"
fi

now=$(date +%s)

if [ -n "$activity" ]; then
    printf '%s\n' "$now" >"$STAMP"
    exit 0
fi

if [ ! -s "$STAMP" ]; then
    printf '%s\n' "$now" >"$STAMP"
    exit 0
fi

last=$(cat "$STAMP")
idle=$((now - last))
if [ "$idle" -lt "$IDLE_SECONDS" ]; then
    exit 0
fi

logger -t j97-autostop \
    "no activity for ${idle}s (limit ${IDLE_SECONDS}s), stopping the instance"
sync
# GCP converts a guest poweroff into a TERMINATED instance; local SSD scratch
# content is discarded, which j97-scratch.service rebuilds on the next start.
systemctl poweroff
