#!/usr/bin/env bash
# Detached runner used by tmux. Keeps stdout/stderr in one log and records
# the exit status so a failed build does not look like a vanished session.
set -o pipefail

LOG=/mnt/build/logs/focused-wsi.log
mkdir -p "$(dirname "$LOG")"

{
    echo "=== focused build started $(date -Is) ==="
    bash /mnt/build/scripts/focused_build.sh
} 2>&1 | tee "$LOG"
rc=${PIPESTATUS[0]}
echo "EXIT=$rc" | tee -a "$LOG"
exit "$rc"
