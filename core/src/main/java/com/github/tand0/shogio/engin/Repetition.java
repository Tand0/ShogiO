package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;

import java.util.ArrayList;
import java.util.List;

/** 千日手の判定。同じ局面 (盤、持ち駒、手番) が 4 回目になったら引き分け。
 * その間、片方の手が全部王手なら (連続王手の千日手)、王手をかけた側の負け */
final class Repetition {

    /** 千日手になる回数 */
    static final int LIMIT = 4;

    /** 判定の結果 */
    enum Result {
        /** 千日手ではない */ NONE,
        /** 引き分け */ DRAW,
        /** 後手の連続王手なので、先手の勝ち */ SENTE_WIN,
        /** 先手の連続王手なので、後手の勝ち */ GOTE_WIN
    }

    /** インスタンスは作らない */
    private Repetition() {
    }

    /** 最後の局面で千日手になったかを調べる
     * @param line 対局の始めからの局面 (最後が調べる局面)
     * @return 判定の結果
     */
    static Result judge(List<Table> line) {
        final Table last = line.getLast();
        int count = 0;
        for (Table table : line) {
            if (table.equals(last)) {
                count++;
            }
        }
        if (count < LIMIT) {
            return Result.NONE;
        }
        // 1 回目の局面の後で、手番側がいつも王手されていたか
        final boolean[] always = {true, true};
        for (Table table : line.subList(line.indexOf(last) + 1, line.size())) {
            always[table.getSide()] &= EngineExplorerPuct.isInCheck(table);
        }
        if (always[0]) {
            return Result.SENTE_WIN;
        }
        return always[1] ? Result.GOTE_WIN : Result.DRAW;
    }

    /** 次の手で千日手になるかを調べる
     * @param history 対局の始めから今までの局面
     * @param next 指した後の局面
     * @return 判定の結果
     */
    static Result judge(List<? extends AbstractTable> history, Table next) {
        final List<Table> line = tables(history);
        line.add(next);
        return judge(line);
    }

    /** 局面だけを取り出す
     * @param history 対局の始めから今までの局面
     * @return 局面 (書き換えてよい)
     */
    static List<Table> tables(List<? extends AbstractTable> history) {
        final List<Table> list = new ArrayList<>(history.size() + 1);
        for (AbstractTable x : history) {
            list.add(x.table);
        }
        return list;
    }
}
