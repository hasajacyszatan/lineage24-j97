#!/usr/bin/env bash
set -euo pipefail
SESSION="$1"
SCRIPT="$2"
LOG="$3"

tmux kill-session -t "$SESSION" 2>/dev/null || true
tmux new-session -d -s "$SESSION" "bash -lc 'bash \"$SCRIPT\" 2>&1 | tee \"$LOG\"; echo \"=== EXIT_CODE=\$? ===\" >> \"$LOG\"'"
echo "Started tmux session '$SESSION' logging to $LOG"
