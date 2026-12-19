<img src="app/src/main/res/mipmap-xxxhdpi/ic_solo_round.png" alt="ShogiO のアイコン" width="192" align="right">

# ShogiO

**スマホの中でディープラーニングの将棋 AI が考えて指す、Android 用の将棋アプリ**です。

将棋サーバにつないで、AI 同士で対局できます。盤面を動かして AI に次の手を聞いたり、棋譜を読み込んで形勢を調べたりもできます。
AI の学習に使うプログラムも、このリポジトリに入っています。

📱 **[Google Play で入手する](https://play.google.com/store/apps/details?id=com.github.tand0.shogio)**（Android 15 以降）

## できること

### 将棋サーバで対局する

- CSA プロトコルの将棋サーバ（[floodgate](http://wdoor.c.u-tokyo.ac.jp/shogi/) や、自分で立てた [shogi-server](https://github.com/TadaoYamaoka/shogi-server) など）につないで、AI に自動で対局させる
- 「繰り返し接続します」を選んで、続けて何局も指させる
- 「手動で指すことを許可」を選んで、AI の代わりに自分で指す

### 局面を調べる

盤の駒に触ると、自由に手を進められます。その局面で「選択」タブのボタンを押すと、AI に聞けます。

| ボタン | 分かること |
|---|---|
| 探索 | 先を読んで選んだ手 |
| 評価 | 次の手ごとの、モデルが見積もった勝率 |
| 詰み | 詰みがあるか |
| データベース / DB から評価 | 定跡データベースにある手と、その成績 |

### 棋譜を調べる

- CSA 形式の棋譜を読み込んで、1 手ずつたどる
- 「棋譜の評価値確認」で、どこで形勢が動いたかを調べる

## 使い方

### 局面や棋譜を調べる

1. 盤の駒に触って手を進めるか、「選択」タブの「CSA ファイル読み込み」で棋譜を開きます。
2. 「選択」タブで、上の表のボタンか「棋譜の評価値確認」を押します。
3. 「評価」タブに結果が出ます。

### 将棋サーバで対局する

1. 「ログイン」タブで、IP アドレス、Port 番号、ユーザ名、パスワードを入れます。
2. 必要なら「探索設定」で、AI が読む局面数や深さを変えます。
3. 「接続する」を押すと、相手が見つかりしだい対局が始まります。

つなぐサーバの利用ルールは、それぞれの公式ページで確認してください。

## AI のしくみ

- **モデル:** 盤面から先手の勝率を見積もる ResNet です。LiteRT を使い、端末の中で計算します。
- **探索:** αβ 法の反復深化に、駒の取り合いを読み切る静止探索と置換表を組み合わせています。
- **詰み探索:** 探索とは別に、詰みを専門に読みます。
- **先読み:** 相手が考えている間も読みます。
- **反省:** 負けた側の形勢を大きく損ねた手を覚え、アプリを動かしている間は同じ手を避けます。

## ソースコード

| モジュール | 内容 |
|---|---|
| [`app`](app) | Android アプリ（画面、LiteRT での推論） |
| [`core`](core) | 将棋のルール、探索、詰み探索、CSA プロトコル（Android に依存しない Java） |
| [`tool`](tool) | 棋譜からの学習データ作り、モデルの学習（Python）、USI エンジンとの対局 |

### アプリをビルドする

```
git clone https://github.com/Tand0/ShogiO.git
cd ShogiO
./gradlew :app:assembleDebug
```

Android Studio で開いてビルドすることもできます。

**注意:** 定跡ファイル `app/src/main/assets/mytable_small.zip` は、大きすぎるためリポジトリに入っていません。定跡を使うには、`tool` で自分で作る必要があります。

### モデルを学習する

棋譜から学習データを作り、モデルを学習する流れは、[`A000All.java`](tool/src/main/java/com/github/tand0/shogio/tool/A000All.java) にまとまっています。
棋譜と出力の置き場所は [`config.properties`](app/src/main/assets/config.properties) で指定します。
Python のプログラムは、WSL (Ubuntu) に作った仮想環境で動かします。

```
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

## 解説書

作り方や考え方は、書籍「[適当に将棋ソフトを作ろう〜〜Claude code導入編〜〜](https://www.amazon.co.jp/dp/B0HW6PTTHX)」で解説しています。

## 不具合の報告と要望

[Issues](https://github.com/Tand0/ShogiO/issues) に書いてください。

## プライバシーポリシー

[プライバシーポリシー](praivacy.md)

## ライセンス

[MIT License](LICENSE) です。利用しているライブラリには、それぞれのライセンスが適用されます。
