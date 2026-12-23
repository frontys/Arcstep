#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
compiler="${KOTLINC:-kotlinc}"
src=lawnchair/src/app/lawnchair/arcstep
for test in GeometryTest AnimatedTapTest WheelBackupTest WheelCloseGateTest; do
  "$compiler" "$src/ArcGeometry.kt" "$src/WheelBackup.kt" "$src/WheelCloseGate.kt" \
    "arcstep-tests/$test.kt" -include-runtime -d "$tmp/$test.jar"
  java -jar "$tmp/$test.jar"
done
