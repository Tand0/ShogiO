package com.github.tand0.shogio.util;

/**
 * 指し手と、Policy (指し手の確率分布) の番号を変換する。
 * <p>
 * 番号 = (x × 9 + y) × 27 + 動き方 (x, y は移動先のマス)。Policy の出力を [x][y][27] の形にしたときの並びと同じ。
 * 向きは、モデルの入力 (InputGen) と同じ向きにそろえる
 * (後手番なら上下反転し、左右反転したものと比べて小さい方を使う)。
 * </p>
 * 動き方:
 * <ul>
 * <li>0～9: 成らずに動く (DX, DY の順)</li>
 * <li>10～19: 成る (同じ順)</li>
 * <li>20～26: 持ち駒を打つ (歩、香、桂、銀、金、角、飛)</li>
 * </ul>
 */
public final class MoveLabel {

    /** 動く方向の数 (8 方向と、桂馬の 2 方向) */
    static final int DIRECTIONS = 10;

    /** 動き方の数 */
    public static final int KINDS = DIRECTIONS * 2 + 7;

    /** 番号の数 */
    public static final int SIZE = TableDefine.B_MAX * TableDefine.B_MAX * KINDS;

    /** 方向ごとの x の動き (最後の 2 つは桂馬) */
    private static final int[] DX = {0, 1, 1, 1, 0, -1, -1, -1, 1, -1};

    /** 方向ごとの y の動き (手番側から見て、前が負) */
    private static final int[] DY = {-1, -1, 0, 1, 1, 1, 0, -1, -2, -2};

    /** 局面テーブル */
    private final Table table;

    /** true: 上下反転する (後手番) */
    private final boolean flipY;

    /** true: 左右反転する */
    private final boolean flipX;

    /** コンストラクタ。1 つの局面で何手も変換するときのために、反転の向きを先に決めておく
     * @param table 指す前の局面
     */
    public MoveLabel(Table table) {
        this.table = table;
        this.flipY = table.getSide() != 0;
        // 入力 (InputGen.updateTable()) と必ず同じ向きになるように、同じメソッドで選ぶ
        final Table horizontal = Table.createNullTable();
        this.flipX = InputGen.normalize(
                table, this.flipY ? Table.createNullTable() : null, horizontal) == horizontal;
    }

    /** 指し手を番号にする
     * @param te 指し手 (この局面の手)
     * @return 番号 (0 ～ SIZE - 1)。番号にできない場合 (投了、宣言など) は -1
     */
    public int toIndex(int te) {
        if ((te == TableDefine.LOS) || (te == TableDefine.WIN)) {
            return -1;
        }
        final byte koma = Table.changeTeToKoma(te);
        final int newX = x(Table.changeTeToNewX(te));
        final int newY = y(Table.changeTeToNewY(te));
        final int kind;
        if (Table.changeTeToOldY(te) == TableDefine.BEAT) {
            kind = DIRECTIONS * 2 + (Table.getKomaOnly(koma) - TableDefine.pP);
        } else {
            final int oldX = Table.changeTeToOldX(te);
            final int oldY = Table.changeTeToOldY(te);
            final int direction = direction(newX - x(oldX), newY - y(oldY));
            if (direction < 0) {
                return -1;
            }
            final boolean promote = Table.isNariKoma(koma)
                    && !Table.isNariKoma(table.getKoma(oldX + oldY * TableDefine.B_MAX));
            kind = direction + (promote ? DIRECTIONS : 0);
        }
        return (newX * TableDefine.B_MAX + newY) * KINDS + kind;
    }

    /** 番号を指し手に戻す。合法手かは確かめない
     * @param index 番号
     * @return 指し手。その動きをする自分の駒が無い場合は LOS
     */
    public int toTe(int index) {
        final int kind = index % KINDS;
        final int square = index / KINDS;
        final int newX = x(square / TableDefine.B_MAX);  // 反転は 2 回で元に戻る
        final int newY = y(square % TableDefine.B_MAX);
        final int side = table.getSide();
        if (DIRECTIONS * 2 <= kind) {
            final byte koma = (byte) (kind - DIRECTIONS * 2 + TableDefine.pP);
            return (table.getTegoma(koma, side) == 0) ? TableDefine.LOS : Table.changeTeToInt(
                    Table.addSideKoma(koma, side), TableDefine.BEAT, TableDefine.BEAT, newX, newY);
        }
        final int direction = kind % DIRECTIONS;
        final int dx = this.flipX ? -DX[direction] : DX[direction];
        final int dy = this.flipY ? -DY[direction] : DY[direction];
        // 移動先から逆向きにたどり、最初に見つかった駒が動いた駒
        int oldX = newX - dx;
        int oldY = newY - dy;
        while ((0 <= oldX) && (oldX < TableDefine.B_MAX) && (0 <= oldY) && (oldY < TableDefine.B_MAX)) {
            final byte koma = table.getKoma(oldX + oldY * TableDefine.B_MAX);
            if (koma != TableDefine.pNull) {
                final boolean promote = DIRECTIONS <= kind;
                if ((Table.isSideKoma(koma) != side) || (promote && !canPromote(koma))) {
                    return TableDefine.LOS;
                }
                return Table.changeTeToInt(promote ? Table.addNariKoma(koma) : koma, oldX, oldY, newX, newY);
            }
            if (8 <= direction) {
                break;  // 桂馬は 1 回しか動けない
            }
            oldX -= dx;
            oldY -= dy;
        }
        return TableDefine.LOS;
    }

    /** 成れる駒か
     * @param koma 駒
     * @return true: 成れる
     */
    private static boolean canPromote(byte koma) {
        final byte only = Table.getKomaOnly(koma);
        return !Table.isNariKoma(koma) && (only != TableDefine.pG) && (only != TableDefine.pK);
    }

    /** x をモデルの入力の向きにする (もう一度呼ぶと元に戻る)
     * @param x x の位置
     * @return 向きをそろえた x の位置
     */
    private int x(int x) {
        return this.flipX ? (TableDefine.B_MAX - 1 - x) : x;
    }

    /** y をモデルの入力の向きにする (もう一度呼ぶと元に戻る)
     * @param y y の位置
     * @return 向きをそろえた y の位置
     */
    private int y(int y) {
        return this.flipY ? (TableDefine.B_MAX - 1 - y) : y;
    }

    /** 動いた量から方向の番号を求める
     * @param dx x の動き
     * @param dy y の動き
     * @return 方向の番号 (無ければ -1)
     */
    private static int direction(int dx, int dy) {
        if ((Math.abs(dx) == 1) && (dy == -2)) {
            return (dx == 1) ? 8 : 9;
        }
        if (((dx == 0) && (dy == 0)) || ((dx != 0) && (dy != 0) && (Math.abs(dx) != Math.abs(dy)))) {
            return -1;
        }
        for (int i = 0; i < 8; i++) {
            if ((DX[i] == Integer.signum(dx)) && (DY[i] == Integer.signum(dy))) {
                return i;
            }
        }
        return -1;
    }
}
