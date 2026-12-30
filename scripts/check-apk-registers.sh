#!/usr/bin/env bash
# Fails when a function of the app needs almost 256 registers or more in the APK.
#
# Past 256, the bytecode of a very large function can come out in a form that Android refuses to load (VerifyError), and
# the app closes as soon as it is opened. That was version 1.75. Unit tests run on the JVM and cannot see it.
# What helps: move parts of the function, such as its dialogs, to functions of their own.
#
# Usage: ANDROID_HOME=<sdk> scripts/check-apk-registers.sh <apk>
set -euo pipefail

apk=$1
limit=240
dexdump="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -n1)dexdump"
dir=$(mktemp -d)
unzip -qo "$apk" 'classes*.dex' -d "$dir"

counts="$dir/counts.txt"
for dex in "$dir"/classes*.dex; do
  "$dexdump" -d "$dex" | awk '/Class descriptor/ { c = $4 } /^ +name +:/ { n = $3 } /registers +:/ && c ~ /com\/example\// { print $3, c, n }'
done | sort -rn > "$counts"

# An empty list would mean that the output of dexdump changed, not that all is well.
[ -s "$counts" ] || { echo "Could not read the functions of $apk"; exit 1; }
echo "Registers of the largest functions (at most $limit):"
head -n 3 "$counts"
if [ "$(awk 'NR == 1 { print $1 }' "$counts")" -gt "$limit" ]; then
  echo "::error::A function is too large for Android and could stop the app from opening. Split it: see scripts/check-apk-registers.sh"
  exit 1
fi
