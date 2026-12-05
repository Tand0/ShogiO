#!/bin/bash

if [ -f ".venv/bin/activate" ]; then
    echo   .venv/bin/activate
    source .venv/bin/activate
else
    echo ".venv NOT found. So create..."
    python3 -m venv .venv
    echo "install -r requirements.txt"
    pip install -r requirements.txt
fi

echo "Start python code!"
# python3 show_tqdm.py
cd ./main/python && python3 001_create_mobilenetv5.py

#
