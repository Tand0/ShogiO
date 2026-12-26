package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 手入力の対局で使う、指し手の道具。指し手は CSA 形式の文字列 (+7776FU) で扱う
 */
public final class HandMoves {
    /** 段の漢字 */
    private static final String RANKS = "一二三四五六七八九";

    /** 筋の全角数字 */
    private static final String FILES = "１２３４５６７８９";

    /** 成った駒と、成る前の駒 (歩・角・飛だけ。銀・桂・香の不成は createChild() に入っている) */
    private static final List<String[]> PROMOTED = List.of(
            new String[]{"TO", "FU"}, new String[]{"UM", "KA"}, new String[]{"RY", "HI"});

    /** 作らせない */
    private HandMoves() {
    }

    /** 相手が指せる手の一覧。
     * Table.createChild() は歩・角・飛の不成を作らない (不利にしかならないため) が、
     * 相手が指してくることはあるので、ここで足す。
     * 入玉宣言できる局面でも、相手は宣言せずに指し続けられるので、指し手を返す
     * @param table 局面
     * @return CSA 形式の指し手
     */
    public static Set<String> legal(Table table) {
        final Set<String> moves = new LinkedHashSet<>();
        for (AbstractTable child : table.createChildWithoutDeclare()) {
            final String move = Table.changeTeIntToString(table.getNewTe(child.table));
            moves.add(move);
            if (!isPromotion(table, move)) {
                continue;
            }
            for (String[] pair : PROMOTED) {
                final boolean noWayOut = pair[1].equals("FU")
                        && (move.charAt(4) == (move.startsWith("+") ? '1' : '9'));
                if (move.endsWith(pair[0]) && !noWayOut) {
                    moves.add(move.substring(0, 5) + pair[1]);
                }
            }
        }
        return moves;
    }

    /** 指した後の局面
     * @param table 局面
     * @param move CSA 形式の指し手
     * @return 指した後の局面
     */
    public static Table apply(Table table, String move) {
        return new Table(table, Table.changeTeStringToInt(move));
    }

    /** 動かす前の駒
     * @param table 指す前の局面
     * @param move CSA 形式の指し手 (打つ手ではないこと)
     * @return 駒
     */
    private static byte oldKoma(Table table, String move) {
        return table.getKoma((move.charAt(1) - '1') + ((move.charAt(2) - '1') * TableDefine.B_MAX));
    }

    /** 駒を打つ手か
     * @param move CSA 形式の指し手
     * @return 打つ手なら true
     */
    private static boolean isDrop(String move) {
        return move.startsWith("00", 1);
    }

    /** この手で駒が成るか
     * @param table 指す前の局面
     * @param move CSA 形式の指し手
     * @return 成るなら true
     */
    private static boolean isPromotion(Table table, String move) {
        return !isDrop(move)
                && !Table.isNariKoma(oldKoma(table, move))
                && Table.isNariKoma(Table.changeStringToKoma(move.charAt(5), move.charAt(6)));
    }

    /** 画面に出す指し手 (例: ▲７六歩(77)、△８八角成(22)、△８八角不成(22)、▲５五角打)
     * @param table 指す前の局面
     * @param move CSA 形式の指し手
     * @return 漢字の指し手
     */
    public static String describe(Table table, String move) {
        final StringBuilder text = new StringBuilder(move.startsWith("+") ? "▲" : "△");
        text.append(FILES.charAt(move.charAt(3) - '1')).append(RANKS.charAt(move.charAt(4) - '1'));
        if (isDrop(move)) {
            return text.append(Table.getKomaToKanji(
                    Table.changeStringToKoma(move.charAt(5), move.charAt(6)))).append("打").toString();
        }
        final byte old = oldKoma(table, move);
        text.append(Table.getKomaToKanji(old));
        if (isPromotion(table, move)) {
            text.append("成");
        } else if (canPromote(old, move)) {
            text.append("不成");
        }
        return text.append('(').append(move, 1, 3).append(')').toString();
    }

    /** 成ることもできる手か (敵陣に出入りする、まだ成っていない駒)
     * @param old 動かす前の駒
     * @param move CSA 形式の指し手
     * @return 成ることもできるなら true
     */
    private static boolean canPromote(byte old, String move) {
        final byte only = Table.getKomaOnly(old);
        if (Table.isNariKoma(old) || (only == TableDefine.pG) || (only == TableDefine.pK)) {
            return false;
        }
        final int from = move.charAt(2) - '0';
        final int to = move.charAt(4) - '0';
        return move.startsWith("+") ? (Math.min(from, to) <= 3) : (7 <= Math.max(from, to));
    }
}
