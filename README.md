<img src="app/src/main/res/mipmap-xxxhdpi/ic_solo_round.png" alt="ShogiO のアイコン" width="192">

# tand0.shogio

**ShogiO は、スマホの中でディープラーニングの将棋 AI が考えて指す、Android 用の将棋アプリ**です。

将棋サーバにつないで、AI 同士で対局できます。盤面を動かして AI に次の手を聞いたり、棋譜を読み込んで形勢を調べたりもできます。
AI の学習に使うプログラムも、このリポジトリに入っています。

📱 **[Google Play で入手する](https://play.google.com/store/apps/details?id=com.github.tand0.shogio)**（Android 15 以降）

📖 **解説書:** 作り方や考え方は、書籍「[適当に将棋ソフトを作ろう〜〜Claude code導入編〜〜](https://www.amazon.co.jp/dp/B0HW6PTTHX)」で解説しています。

## できること

### 将棋サーバで対局する

- CSA プロトコルの将棋サーバ（[floodgate](http://wdoor.c.u-tokyo.ac.jp/shogi/) や、自分で立てた [shogi-server](https://github.com/TadaoYamaoka/shogi-server) など）につないで、AI に自動で対局させる
- 「繰り返し接続します」を選んで、続けて何局も指させる
- 「手動で指すことを許可」を選んで、AI の代わりに自分で指す

### 局面を調べる

盤の駒に触ると、自由に手を進められます。その局面で「選択」タブのボタンを押すと、AI に聞けます。

| ボタン | 分かること |
|---|---|
| 評価 (MinMax) | αβ 法で先を読んで選んだ手と、その評価値 |
| 評価 (MCTS) | モンテカルロ木探索（対局と同じ読み方）で選んだ手と、その評価値 |
| 評価 | 次の手ごとの、モデルが見積もった勝率 |
| 詰み | 詰みがあるか |
| データベース / DB から評価 | 定跡データベースにある手と、その成績 |

### 棋譜を調べる

- CSA 形式の棋譜（`.csa`）か、sfen 形式の定跡（`.db`）を読み込んで、1 手ずつたどる
- 「棋譜の評価値確認」で、どこで形勢が動いたかを調べる

ありえない局面（駒が 41 枚以上ある、ある種類の駒が多すぎるなど）が入っているファイルは、読み込まずに `Load NG` と表示します。

## 使い方

### 局面や棋譜を調べる

1. 盤の駒に触って手を進めるか、「選択」タブの「CSA ファイル読み込み」で棋譜を開きます。
2. 「選択」タブで、上の表のボタンか「棋譜の評価値確認」を押します。
3. 「評価」タブに結果が出ます。

### 将棋サーバで対局する

1. 「ログイン」タブで、IP アドレス、Port 番号、ユーザ名、パスワードを入れます。
   パスワードは、バックアップにも端末間の転送にも含めません。
2. 必要なら「探索設定」で、AI が読む局面数や幅を変えます。
3. 「接続する」を押すと、相手が見つかりしだい対局が始まります。

つなぐサーバの利用ルールは、それぞれの公式ページで確認してください。

このアプリで使っているオープンソースソフトウェアのライセンスは、メニューか「選択」タブの「オープンソースライセンス」で見られます。

## AI のしくみ

- **モデル:** 盤面から先手の勝率を見積もるニューラルネットワークです。ResNet のほか、SE（Channel-Attention）や Transformer（Self-Attention）を足したものも学習できます（[学習するモデルを選ぶ](#学習するモデルを選ぶappmodelkind)）。LiteRT を使い、端末の中で計算します。
- **探索:** モンテカルロ木探索（PUCT）で、良さそうな手ほど多く読みます。
- **詰み探索:** 探索とは別に、詰みを専門に読みます（証明数・反証数を使う PnDn 探索）。
- **詰み確認係:** 終盤は、探索が読んでいる局面に詰みがあるかを、別のスレッドで調べます。指した後には、相手に詰みが無いかも確かめます。調べた数と見つけた詰みの数は、画面に出ます。
- **先読み:** 相手が考えている間も読みます。
- **反省:** 負けた側の形勢を大きく損ねた手を覚え、アプリを動かしている間は同じ手を避けます。

## ソースコード

| モジュール | 内容 |
|---|---|
| [`app`](app) | Android アプリ（画面、LiteRT での推論） |
| [`core`](core) | 将棋のルール、探索、詰み探索、CSA プロトコル、棋譜と定跡の読み込み（Android に依存しない Java。UnitTest は core で動かせます） |
| [`tool`](tool) | 棋譜からの学習データ作り、モデルの学習（Python）、USI エンジンとの対局（対局用の CSA サーバも Java で入っています） |

### アプリをビルドする

```
git clone https://github.com/Tand0/ShogiO.git
cd ShogiO
./gradlew :app:assembleDebug
```

Android Studio で開いてビルドすることもできます。
Android Gradle Plugin（`gradle/libs.versions.toml` の `agp`）は、使っている Android Studio が対応している版にしてください（alpha 版の AGP は、Canary 版の Android Studio でないと使えません）。

**注意:** 定跡ファイル `app/src/main/assets/mytable_small.zip` は、大きすぎるためリポジトリに入っていません。定跡を使うには、`tool` で自分で作る必要があります。

### モデルを学習する

学習は、`tool` にある次の 3 つのプログラムで進めます。

| プログラム | 役割 |
|---|---|
| [`A000All.java`](tool/src/main/java/com/github/tand0/shogio/tool/A000All.java) | 棋譜から学習データを作り、モデルを学習します（A001 〜 A006 を順に動かします）。できあがっているものは飛ばすので、途中で止まっても続きから動かせます。 |
| [`B000All.java`](tool/src/main/java/com/github/tand0/shogio/tool/B000All.java) | 学習を一回り進めます。学習したモデルで局面を読み直し、学習データを作り直して、続きから学習します（A004 〜 A006）。動かすたびに一回り進むので、何もせずに終わることはありません。 |
| [`C000All.java`](tool/src/main/java/com/github/tand0/shogio/tool/C000All.java) | ShogiO 同士の自動対局を続けて指させ、学習に足す棋譜を作ります。エンターキーを押すと、棋譜を A001 が読める zip に書き出して終わります（[`SelfKifuExport.java`](tool/src/main/java/com/github/tand0/shogio/tool/SelfKifuExport.java)）。 |

ふだんの流れは次のとおりです。

1. 最初に `A000All` で学習します。
2. 学習を進めるときは `B000All` を動かします。
3. 自分の対局を学習に足すときは、`C000All` で自動対局をします。書き出した zip（`tool/build/selfkifu/self_kifu.zip`）を、`config.properties` の `app.load.target.09` の場所（例：`E:/assets/target/self_kifu.zip`）にコピーします（`tool/build` は消えることがあるので、外に置きます）。
   そのあと `A000All` を動かします。各工程は、前の工程のファイルの方が新しければ作り直すので、手で消すものはありません。
   - A001 〜 A003：棋譜の zip や 7z、前の工程の DB の方が新しければ、DB を作り直します。
   - A004：`mytable_total.db` の方が新しければ、探索済みの局面はそのまま使い、足された局面だけを探索します。
   - A005：読み込む DB か探索値の DB の方が新しければ、学習データのフォルダを作り直します。
   - A006：学習データの方が新しければ、今のモデルの続きから学習します。

   何も変えずにもう一度 `A000All` を動かしても、どの工程も飛ばします。
   ただし、`app.load.target` から棋譜を外しただけでは作り直しません。そのときは `mytable_all.db` を消してください。

`C000All` は、モデルを TensorFlow Java で動かします。TensorFlow Java には Windows 用のライブラリが無いので、WSL から実行します。やねうら王との対局は、学習には使いません。

#### 設定（`config.properties`）

棋譜と出力の置き場所は [`config.properties`](app/src/main/assets/config.properties) で指定します。主なものは次のとおりです。

| キー | 内容 |
|---|---|
| `app.load.target.01` 〜 | 読み込む棋譜の zip か 7z。まだ無いファイル（`C000All` で後から作る棋譜など）は、`not found (skip)` と表示して飛ばします。 |
| `app.db.all` など | 工程ごとに作る DB の置き場所 |
| `app.db.tmp` | 作業用フォルダ。SQLite の一時ファイル（並べ替えや一時表。1 つの棋譜ファイルにつき数 GB）を、C: や `/tmp` ではなくここに置きます。フォルダが無ければ作ります。 |
| `app.model.dir`、`app.model.kind` | モデルの置き場所と種類（下の「学習するモデルを選ぶ」） |

A001 は、棋譜を読む間は索引の無い一時表に追記し、最後に並べ替えてから DB に書き込みます（ばらばらの順で書くより数倍速くなります）。

#### Python の実行環境

Python のプログラムは、WSL (Ubuntu) に作った仮想環境で動かします。TensorFlow などはこの仮想環境にだけ入れるので、Windows 側に Python があっても、そちらでは動かしません。

```
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

#### 学習するモデルを選ぶ（`app.model.kind`）

学習するモデルの種類は、`config.properties` の `app.model.kind` で選びます。書かないときは `resnet` です。

| 値 | モデル | 学習するプログラム | モデルの置き場所 |
|---|---|---|---|
| `resnet` | 今までの ResNet | [`A002_create_resnet.py`](tool/src/main/python/A002_create_resnet.py) | `app.model.dir`（例：`E:/assets/result/resnet`） |
| `se` | ResNet の各ブロックに SE（Channel-Attention）を足したもの | [`A003_create_resnet_se_attn.py`](tool/src/main/python/A003_create_resnet_se_attn.py) | `app.model.dir` + `_se`（例：`E:/assets/result/resnet_se`） |
| `se_attn` | `se` に、Transformer（Self-Attention）を 1 層足したもの | 同上 | `app.model.dir` + `_se_attn`（例：`E:/assets/result/resnet_se_attn`） |

- A006（学習）、A004（探索）、B000All、YaneMatch、C000All は、どれも選んだモデルの置き場所を使います。
- 選んだモデルだけを、学習した後にアプリの assets（`model.tflite`、`model_batch.tflite`）にコピーします。アプリも、そのモデルで動きます。
- 種類ごとに置き場所が分かれているので、種類を替えても前のモデルは消えません。`app.model.kind` を戻せば、前のモデルに戻ります（assets は、A006 をもう一度動かすとコピーし直します）。
- 新しい種類を選んで `A000All` を動かすと、次のように進みます。手で消すものはありません。
  1. A004 は、そのモデルがまだ無いので探索を飛ばし、今ある探索値の DB（前のモデルで探索したもの）をそのまま使います。
  2. A006 が、そのモデルを最初から学習します。
  3. 新しいモデルで探索し直すときは、そのあと `B000All` を動かします。`A000All` をもう一度動かしても探索し直しません。
- 同じ種類を最初から学習し直すときは、`B000All scratch=true` を動かします（その置き場所の `model.keras` を `.old` にします）。
- `se_attn` は Attention の分だけ推論が重くなります（PC の CPU で 1 局面あたり、`resnet` より 1 スレッドで約 2 割、4 スレッドで約 4 割）。スマホの GPU では Attention の演算が CPU に戻されることがあるので、アプリに入れる前に実機で速さを確かめてください。

## 不具合の報告と要望

[Issues](https://github.com/Tand0/ShogiO/issues) に書いてください。

## プライバシーポリシー

[プライバシーポリシー](praivacy.md)

## ライセンス

[MIT License](LICENSE) です。利用しているライブラリには、それぞれのライセンスが適用されます。
