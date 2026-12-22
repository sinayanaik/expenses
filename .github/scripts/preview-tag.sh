# Branch name -> tag of its preview release. The checksum keeps "a/b" and "a-b" apart.
preview_tag() {
  printf 'preview-%s-%s' "$(printf '%s' "$1" | tr -c 'A-Za-z0-9._' '-' | cut -c1-60)" "$(printf '%s' "$1" | sha256sum | cut -c1-6)"
}
