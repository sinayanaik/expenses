#!/usr/bin/env bash
# sign-apk.sh <unsigned.apk> <signed.apk>, with KEYSTORE (base64) and PASSWORD in the environment
set -euo pipefail
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
(umask 077; printf '%s' "$KEYSTORE" | base64 -d > "$work/key.p12")
"$tools/zipalign" -f -P 16 4 "$1" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$work/key.p12" --ks-type PKCS12 --ks-key-alias expenses --ks-pass env:PASSWORD --out "$2" "$work/aligned.apk"
rm -f "$2.idsig"
