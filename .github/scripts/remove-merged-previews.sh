#!/usr/bin/env bash
# Removes the previews whose code is in main or whose branch is gone. Runs only after main has published its own APK,
# so there is always something to download. DRY_RUN=1 only prints.
set -euo pipefail
branches=$(gh api --paginate "repos/$REPO/branches?per_page=100" --jq '.[].name')
gh api "repos/$REPO/releases?per_page=100" --jq '.[] | select(.tag_name | startswith("preview-")) | [.tag_name, (.name | ltrimstr("Preview: "))] | @tsv' |
while IFS=$'\t' read -r tag branch; do
  if grep -qxF -- "$branch" <<<"$branches"; then
    # Commits the branch has and main does not. When GitHub does not answer, keep the preview.
    ahead=$(gh api "repos/$REPO/compare/$MAIN...$branch" --jq .ahead_by) || ahead=unknown
    if [ "$ahead" != 0 ]; then echo "keep    $branch ($ahead commits not in $MAIN)"; continue; fi
    why=merged
  else
    why="branch deleted"
  fi
  echo "remove  $branch ($why)"
  [ -n "${DRY_RUN:-}" ] || gh release delete "$tag" -R "$REPO" --cleanup-tag --yes
done
