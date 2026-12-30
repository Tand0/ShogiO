#!/bin/bash
#
# Policy の学習 (A004_create_policy.py。今の model に、指し手の確率分布の出力を足して学習する) を WSL で動かす。
# A009RunPolicy から tool/src をカレントにして呼ばれる。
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

echo "Start policy code!"
cd ./main/python && "${PYTHON}" A004_create_policy.py
