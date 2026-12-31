#!/usr/bin/env bash
# Verify that an APK is signed exclusively by the official XJTU ToolBox signing certificate.
#
# Usage: bash .github/scripts/verify_apk_signature.sh <apk_path>
#
# Environment:
#   APKSIGNER     Optional explicit path/command for apksigner
#   ANDROID_HOME  Used to locate build-tools/37.0.0/apksigner (or latest installed build-tools)

set -euo pipefail

EXPECTED_SHA256="ff178f0a0bb0b129950ebf21743fe7990297200422d2d1753ca3f8b39f532a8d"
EXPECTED_SHA1="0289178a2ad4ee7be8d18d85c08dac6982ba5505"

if [ "$#" -ne 1 ] || [ -z "${1:-}" ]; then
  echo "::error::Usage: $0 <apk_path>" >&2
  exit 1
fi

APK="$1"
if [ ! -f "$APK" ]; then
  echo "::error::APK file does not exist: $APK" >&2
  exit 1
fi
if [ ! -s "$APK" ]; then
  echo "::error::APK file is empty: $APK" >&2
  exit 1
fi

resolve_apksigner() {
  if [ -n "${APKSIGNER:-}" ]; then
    if [ -x "$APKSIGNER" ]; then
      printf '%s\n' "$APKSIGNER"
      return 0
    fi
    if command -v "$APKSIGNER" >/dev/null 2>&1; then
      command -v "$APKSIGNER"
      return 0
    fi
    echo "::error::APKSIGNER is set to '$APKSIGNER' but is not executable or not found" >&2
    return 1
  fi

  if [ -n "${ANDROID_HOME:-}" ]; then
    local preferred="$ANDROID_HOME/build-tools/37.0.0/apksigner"
    if [ -x "$preferred" ]; then
      printf '%s\n' "$preferred"
      return 0
    fi
    local latest=""
    shopt -s nullglob
    local candidates=("$ANDROID_HOME"/build-tools/*/apksigner)
    shopt -u nullglob
    if [ "${#candidates[@]}" -gt 0 ]; then
      latest=$(printf '%s\n' "${candidates[@]}" | sort -V | tail -n 1)
      if [ -n "$latest" ] && [ -x "$latest" ]; then
        printf '%s\n' "$latest"
        return 0
      fi
    fi
  fi

  if command -v apksigner >/dev/null 2>&1; then
    command -v apksigner
    return 0
  fi

  echo "::error::Unable to locate apksigner (checked APKSIGNER, ANDROID_HOME/build-tools, and PATH)" >&2
  return 1
}

APKSIGNER_BIN=$(resolve_apksigner)

if ! verify_output=$("$APKSIGNER_BIN" verify --print-certs "$APK" 2>&1); then
  echo "::error::apksigner verify failed for $APK:" >&2
  printf '%s\n' "$verify_output" >&2
  exit 1
fi

sha256_digests=()
sha1_digests=()

shopt -s nocasematch
while IFS= read -r line; do
  line="${line%$'\r'}"
  if [[ "$line" =~ certificate[[:space:]]+SHA-256[[:space:]]+digest:[[:space:]]*([0-9A-Fa-f:]+)[[:space:]]*$ ]]; then
    digest="${BASH_REMATCH[1]//:/}"
    digest=$(printf '%s' "$digest" | tr '[:upper:]' '[:lower:]')
    sha256_digests+=("$digest")
  elif [[ "$line" =~ certificate[[:space:]]+SHA-1[[:space:]]+digest:[[:space:]]*([0-9A-Fa-f:]+)[[:space:]]*$ ]]; then
    digest="${BASH_REMATCH[1]//:/}"
    digest=$(printf '%s' "$digest" | tr '[:upper:]' '[:lower:]')
    sha1_digests+=("$digest")
  fi
done <<< "$verify_output"
shopt -u nocasematch

if [ "${#sha256_digests[@]}" -ne 1 ]; then
  echo "::error::Expected exactly 1 signing certificate SHA-256 digest for $APK, found ${#sha256_digests[@]}" >&2
  printf '%s\n' "$verify_output" >&2
  exit 1
fi

if [ "${#sha1_digests[@]}" -ne 1 ]; then
  echo "::error::Expected exactly 1 signing certificate SHA-1 digest for $APK, found ${#sha1_digests[@]}" >&2
  printf '%s\n' "$verify_output" >&2
  exit 1
fi

if [ "${sha256_digests[0]}" != "$EXPECTED_SHA256" ]; then
  echo "::error::Unexpected APK signing certificate SHA-256 digest: ${sha256_digests[0]} (expected $EXPECTED_SHA256)" >&2
  printf '%s\n' "$verify_output" >&2
  exit 1
fi

if [ "${sha1_digests[0]}" != "$EXPECTED_SHA1" ]; then
  echo "::error::Unexpected APK signing certificate SHA-1 digest: ${sha1_digests[0]} (expected $EXPECTED_SHA1)" >&2
  printf '%s\n' "$verify_output" >&2
  exit 1
fi

echo "Verified official APK signature for $APK:"
printf '%s\n' "$verify_output"
