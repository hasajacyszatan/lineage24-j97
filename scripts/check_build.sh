#!/usr/bin/env bash
# Sprawdza status AKTYWNEGO buildu LineageOS j97 na GCP VM.
# Auto-wykrywa najnowszy log i sesję tmux. Uruchamiany przez timery OpenCode.
set -uo pipefail

export PATH=/usr/local/bin:/usr/bin:/bin
export CLOUDSDK_CORE_DISABLE_PROMPTS=1

PROJECT="<PROJECT_ID>"
ZONE="<ZONE>"
VM="<BUILDER>"
BASE="/home/user/projekty/lineage24-j97"
LOGDIR="$BASE/diagnostics"
MONLOG="$LOGDIR/build-monitor.log"
STATUSFILE="$LOGDIR/build-status.txt"
BASELINE="$LOGDIR/.build-baseline"
mkdir -p "$LOGDIR"

REMOTE=$(cat <<'EOS'
LOG_DIR=/mnt/build/logs
echo "NOW=$(date -u +%FT%TZ)"
echo "SESSIONS=$(tmux ls 2>/dev/null | cut -d: -f1 | tr '\n' ',' )"
PROCS=$(pgrep -fc '[/]soong_ui|[/]siso |[/]ninja |[/]mka |[/]build_rom' 2>/dev/null); echo "PROCS=${PROCS:-0}"
LOG=$(ls -1t "$LOG_DIR"/*.log 2>/dev/null | head -n1)
echo "LOG=${LOG}"
if [ -n "$LOG" ]; then
  echo "LOGSIZE=$(stat -c %s "$LOG" 2>/dev/null)"
  echo "LOGMOD=$(stat -c %y "$LOG" 2>/dev/null)"
  echo "LOGAGE=$(( $(date +%s) - $(stat -c %Y "$LOG" 2>/dev/null) ))"
  echo "PROGRESS=$(grep -aE '^\[ *[0-9]+%' "$LOG" | tail -n1 | cut -c1-70)"
  echo "EXITLINE=$(grep -aoE '=== EXIT_CODE=[0-9]+ ===' "$LOG" | tail -n1)"
  F=$(grep -acE '#### failed to build some targets|ninja failed with:|^FAILED: ' "$LOG" 2>/dev/null); echo "FAILMARK=${F:-0}"
  O=$(grep -acE 'build completed successfully' "$LOG" 2>/dev/null); echo "OKMARK=${O:-0}"
  echo "TAIL=$(tail -n1 "$LOG" | cut -c1-90)"
else
  echo "LOG=none"
  echo "FAILMARK=0"
  echo "OKMARK=0"
fi
ZIP=$(ls -1t /mnt/build/lineage/out/target/product/j97/j97-normal-LineageOS-*.zip 2>/dev/null | head -n1)
if [ -n "$ZIP" ]; then
  echo "ZIP=$(basename "$ZIP")"
  echo "ZIPSIZE=$(stat -c %s "$ZIP" 2>/dev/null)"
  echo "ZIPMTIME=$(stat -c %y "$ZIP" 2>/dev/null)"
fi
echo "CCACHE=$(CCACHE_DIR=/mnt/build/ccache ccache -s 2>/dev/null | grep 'Cache size (GB)' | sed -E 's/.*GB\):[[:space:]]*([0-9.]+).*/\1/' | tail -n1)"
EOS
)

B64=$(printf '%s' "$REMOTE" | base64 -w0)
RESULT=$(timeout 120 gcloud compute ssh "$VM" --project="$PROJECT" --zone="$ZONE" --quiet \
  --ssh-flag="-o BatchMode=yes -o ConnectTimeout=15" \
  --command="echo $B64 | base64 -d | bash" 2>&1)
RC=$?

get() { printf '%s\n' "$RESULT" | sed -n "s/^$1=//p" | tail -n1; }

NOW=$(date '+%Y-%m-%d %H:%M:%S %Z')
NOWZ=$(get NOW)
SESSIONS=$(get SESSIONS)
PROCS=$(get PROCS)
LOG=$(get LOG)
PROGRESS=$(get PROGRESS)
EXITLINE=$(get EXITLINE)
FAILMARK=$(get FAILMARK)
OKMARK=$(get OKMARK)
LOGAGE=$(get LOGAGE)
LOGSIZE=$(get LOGSIZE)
LOGMOD=$(get LOGMOD)
TAIL=$(get TAIL)
ZIP=$(get ZIP)
ZIPSIZE=$(get ZIPSIZE)
ZIPMTIME=$(get ZIPMTIME)
CCACHE=$(get CCACHE)

if [ "$RC" -ne 0 ] || [ -z "$NOWZ" ]; then
  STATE="BLAD-POLACZENIA (rc=$RC)"
elif [ "${PROCS:-0}" -gt 0 ] 2>/dev/null; then
  STATE="TRWA"
elif [ -n "${SESSIONS:-}" ]; then
  STATE="TRWA (sesja: ${SESSIONS%,})"
elif [ -n "$EXITLINE" ]; then
  case "$EXITLINE" in
    *"EXIT_CODE=0"*) STATE="ZAKONCZONY OK (EXIT_CODE=0)" ;;
    *)                STATE="ZAKONCZONY BLEDEM ($EXITLINE)" ;;
  esac
elif [ "${OKMARK:-0}" -gt 0 ] 2>/dev/null && [ "${FAILMARK:-0}" -eq 0 ] 2>/dev/null; then
  STATE="ZAKONCZONY OK (brak EXIT_CODE)"
elif [ "${FAILMARK:-0}" -gt 0 ] 2>/dev/null; then
  STATE="ZAKONCZONY BLEDEM (log zawiera FAILED)"
elif [ "${LOG:-none}" = "none" ]; then
  STATE="BRAK LOGU"
else
  STATE="BRAK AKTYWNEGO BULDU"
fi

ZIPSIG="${ZIP}|${ZIPSIZE}|${ZIPMTIME}"
ART="/brak"
if [ -n "$ZIP" ]; then
  if [ -f "$BASELINE" ] && [ "$(cat "$BASELINE")" = "$ZIPSIG" ]; then
    ART="bez zmian"
  elif [ -f "$BASELINE" ]; then
    ART="NOWY artefakt!"
  else
    ART="(baza)"
    printf '%s' "$ZIPSIG" > "$BASELINE"
  fi
fi

REPORT=$(cat <<EOF
===================================================================
[$NOW] BUILD CHECK — j97
  VM:        $VM ($ZONE)
  Stan:      $STATE
  Log:       ${LOG:-?} (${LOGSIZE:-?} B, ost. zapis ${LOGAGE:-?} s temu)
  Postęp:    ${PROGRESS:-(brak)}
  Ostatnia:  ${TAIL:-(brak)}
  Artefakt:  ${ZIP:-brak} (${ZIPSIZE:-?} B) -> $ART
  Błędy:     ${FAILMARK:-?}   OK-marker: ${OKMARK:-?}   EXIT_CODE: ${EXITLINE:-brak}
  ccache:    ${CCACHE:-?}/40 GB
===================================================================
EOF
)

if [ "${BUILD_CHECK_NO_LOG:-0}" = "1" ]; then
  printf '%s\n' "$REPORT"
else
  printf '%s\n' "$REPORT" >> "$MONLOG"
  printf '%s\n' "$REPORT" > "$STATUSFILE"
  cat "$STATUSFILE"
fi
