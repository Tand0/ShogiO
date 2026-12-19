package com.github.tand0.shogio.tool;

import java.util.Arrays;
import java.util.Locale;

/**
 * 探索値 (手番側の勝率) の偏りを調べて補正する。
 * <p>
 * 探索値は、今の model で読んで一番良かった手の値なので、勝敗から作った勝率より平均が高くなる
 * (2026-12-20 の計測: 勝敗 約 0.50、探索値 約 0.54)。
 * そのまま教師信号に混ぜると「手番側は少し勝ちやすい」と余分に学習し、
 * その model でまた探索するので、学習を繰り返しても偏りが消えない。
 * </p>
 * <p>
 * 進行度ごとの区間に分けて、補正した探索値の平均が勝敗から作った勝率の平均と同じになるように
 * 補正量 d を決める。
 * </p>
 * <pre>
 *   補正した値 = s - d × 4 × s × (1 - s)
 * </pre>
 * s が 0.5 のときに d だけ動き、0.0 と 1.0 (勝敗が決まっている) では動かない。
 * |d| が 0.25 未満なら、探索値の大小の順番は変わらない。
 */
class SearchBias {
    /** 進行度 (0.0～1.0) の区間の数 */
    static final int BINS = 12;

    /** 補正量を決めるのに必要な局面数。区間がこれより少なければ全体の補正量を使い、全体でも少なければ補正しない */
    static final long MIN_COUNT = 1000;

    /** 補正量の絶対値の上限 (順番が変わらない 0.25 より小さくする) */
    static final double MAX_SHIFT = 0.2;

    /** 局面数 (最後の 1 つは全体) */
    private final long[] count = new long[BINS + 1];

    /** 学習の重みの合計 (最後の 1 つは全体) */
    private final double[] weightSum = new double[BINS + 1];

    /** 重み × 勝敗から作った勝率 の合計 (最後の 1 つは全体) */
    private final double[] resultSum = new double[BINS + 1];

    /** 重み × 探索値 の合計 (最後の 1 つは全体) */
    private final double[] searchSum = new double[BINS + 1];

    /** 重み × 4 × 探索値 × (1 - 探索値) の合計 (最後の 1 つは全体) */
    private final double[] slopeSum = new double[BINS + 1];

    /**
     * 進行度の区間を求める (進行度の決め方は A005DBWrite.searchLambda() と同じ)
     * @param turn 手数
     * @param max 総手数 (A005DBWrite.toProgressMax() の後の値。0 以下の場合は終盤扱い)
     * @return 区間の番号 (0～BINS - 1)
     */
    static int bin(long turn, long max) {
        final double progress = (max <= 0) ? 1.0 : Math.clamp((turn + 1) / (double) max, 0.0, 1.0);
        return Math.min(BINS - 1, (int) (progress * BINS));
    }

    /**
     * 1 局面を足す
     * @param result 勝敗から作った手番側の勝率
     * @param search 探索値 (手番側の勝率)
     * @param weight 学習の重み (学習で効く割合で平均するため)
     * @param turn 手数
     * @param max 総手数 (toProgressMax() の後の値)
     */
    void add(float result, float search, float weight, long turn, long max) {
        final double s = Math.clamp(search, 0.0f, 1.0f);
        for (int i : new int[] {bin(turn, max), BINS}) {
            count[i]++;
            weightSum[i] += weight;
            resultSum[i] += weight * result;
            searchSum[i] += weight * s;
            slopeSum[i] += weight * 4.0 * s * (1.0 - s);
        }
    }

    /**
     * 区間の補正量
     * @param bin 区間の番号 (BINS は全体)
     * @return 補正量 (正の値は、探索値が高すぎるので下げる)
     */
    double shift(int bin) {
        final int i = (count[bin] < MIN_COUNT) ? BINS : bin;
        if ((count[i] < MIN_COUNT) || (slopeSum[i] <= 0.0)) {
            return 0.0;
        }
        return Math.clamp((searchSum[i] - resultSum[i]) / slopeSum[i], -MAX_SHIFT, MAX_SHIFT);
    }

    /**
     * 探索値を補正する
     * @param search 探索値 (手番側の勝率)
     * @param turn 手数
     * @param max 総手数 (toProgressMax() の後の値)
     * @return 補正した探索値 (0.0～1.0)
     */
    float correct(float search, long turn, long max) {
        final double s = Math.clamp(search, 0.0f, 1.0f);
        return (float) Math.clamp(s - shift(bin(turn, max)) * 4.0 * s * (1.0 - s), 0.0, 1.0);
    }

    /**
     * 表示用
     * @return 区間ごとの局面数、勝敗の平均、探索値の平均、補正量
     */
    @Override
    public String toString() {
        final StringBuilder buff = new StringBuilder("探索値の偏りの補正 (手番側の勝率の平均)\n");
        for (int i = 0; i <= BINS; i++) {
            final double w = (weightSum[i] <= 0.0) ? 1.0 : weightSum[i];
            buff.append(String.format(Locale.ROOT, "  %s 局面数=%,d 勝敗=%.3f 探索値=%.3f 補正量=%+.3f%n",
                    (i == BINS) ? "全体       " : String.format(Locale.ROOT, "進行度%3d%%～", i * 100 / BINS),
                    count[i], resultSum[i] / w, searchSum[i] / w, -shift(i)));
        }
        return buff.toString();
    }

    /** 集計を空に戻す */
    void clear() {
        Arrays.fill(count, 0);
        Arrays.fill(weightSum, 0.0);
        Arrays.fill(resultSum, 0.0);
        Arrays.fill(searchSum, 0.0);
        Arrays.fill(slopeSum, 0.0);
    }
}
