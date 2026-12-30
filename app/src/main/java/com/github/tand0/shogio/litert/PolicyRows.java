package com.github.tand0.shogio.litert;

import com.github.tand0.shogio.util.MoveLabel;

import java.util.Arrays;

/** Policy のモデルの出力を局面ごとに分け、続けて失敗した回数を数える */
final class PolicyRows {

    /** 続けて失敗した回数 */
    private int failures = 0;

    /** 出力を局面ごとに分ける
     * @param output モデルの出力 (失敗した場合は null)
     * @param count 局面の数
     * @return count 個の Policy (失敗した局面は null)
     */
    float[][] split(float[] output, int count) {
        final float[][] rows = new float[count][];
        boolean failed = (output == null) || (output.length < count * MoveLabel.SIZE);
        for (int i = 0; !failed && (i < count); i++) {
            rows[i] = Arrays.copyOfRange(output, i * MoveLabel.SIZE, (i + 1) * MoveLabel.SIZE);
            for (float v : rows[i]) {
                failed |= !Float.isFinite(v);
            }
        }
        if (failed) {
            Arrays.fill(rows, null);  // 一部だけおかしい出力も信用しない
        }
        failures = failed ? (failures + 1) : 0;
        return rows;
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
