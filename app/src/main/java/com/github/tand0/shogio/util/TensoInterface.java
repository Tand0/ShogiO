package com.github.tand0.shogio.util;

import java.util.List;

/** tenso 用のインタフェース */
public interface TensoInterface {
    /** モデルパス */
    String MODEL_PATH = "model.tflite";

    /** テーブルを入れると InputGen に変換し、TensorFlow を使って勝率を取得する
     * @param table 局面テーブル
     * @return 先手勝率 (取得できない場合は null)
     * @throws RuntimeException 取得に失敗した場合
     */
    Float runCompiledModel(Table table) throws RuntimeException;

    /** 複数の局面テーブルをまとめて評価する
     * 標準の実装では 1 つずつ runCompiledModel() を呼ぶ。
     * まとめて推論できる実装 (TFLiteManager) では上書きして速くする
     * @param tables 局面テーブルのリスト
     * @return 先手勝率の配列 (tables と同じ順番。取得できない局面は null)
     * @throws RuntimeException 取得に失敗した場合
     */
    default Float[] runCompiledModelBatch(List<Table> tables) throws RuntimeException {
        Float[] results = new Float[tables.size()];
        for (int i = 0; i < results.length; i++) {
            results[i] = runCompiledModel(tables.get(i));
        }
        return results;
    }
}
