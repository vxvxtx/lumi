#!/bin/bash
# Підписує APK новим ключем і додає історію: старий ключ -> новий.
# LUMI_SIGNING = base64 від tar із файлами new.p12, pass, old.jks
set -euo pipefail
IN=$1; OUT=$2
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
echo "$LUMI_SIGNING" | base64 -d | tar -x -C "$W"
S=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner
OLD="--ks $W/old.jks --ks-key-alias lumi --ks-pass pass:lumi-app --key-pass pass:lumi-app"
NEW="--ks $W/new.p12 --ks-type PKCS12 --ks-key-alias lumi --ks-pass file:$W/pass"
"$S" rotate --out "$W/lineage" --old-signer $OLD --new-signer $NEW
cp "$IN" "$OUT"
"$S" sign --lineage "$W/lineage" --rotation-min-sdk-version 28 $OLD --next-signer $NEW "$OUT"
rm -f "$OUT.idsig"
"$S" verify --print-certs "$OUT"
