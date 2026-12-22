#!/usr/bin/env bash
# Publishes ./expenses.apk: a numbered release from main, the branch's preview from any other branch.
set -euo pipefail
. "$(dirname "$0")/preview-tag.sh"
info() { sed -n "s/^$1=//p" expenses.apk.info; }

notes="Version $(info version), built from commit $GITHUB_SHA.

App id: \`$(info app_id)\`
Signing certificate SHA-256: \`$(info sha256)\`"
[ "$CHANNEL" = trial ] && notes="$notes

Installs over an older version and keeps what you saved. Only versions up to 0.1.16 must be uninstalled first.
Its signing key is public, so install it only from this repository."

if [ "$BRANCH" = "$MAIN" ]; then
  # A full release, not a pre-release, also for the trial app: /releases/latest/ skips pre-releases
  [ "$CHANNEL" = trial ] && name="Expenses (trial)" || name=Expenses
  gh release create "v0.1.$NUMBER" expenses.apk -R "$REPO" --target "$GITHUB_SHA" --latest --title "$name 0.1.$NUMBER" --notes "$notes"
  "$(dirname "$0")/remove-merged-previews.sh" || echo "::warning::Could not tidy up old previews"
  exit
fi

tag=$(preview_tag "$BRANCH")
if gh release view "$tag" -R "$REPO" >/dev/null 2>&1; then
  gh release upload "$tag" expenses.apk -R "$REPO" --clobber
  gh release edit "$tag" -R "$REPO" --notes "$notes"
else
  # The tag sits on main: GitHub does not let a workflow tag a commit that changes workflow files. The notes name the real commit.
  gh release create "$tag" expenses.apk -R "$REPO" --target "$MAIN" --prerelease --latest=false --title "Preview: $BRANCH" --notes "$notes"
fi

for PR in $(gh api -X GET "repos/$REPO/pulls" -f state=open -f head="${REPO%%/*}:$BRANCH" --jq '.[].number'); do
  PR=$PR "$(dirname "$0")/link-apk.sh"
done
