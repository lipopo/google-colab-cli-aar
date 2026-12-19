#!/bin/bash
set -eu
pip install --target tools/site --platform android_24_arm64_v8a --only-binary=:all: --extra-index-url https://pypi.flet.dev -r requirements.lock
