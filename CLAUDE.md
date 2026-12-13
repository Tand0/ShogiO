# CLAUDE.md

## Python 実行環境

- Python は WSL 経由で実行する。Windows 側には python が入っていない。
- Python 本体と依存パッケージ（TensorFlow 2.20 など）は、WSL (Ubuntu) の `.venv`（Python 3.12）にだけ入っている。
- 実行するときは必ず `wsl -e .venv/bin/python <script>` の形にする。
  - pip / pytest / tensorboard も同じく `wsl -e .venv/bin/pip`、`wsl -e .venv/bin/pytest`、`wsl -e .venv/bin/tensorboard` で実行する。
- `python`、`python3`、`pip`、`py` をそのまま呼ばない。`.venv\Scripts\` も探さない（Linux 用の venv なので存在しない）。
- WSL に渡すパスは、相対パスか `/mnt/d/AndroidStudioProjects/ShogiO/...` 形式で書く。
- Bash ツール（Git Bash）から実行するときは、`/mnt/...` パスが書き換えられないように `MSYS_NO_PATHCONV=1` を前に付ける（settings.json の `env` で設定してあれば不要）。
- `.venv` の中身は編集しない。
