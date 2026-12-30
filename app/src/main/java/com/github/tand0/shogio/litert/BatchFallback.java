package com.github.tand0.shogio.litert;

import java.util.Arrays;

/** まとめて推論するモデル (ふつうは GPU) が対局中に失敗したとき、1 局面ずつのモデル (ふつうは CPU) で計算し直す。
 * 続けて FAILURE_LIMIT 回失敗したら、もう使えないとみなす */
final class BatchFallback {

    /** 続けて何回失敗したら、まとめて推論するモデルを使うのをやめるか */
    static final int FAILURE_LIMIT = 3;

    /** 推論する処理 */
    interface Inference {
        /** 推論する
         * @param start 推論を始める位置
         * @param count 局面の数
         * @return 先頭から count 個が各局面の結果 (失敗した場合は null)
         */
        float[] run(int start, int count);
    }

    /** 続けて失敗した回数 */
    private int failures = 0;

    /** まとめて推論し、失敗した局面だけを 1 局面ずつ計算し直す
     * @param batch まとめて推論する処理
     * @param single 1 局面ずつ推論する処理
     * @param start 推論を始める位置
     * @param count 局面の数
     * @return 結果 (両方で失敗した局面は NaN)
     */
    float[] run(Inference batch, Inference single, int start, int count) {
        final float[] output = call(batch, start, count);
        boolean failed = false;
        for (int i = 0; i < count; i++) {
            if (!Float.isFinite(output[i])) {
                failed = true;
                output[i] = call(single, start + i, 1)[0];
            }
        }
        failures = failed ? (failures + 1) : 0;
        return output;
    }

    /** 最後の推論で、まとめて推論するモデルが失敗したか
     * @return true: 失敗した
     */
    boolean failed() {
        return 0 < failures;
    }

    /** まとめて推論するモデルを、もう使わないほうがよいか
     * @return true: 続けて FAILURE_LIMIT 回失敗した
     */
    boolean isBroken() {
        return FAILURE_LIMIT <= failures;
    }

    /** 失敗した回数を 0 に戻す (モデルを作り直したとき) */
    void reset() {
        failures = 0;
    }

    /** 推論する。例外と、結果が足りない場合も失敗とする
     * @param inference 推論する処理
     * @param start 推論を始める位置
     * @param count 局面の数
     * @return count 個の結果 (失敗した場合は NaN)
     */
    private static float[] call(Inference inference, int start, int count) {
        float[] output = null;
        try {
            output = inference.run(start, count);
        } catch (RuntimeException e) {
            // 失敗として扱う (呼び出し元が failed() を見てログに出す)
        }
        if ((output != null) && (count <= output.length)) {
            return Arrays.copyOf(output, count);  // 余った枠は捨てる
        }
        final float[] nan = new float[count];
        Arrays.fill(nan, Float.NaN);
        return nan;
    }
}
