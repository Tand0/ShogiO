package com.github.tand0.shogio.litert;

import com.github.tand0.shogio.util.MoveLabel;

import java.util.Arrays;
import java.util.List;

/** 勝率と Policy を一緒に出力するモデルの出力を局面ごとに分け、続けて失敗した回数を数える */
final class PolicyRows {

    /** 1 局面の出力
     * @param value 手番側から見た勝率
     * @param policy MoveLabel の番号ごとの、確率にする前の値
     */
    record Row(float value, float[] policy) {
    }

    /** 続けて失敗した回数 */
    private int failures = 0;

    /** 出力を局面ごとに分ける。勝率と Policy のどちらが先に出力されるかは決まっていないので、大きさで見分ける
     * @param outputs モデルの出力 (失敗した場合は null)
     * @param count 局面の数
     * @param batchSize モデルが 1 回の推論で受け取る局面数
     * @return count 個の結果 (失敗した局面は null)
     */
    Row[] split(List<float[]> outputs, int count, int batchSize) {
        final Row[] rows = new Row[count];
        final float[] values = find(outputs, batchSize);
        final float[] policies = find(outputs, batchSize * MoveLabel.SIZE);
        boolean failed = (values == null) || (policies == null) || (batchSize < count);
        for (int i = 0; !failed && (i < count); i++) {
            rows[i] = new Row(values[i],
                    Arrays.copyOfRange(policies, i * MoveLabel.SIZE, (i + 1) * MoveLabel.SIZE));
            failed = !Float.isFinite(values[i]);
            for (float v : rows[i].policy()) {
                failed |= !Float.isFinite(v);
            }
        }
        if (failed) {
            Arrays.fill(rows, null);  // 一部だけおかしい出力も信用しない
        }
        failures = failed ? (failures + 1) : 0;
        return rows;
    }

    /** 大きさが合う出力を探す
     * @param outputs モデルの出力 (失敗した場合は null)
     * @param size 大きさ
     * @return 大きさが合う出力 (無い場合は null)
     */
    private static float[] find(List<float[]> outputs, int size) {
        if (outputs != null) {
            for (float[] x : outputs) {
                if (x.length == size) {
                    return x;
                }
            }
        }
        return null;
    }

    /** モデルを、もう使わないほうがよいか
     * @return true: 続けて BatchFallback.FAILURE_LIMIT 回失敗した
     */
    boolean isBroken() {
        return BatchFallback.FAILURE_LIMIT <= failures;
    }

    /** 失敗した回数を 0 に戻す (モデルを作り直したとき) */
    void reset() {
        failures = 0;
    }
}
