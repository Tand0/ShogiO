# CLAUDE.md

## Python 実行環境

- Windows 側にも Python 3.13 があるが、TensorFlow などは WSL の `.venv` にだけ入っているので、Python は WSL 経由で実行する。
- Python 本体と依存パッケージ（TensorFlow 2.22 など）は、WSL (Ubuntu) の `.venv`（Python 3.14）にだけ入っている。
- 実行するときは必ず `wsl -e .venv/bin/python <script>` の形にする。
  - pip / pytest / tensorboard も同じく `wsl -e .venv/bin/pip`、`wsl -e .venv/bin/pytest`、`wsl -e .venv/bin/tensorboard` で実行する。
- `python`、`python3`、`pip`、`py` をそのまま呼ばない。`.venv\Scripts\` も探さない（Linux 用の venv なので存在しない）。
- WSL に渡すパスは、相対パスか `/mnt/d/AndroidStudioProjects/ShogiO/...` 形式で書く。
- Bash ツール（Git Bash）から実行するときは、`/mnt/...` パスが書き換えられないように `MSYS_NO_PATHCONV=1` を前に付ける（settings.json の `env` で設定してあれば不要）。
- `.venv` の中身は編集しない。

## 対局（FightMatch など）を回すとき

- 対局を始める前に、Android エミュレータを止める（メモリを空けるため）。
  - 止めるのはエミュレータ（`adb devices` で `emulator-5554` などと出るもの）だけ。`adb -s emulator-5554 emu kill` で止める。
  - USB でつないでいる実機（`adb devices` でシリアル番号が出るもの）は止めない。切断や再起動もしない。
- 対局中は jar（`:tool:jar`、`:tool:copyRuntimeLibs`）を作り直さない。

## 書籍「適当に将棋ソフトを作ろう」

- 第二版（`doc/第二版`）の内容は、2026 年 12 月 28 日の探索の改良（`EngineExplorerPuct` で、最善の応手の値を 8 割混ぜる）を入れる前までのもの。
- アプリや学習を直しても、第二版は更新しない。
- 今後、修正がもっと多くなってから、第三版を作る予定。
