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

## 実機の画面を撮るとき

- ファイルの選択画面（保存先や読み込むファイルを選ぶ画面、「ファイル」アプリ）には、プライベートなファイル名や画像が含まれている可能性がある。この画面は撮らない。
- ファイル名の一覧も、文字で出力しない（`uiautomator dump` や `ls` の結果など）。必要なファイルだけを、名前を指定して調べる。
- 撮る前に、アプリの画面が前面にあることを確かめる。撮った後は、アプリの枠の中だけを切り出し、元の全画面の画像は消す。
- 操作のために開いた「ファイル」アプリの窓は、終わったら閉じる。

## 書籍「適当に将棋ソフトを作ろう」

- 第二版（`doc/第二版`）の内容は、2026 年 12 月 28 日の探索の改良（`EngineExplorerPuct` で、最善の応手の値を 8 割混ぜる）を入れる前までのもの。
- アプリや学習を直しても、第二版は更新しない。
- 今後、修正がもっと多くなってから、第三版を作る予定。
