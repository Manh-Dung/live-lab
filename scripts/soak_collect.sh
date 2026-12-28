#!/usr/bin/env bash
# Periodically collects battery, temperature, Thermal API, and RAM PSS metrics for com.livelab.app.
# Never writes serial, IP, SSID, or tokens to CSV.
# Usage: ./scripts/soak_collect.sh [interval_sec=30] [samples=60] [output.csv]

set -euo pipefail

INTERVAL_SEC="${1:-30}"
SAMPLES="${2:-60}"
OUT_FILE="${3:-soak_$(date +%Y%m%d_%H%M%S).csv}"
PKG="com.livelab.app"

echo "timestamp,thermal_status,battery_pct,temp_c,pss_kb" > "$OUT_FILE"
echo "Collecting $SAMPLES samples every ${INTERVAL_SEC}s -> $OUT_FILE"

for ((i = 1; i <= SAMPLES; i++)); do
  TS="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  THERMAL="$(box-adb device shell dumpsys thermalservice 2>/dev/null | awk '/Thermal Status:/{print $3; exit}' | tr -d '\r')"
  BAT_RAW="$(box-adb device shell dumpsys battery 2>/dev/null | tr -d '\r')"
  BAT_PCT="$(printf '%s\n' "$BAT_RAW" | awk '/level:/{print $2; exit}')"
  TEMP_TENTHS="$(printf '%s\n' "$BAT_RAW" | awk '/temperature:/{print $2; exit}')"
  TEMP_C="$(awk -v t="${TEMP_TENTHS:-0}" 'BEGIN{printf "%.1f", t/10.0}')"
  PSS_KB="$(box-adb device shell dumpsys meminfo "$PKG" 2>/dev/null | awk '/TOTAL PSS:/{print $3; exit}' | tr -d '\r')"

  echo "${TS},${THERMAL:-na},${BAT_PCT:-na},${TEMP_C:-na},${PSS_KB:-na}" >> "$OUT_FILE"
  printf "[%d/%d] %s thermal=%s bat=%s%% temp=%sC pss=%sKB\n" "$i" "$SAMPLES" "$TS" "${THERMAL:-na}" "${BAT_PCT:-na}" "${TEMP_C:-na}" "${PSS_KB:-na}"

  if ((i < SAMPLES)); then
    sleep "$INTERVAL_SEC"
  fi
done

echo "Done -> $OUT_FILE"
