package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

/**
 * 終盤かどうかの判定。終盤だけ、探索エンジンが詰み確認係 (MateProver) を使う。
 * <p>
 * どちらかの玉が危ないとき (玉の周りに相手の利きが多いか、相手の持ち駒が多い) を終盤とする。
 * しきい値は、やねうら王との対局の棋譜で決めた (EndgameTest を参照)。
 * </p>
 */
public final class Endgame {
    /** 玉の周り 8 マスのうち、相手の利きがあるマスの数がこれ以上なら終盤 */
    static final int DANGER_SQUARES = 3;

    /** 相手の持ち駒 (歩以外) の数がこれ以上なら終盤 */
    static final int ENEMY_HAND = 3;

    /** 玉の周りに相手の利きがあり (1 マス以上)、相手の持ち駒 (歩以外) がこれ以上なら終盤 */
    static final int ENEMY_HAND_WITH_DANGER = 2;

    /** インスタンスは作らない */
    private Endgame() {
    }

    /**
     * 終盤か
     * @param table 局面
     * @return どちらかの玉が危なければ true
     */
    public static boolean isEndgame(Table table) {
        for (int side = 0; side < 2; side++) {
            if (isDangerous(kingDanger(table, side), handPieces(table, 1 - side))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 玉が危ないか (しきい値の判断だけ)
     * @param danger 玉の周り 8 マスのうち、相手の利きがあるマスの数
     * @param enemyHand 相手の持ち駒 (歩以外) の数
     * @return 危なければ true
     */
    static boolean isDangerous(int danger, int enemyHand) {
        final int handLimit = (0 < danger) ? ENEMY_HAND_WITH_DANGER : ENEMY_HAND;
        return (DANGER_SQUARES <= danger) || (handLimit <= enemyHand);
    }

    /**
     * 玉の周り 8 マスのうち、相手の利きがあるマスの数 (盤の外は数えない)
     * @param table 局面
     * @param side 玉の持ち主 (0:先手, 1:後手)
     * @return マスの数 (玉が盤上に無ければ 0)
     */
    static int kingDanger(Table table, int side) {
        final int ou = table.getMyOu(side);
        final int max = TableDefine.B_MAX;
        if ((ou < 0) || (max * max <= ou)) {
            return 0;
        }
        final int x = ou % max;
        final int y = ou / max;
        int count = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                final int nx = x + dx;
                final int ny = y + dy;
                if (((dx == 0) && (dy == 0)) || (nx < 0) || (max <= nx) || (ny < 0) || (max <= ny)) {
                    continue;
                }
                if (AllBitboard.isAttacked(table, nx + ny * max, 1 - side)) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 持ち駒 (歩以外) の数
     * @param table 局面
     * @param side 持ち主 (0:先手, 1:後手)
     * @return 枚数
     */
    static int handPieces(Table table, int side) {
        int sum = 0;
        for (byte koma = TableDefine.pL; koma <= TableDefine.pR; koma++) {
            sum += table.getTegoma(koma, side);
        }
        return sum;
    }
}
