#!/usr/bin/env bash
# Publishes ./expenses.apk: a numbered release from main once the permanent key is set, otherwise the branch's preview.
set -euo pipefail
. "$(dirname "$0")/preview-tag.sh"
info() { sed -n "s/^$1=//p" expenses.apk.info; }

notes="Version $(info version), built from commit $GITHUB_SHA.

App id: \`$(info app_id)\`
Signing certificate SHA-256: \`$(info sha256)\`"
[ "$CHANNEL" = trial ] && notes="$notes

**Trial build**, signed with a throwaway key. It installs beside the real app. If an older trial is installed, uninstall that first."

if [ "$BRANCH" = "$MAIN" ] && [ "$CHANNEL" = release ]; then
  gh release create "v0.1.$NUMBER" expenses.apk -R "$REPO" --target "$GITHUB_SHA" --latest --title "Expenses $(info version)" --notes "$notes"
  # Left over from before the permanent key was set
  gh release delete "$(preview_tag "$BRANCH")" -R "$REPO" --cleanup-tag --yes 2>/dev/null || true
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
