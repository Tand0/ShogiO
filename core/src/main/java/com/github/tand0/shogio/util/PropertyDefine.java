package com.github.tand0.shogio.util;

/** プロパティの定義 */
public interface PropertyDefine {
    /** ボーダー(特定値以上の場合は定跡として計算する) */
    String APP_BORDER = "app.border";

    /** レート(CSAファイルから読み込む時の指し手のウマさの閾値)
     * default: 1500
     */
    String APP_RATE_MIN = "app.rate.min";

    /** 大量の棋譜置き場 */
    String APP_LOAD_TARGET = "app.load.target";

    /** 大量の棋譜置き場 (1 番目のファイル) */
    String APP_LOAD_TARGET_01 = "app.load.target.01";

    /** 大量の棋譜置き場 (2 番目のファイル) */
    String APP_LOAD_TARGET_02 = "app.load.target.02";

    /** 大量の棋譜置き場 (3 番目のファイル) */
    String APP_LOAD_TARGET_03 = "app.load.target.03";

    /** 大量の棋譜置き場 (4 番目のファイル) */
    String APP_LOAD_TARGET_04 = "app.load.target.04";

    /** 大量の棋譜置き場 (5 番目のファイル) */
    String APP_LOAD_TARGET_05 = "app.load.target.05";

    /** 大量の棋譜置き場 (6 番目のファイル) */
    String APP_LOAD_TARGET_06 = "app.load.target.06";

    /** プライバシーポリシの URL */
    String URL_POLICY = "url.policy";

    /** レポートの URL */
    String URL_REPORT = "url.report";

    /** 棋譜を全て DB に織り込んだもの */
    String APP_DB_ALL = "app.db.all";

    /** 作業用フォルダ。SQLite の一時ファイル (並べ替えや一時表) を置く */
    String APP_DB_TMP = "app.db.tmp";

    /** 処理した DB を全てまとめたもの */
    String APP_DB_TOTAL = "app.db.total";

    /** 棋譜をボーダーで縮小したもの */
    String APP_DB_SMALL = "app.db.small";

    /** 定跡 (app.db.small) に入れる局面の手数の上限。これより後の局面は定跡にしない */
    String APP_DB_SMALL_MAX_TURN = "app.db.small.max.turn";

    /** 棋譜を小さくしたものの残り物 */
    String APP_DB_REMAIN = "app.db.remain";

    /** この手数までの局面は、学習データに書き出さない (序盤は定跡で指すため)。設定が無ければ全部書き出す */
    String APP_DB_WRITE_SKIP_TURN = "app.db.write.skip.turn";

    /** 最大手数 (PC の対局サーバが引き分けにする手数。学習の「終盤」の手数の上限にもなる)。無ければ 320 手 */
    String APP_MAX_MOVES = "app.max.moves";

    /** 1 局だけの局面 (app.db.remain) から選んだ中盤の局面。探索で読み直して、学習に多めに混ぜる */
    String APP_DB_MIDDLE = "app.db.middle";

    /** 中盤の局面 (app.db.middle) にする手数の下限 */
    String APP_DB_MIDDLE_TURN_MIN = "app.db.middle.turn.min";

    /** 中盤の局面 (app.db.middle) にする手数の上限 */
    String APP_DB_MIDDLE_TURN_MAX = "app.db.middle.turn.max";

    /** 中盤の局面 (app.db.middle) を間引く割合の分母 (16 なら 16 局面に 1 つを選ぶ) */
    String APP_DB_MIDDLE_DIVIDE = "app.db.middle.divide";

    /** 中盤の局面から model が選んだ手の後の局面 (model が見誤りやすい局面)。読み直した値だけを教師信号にして学習に混ぜる */
    String APP_DB_OVERLOOK = "app.db.overlook";

    /** 学習結果の置き場を決めるパス (Python の学習が使う) */
    String APP_DB_EVAL = "app.db.eval";

    /** model の入力のチャネル数 (Python の学習が使う。InputGen.MAX_CHANNEL と同じ値にする) */
    String APP_CHANNEL_MAX = "app.channel.max";

    /** 評価用のテーブル */
    String APP_DB_ESTIMATE = "app.db.estimate";

    /** 学習した model の置き場 (model.keras、model_saved_model、model.tflite など) */
    String APP_MODEL_DIR = "app.model.dir";

    /** 学習する model の種類 (resnet、se、se_attn。無い場合は resnet)。
     * resnet 以外は、app.model.dir の横の「名前 + _ + 種類」のフォルダに置く */
    String APP_MODEL_KIND = "app.model.kind";
}
