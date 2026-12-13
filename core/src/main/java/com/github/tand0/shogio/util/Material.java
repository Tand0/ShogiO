package com.github.tand0.shogio.util;

import static com.github.tand0.shogio.util.TableDefine.B_MAX;

/** 駒の損得 (駒割り) を計算する。
 * 学習の教師信号に、駒の損得から見た勝率を混ぜるために使う
 */
public final class Material {

    /** 駒の価値 (歩を 1 とする)。添字は 成り情報付きの駒の種類 (koma &amp; 0xF)。
     * 0:空白, 1:歩, 2:香, 3:桂, 4:銀, 5:金, 6:角, 7:飛, 8:玉 (数えない),
     * 9:と, 10:成香, 11:成桂, 12:成銀, 13:(なし), 14:馬, 15:竜
     */
    private static final int[] VALUE = {
            0, 1, 4, 4, 6, 7, 9, 11, 0,
            7, 7, 7, 7, 0, 12, 14
    };

    /** 駒の損得を勝率に直すときの尺度。
     * 飛車 1 枚 (11) 得で約 0.75、角 1 枚 (9) 得で約 0.71、歩 1 枚得で約 0.52 になる
     */
    public static final double SCALE = 10.0;

    /** インスタンスは作らない */
    private Material() {
    }

    /** 駒の価値を取得する
     * @param koma 駒 (手番の情報が付いていても良い)
     * @return 駒の価値 (空白と玉は 0)
     */
    public static int value(byte koma) {
        return VALUE[koma & 0xF];
    }

    /** 先手から見た駒の損得を計算する (盤上の駒 + 持ち駒。玉は数えない)
     * @param table 局面テーブル
     * @return 先手の駒の価値の合計 - 後手の駒の価値の合計
     */
    public static int score(Table table) {
        int sum = 0;
        for (int pos = 0; pos < B_MAX * B_MAX; pos++) {
            final byte koma = table.getKoma(pos);
            if (koma == TableDefine.pNull) {
                continue;
            }
            final int v = value(koma);
            sum += (Table.isSideKoma(koma) == 0) ? v : -v;
        }
        for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
            final int v = value(koma);
            sum += v * (table.getTegoma(koma, 0) - table.getTegoma(koma, 1));
        }
        return sum;
    }

    /** 駒の損得から見た先手の勝率
     * @param table 局面テーブル
     * @return 先手の勝率 (駒の損得が無い場合は 0.5)
     */
    public static double senteRate(Table table) {
        return 1.0 / (1.0 + Math.exp(-score(table) / SCALE));
    }
}
