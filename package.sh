#!/bin/bash
set -eu
python3 tests/artifacts.py
zip -q -r dist/colab-android-src.zip README.md VALIDATION.md *.sh *.py requirements.in requirements.lock .gitignore demo lib tests -x '*__pycache__*'
(cd dist && sha256sum colab.aar colab-demo.apk colab-android-src.zip > SHA256SUMS)
