#!/usr/bin/env bash
# Makes the app's permanent signing key and prints what to paste into GitHub. Run it once, on your own computer:
#   bash make-key.sh
# It needs Java (any version). Without Java, run it in Google Cloud Shell: https://shell.cloud.google.com
set -euo pipefail
command -v keytool >/dev/null || { echo "keytool is missing: install Java first (https://adoptium.net), or use Google Cloud Shell."; exit 1; }
dir=${1:-expenses-key}
[ -e "$dir" ] && { echo "$dir already exists. The key is made only once: use the one in there."; exit 1; }

umask 077
mkdir -p "$dir"
password=$(LC_ALL=C tr -dc 'A-Za-z0-9' < <(head -c 4096 /dev/urandom) | cut -c1-32)
KEY_PASSWORD=$password keytool -genkeypair -keystore "$dir/expenses.p12" -storetype PKCS12 -storepass:env KEY_PASSWORD \
  -alias expenses -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Expenses" 2>/dev/null
base64 < "$dir/expenses.p12" | tr -d '\n' > "$dir/ANDROID_KEYSTORE_BASE64.txt"
printf '%s' "$password" > "$dir/ANDROID_KEYSTORE_PASSWORD.txt"
print=$(KEY_PASSWORD=$password keytool -list -v -keystore "$dir/expenses.p12" -storepass:env KEY_PASSWORD 2>/dev/null | sed -n 's/.*SHA256: //p' | head -1)
printf '%s\n' "$print" > "$dir/fingerprint-sha256.txt"

cat <<EOF
Done. The folder "$dir" now holds your key.

1. In the GitHub repository: Settings -> Secrets and variables -> Actions -> New repository secret. Add two:
     ANDROID_KEYSTORE_BASE64     the text in $dir/ANDROID_KEYSTORE_BASE64.txt
     ANDROID_KEYSTORE_PASSWORD   the text in $dir/ANDROID_KEYSTORE_PASSWORD.txt

2. Keep a copy of the whole folder somewhere private, such as a password manager.
   Without it the app can never be updated again. Never put it in the repository.

3. For Google's developer verification, the certificate's SHA-256 fingerprint is:
     $print
EOF
