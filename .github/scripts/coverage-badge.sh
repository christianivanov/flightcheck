#!/usr/bin/env bash
# Writes a shields.io endpoint badge with the line coverage of every module's JaCoCo report.
#
#   coverage-badge.sh <output.json> <jacoco.csv>...
#
# Each module's tests only count towards that module, so this is a lower bound: code that tests in
# other modules also run is not credited twice.
set -euo pipefail

output=$1
shift

# JaCoCo CSV columns 8 and 9: LINE_MISSED, LINE_COVERED.
percent=$(awk -F, 'FNR > 1 { missed += $8; covered += $9 }
                   END { printf "%d", 100 * covered / (missed + covered) }' "$@")

if   (( percent >= 90 )); then color=brightgreen
elif (( percent >= 80 )); then color=green
elif (( percent >= 70 )); then color=yellowgreen
elif (( percent >= 60 )); then color=yellow
else                           color=orange
fi

printf '{"schemaVersion": 1, "label": "coverage", "message": "%s%%", "color": "%s"}\n' \
    "$percent" "$color" > "$output"
echo "Line coverage: $percent %"
