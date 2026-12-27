#!/usr/bin/env sh
set -eu

MANIFEST="BUNDLE_MANIFEST.txt"
OUT_ZIP="xiao-api-pro-bundle.zip"

if [ ! -f "$MANIFEST" ]; then
  echo "ERROR: Missing $MANIFEST" >&2
  exit 1
fi

echo "==> Verifying files listed in $MANIFEST"
MISSING=0
while IFS= read -r entry || [ -n "$entry" ]; do
  case "$entry" in
    ""|\#*) continue ;;
  esac
  if [ ! -e "$entry" ]; then
    echo "MISSING: $entry" >&2
    MISSING=1
  fi
done < "$MANIFEST"

if [ "$MISSING" -ne 0 ]; then
  echo "Aborting pack: missing required files." >&2
  exit 1
fi

echo "==> Checking for accidental hardcoded provider API keys"
if grep -rnE '(AIza[0-9A-Za-z\-_]{30,}|sk-[A-Za-z0-9\-_]{24,})' app/src/ cloudflare-worker/src/ >/dev/null 2>&1; then
  echo "ERROR: Potential hardcoded API key detected!" >&2
  exit 1
fi

echo "==> Creating $OUT_ZIP"
rm -f "$OUT_ZIP"
zip -r "$OUT_ZIP" . \
  -x ".git/*" "*/build/*" ".gradle/*" "*.apk" "*.aab" "local.properties" ".env" "cloudflare-worker/.dev.vars"

echo "OK: Packaged $OUT_ZIP"
