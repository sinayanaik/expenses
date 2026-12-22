#!/usr/bin/env bash
# Puts the download link of BRANCH's preview on pull request PR: one comment, rewritten each time.
set -euo pipefail
. "$(dirname "$0")/preview-tag.sh"
marker='<!-- expenses-apk -->'
tag=$(preview_tag "$BRANCH")

if notes=$(gh release view "$tag" -R "$REPO" --json body --jq .body 2>/dev/null); then
  body="$marker
### [Download the APK](https://github.com/$REPO/releases/download/$tag/expenses.apk)

$notes

After merging, the newest version is always at https://github.com/$REPO/releases/latest/download/expenses.apk"
else
  body="$marker
The APK is being compiled. The download link appears here when its tests pass."
fi

comment=$(gh api "repos/$REPO/issues/$PR/comments?per_page=100" --jq "[.[] | select(.user.login == \"github-actions[bot]\" and (.body | startswith(\"$marker\")))][0].id // empty")
if [ -n "$comment" ]; then
  gh api -X PATCH "repos/$REPO/issues/comments/$comment" -f body="$body" --jq .html_url
else
  gh api "repos/$REPO/issues/$PR/comments" -f body="$body" --jq .html_url
fi
