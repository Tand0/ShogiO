package com.github.tand0.shogio.util;

/** 最大手数 (これに達したら引き分け) と、そこから決まる手数の見込み。
 * 将棋サーバが送ってくる Max_Moves を使い、届かなければ選手権ルールの 320 手とみなす */
public final class MaxMoves {

    /** Max_Moves が分からないときの最大手数 (選手権ルール第 27 条第 3 項) */
    public static final int DEFAULT = 320;

    /** 最大手数が無い (手動の解析など、対局ではないとき) */
    public static final int NONE = 0;

    /** 将棋サーバの Game_Summary の項目 */
    public static final String KEY = "Max_Moves:";

    /** 1 局で自分が指す手の数の見込み。最大手数がこれより短い対局では、最大手数の半分にする */
    static final int EXPECTED_MY_MOVES = 45;

    /** 学習で「終盤」とみなし始める手数。最大手数がこれより短ければ、最大手数にする */
    static final int FULL_PROGRESS = 120;

    /** インスタンスは作らない */
    private MaxMoves() {
    }

    /** 最大手数を読む
     * @param value Max_Moves の値
     * @return 最大手数 (読めない場合や 0 以下の場合は DEFAULT)
     */
    public static int parse(String value) {
        if (value == null) {
            return DEFAULT;
        }
        try {
            final int moves = Integer.parseInt(value.trim());
            return (0 < moves) ? moves : DEFAULT;
        } catch (NumberFormatException e) {
            return DEFAULT;
        }
    }

    /** 1 局で自分が指す手の数の上限
     * @param maxMoves 最大手数
     * @return 最大手数の半分 (切り上げ)
     */
    public static int myMoves(int maxMoves) {
        return (maxMoves + 1) / 2;
    }

    /** 1 局で自分が指す手の数の見込み
     * @param maxMoves 最大手数
     * @return 手の数
     */
    public static int expectedMyMoves(int maxMoves) {
        return Math.min(EXPECTED_MY_MOVES, myMoves(maxMoves));
    }

    /** 学習で「終盤」とみなし始める手数
     * @param maxMoves 最大手数
     * @return 手数
     */
    public static int fullProgress(int maxMoves) {
        return Math.min(FULL_PROGRESS, maxMoves);
    }
}
