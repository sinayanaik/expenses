#!/usr/bin/env bash
# check-apk.sh <apk> <release|trial> <build number>
# Refuses an APK that phones would not accept as an update, and writes its details to <apk>.info.
set -euo pipefail
apk=$1 channel=$2 number=$3
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
fail() { echo "::error::$1" >&2; exit 1; }
# Google shows and expects fingerprints as AA:BB:…
sha256() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1 | tr a-f A-F | sed 's/../&:/g; s/:$//'; }

badging=$("$tools/aapt2" dump badging "$apk")
id=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$badging")
code=$(sed -n "s/^package:.*versionCode='\([^']*\)'.*/\1/p" <<<"$badging")
version=$(sed -n "s/^package:.*versionName='\([^']*\)'.*/\1/p" <<<"$badging")
print=$(sha256 "$apk")

want=io.github.sinayanaik.expenses
[ "$channel" = trial ] && want=$want.trial
[ "$id" = "$want" ] || fail "App id is $id, expected $want"
[ "$code" = "$number" ] || fail "Version code is $code, expected $number"
[ -n "$print" ] || fail "The APK is not signed"
grep -q "^application-label:'Expenses'$" <<<"$badging" || fail "The app is not called Expenses"
grep -q '^application-debuggable' <<<"$badging" && fail "This is a debug build"

if [ "$channel" = trial ]; then
  key=$(keytool -list -v -keystore android/app/trial-key.p12 -storepass public-trial-key 2>/dev/null | sed -n 's/.*SHA256: //p' | head -1)
  [ "$print" = "$key" ] || fail "Not signed with android/app/trial-key.p12, so it would not install over the last version"
fi
if [ "$channel" = release ]; then
  certs=$("$tools/apksigner" verify --print-certs "$apk")
  grep -qE 'CN=Android Debug|CN=Expenses trial' <<<"$certs" && fail "Signed with a public key, not the permanent key"
  # A different key than the last release means nobody can update, so the secret was changed by mistake.
  # The trial app's key does not count: it is another app.
  if curl -sSfL "https://github.com/$REPO/releases/latest/download/expenses.apk" -o last.apk 2>/dev/null; then
    last=$("$tools/aapt2" dump badging last.apk)
    if grep -q "^package: name='$id'" <<<"$last" && [ "$(sha256 last.apk)" != "$print" ]; then fail "Signed with a different key than the last release"; fi
    rm -f last.apk
  fi
fi

cat > "$apk.info" <<EOF
version=$version
app_id=$id
sha256=$print
EOF
echo "Version $version, app id \`$id\`, signing certificate SHA-256 \`$print\`"
