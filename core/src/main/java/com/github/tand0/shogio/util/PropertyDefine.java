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

    /** プライバシーポリシの URL */
    String URL_POLICY = "url.policy";

    /** レポートの URL */
    String URL_REPORT = "url.report";

    /** 棋譜を全て DB に織り込んだもの */
    String APP_DB_ALL = "app.db.all";

    /** 処理した DB を全てまとめたもの */
    String APP_DB_TOTAL = "app.db.total";

    /** 棋譜をボーダーで縮小したもの */
    String APP_DB_SMALL = "app.db.small";

    /** 定跡 (app.db.small) に入れる局面の手数の上限。これより後の局面は定跡にしない */
    String APP_DB_SMALL_MAX_TURN = "app.db.small.max.turn";

    /** 棋譜を小さくしたものの残り物 */
    String APP_DB_REMAIN = "app.db.remain";

    /** 評価用のテーブル */
    String APP_DB_ESTIMATE = "app.db.estimate";

    /** 学習した model の置き場 (model.keras、model_saved_model、model.tflite など) */
    String APP_MODEL_DIR = "app.model.dir";
}
