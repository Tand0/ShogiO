#!/bin/bash
#
# 学習 (A001_create.py。中で A002_create_resnet.py の main() を呼び、ResNet 10x64 を学習する) を WSL で動かす。
# A006RunPython から tool/src をカレントにして呼ばれる。
# Python と依存パッケージはプロジェクトのルートの .venv に入っている。
#
set -e
cd "$(dirname "$0")"
ROOT="$(cd ../.. && pwd)"
PYTHON="${ROOT}/.venv/bin/python"

if [ ! -x "${PYTHON}" ]; then
    echo ".venv NOT found: ${ROOT}/.venv"
    echo "WSL のプロジェクトのルートで python3 -m venv .venv && .venv/bin/pip install -r requirements.txt を実行してください"
    exit 1
fi

echo "Start python code!"
cd ./main/python && "${PYTHON}" A001_create.py
