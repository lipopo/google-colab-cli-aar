#!/bin/bash
set -euo pipefail
# Native extensions are resolved separately using scripts/native.lock.json.
tmp=$(mktemp -d "$PWD/tools/pure-XXXXXX")
pip install --no-deps --no-compile --platform any --python-version 3.12 \
  --only-binary=:all: --target "$tmp" -r requirements.lock
if [[ -d tools/pure ]]; then mv tools/pure "$tmp.previous"; fi
mv "$tmp" tools/pure
