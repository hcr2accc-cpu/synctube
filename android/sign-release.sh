#!/usr/bin/env bash
# Run from android/ after assembleRelease. The private key is never passed to Gradle.
set -euo pipefail
umask 077
: "${SYNCTUBE_ANDROID_KEYSTORE:?Missing release keystore}"
: "${SYNCTUBE_ANDROID_PASSWORD:?Missing release password}"
: "${ANDROID_HOME:?Missing Android SDK}"
signer=$(find "$ANDROID_HOME/build-tools" -name apksigner -type f | sort -V | tail -n 1)
test -x "$signer"
key=$(mktemp)
trap 'rm -f "$key"' EXIT
printf '%s' "$SYNCTUBE_ANDROID_KEYSTORE" | base64 --decode > "$key"
unset SYNCTUBE_ANDROID_KEYSTORE
"$signer" sign --ks "$key" --ks-key-alias synctube --ks-pass env:SYNCTUBE_ANDROID_PASSWORD \
    --out synctube.apk app/build/outputs/apk/release/app-release-unsigned.apk
unset SYNCTUBE_ANDROID_PASSWORD
# Pin the public certificate so a replacement secret cannot silently break updates.
expected=539cffff870cd932575875e00046e46148f3590da8c161f0ec306cce385bc5e1
certs=$("$signer" verify --print-certs synctube.apk)
grep -Fx "Signer #1 certificate SHA-256 digest: $expected" <<< "$certs"
