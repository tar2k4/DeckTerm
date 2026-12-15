#!/usr/bin/env bash
# One-time: create a release keystore and upload it to this repo's GitHub secrets,
# so every release APK is signed with the same key (updates install over old versions).
# Needs: keytool (JDK), openssl, and the GitHub CLI logged in (`gh auth login`) inside the repo.
set -euo pipefail

for c in keytool openssl gh; do
  command -v "$c" >/dev/null || { echo "missing: $c"; exit 1; }
done

ALIAS=deckterm
PASS=$(openssl rand -hex 16)
OUT="${HOME}/deckterm-release"
mkdir -p "$OUT"
KS="$OUT/release.jks"

if [[ -e "$KS" ]]; then echo "$KS already exists - refusing to overwrite"; exit 1; fi

keytool -genkeypair -keystore "$KS" -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$PASS" -keypass "$PASS" -dname "CN=DeckTerm"

base64 -w0 "$KS" | gh secret set KEYSTORE_B64
printf %s "$PASS" | gh secret set KS_PASS
printf %s "$ALIAS" | gh secret set KEY_ALIAS
printf %s "$PASS" > "$OUT/password.txt"

echo
echo "Secrets set: KEYSTORE_B64, KS_PASS, KEY_ALIAS"
echo "BACK UP $OUT (keystore + password). If you lose it, users must uninstall to update."
