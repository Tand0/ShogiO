package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;

/**
 * 将棋エンジンの戻り値
 * <p>
 * 継承できるように record から class に変更している。
 * accessor 名 (turn() など) は record 時代と同じにしてあるので、呼び出し側は変更不要。
 * </p>
 *
 * @param turn        手数
 * @param oldTable    移動前の局面テーブル
 * @param newTable    移動後の局面テーブル
 * @param cls         自身のクラス
 * @param displayList デバッグリスト
 * @param eval        先手勝率
 */
public record EngineResponse(int turn, Table oldTable, Table newTable, Class<?> cls,
                             List<? extends AbstractTable> displayList, float eval) {
    /**
     * 将棋エンジンの戻り値
     *
     * @param turn        手数
     * @param oldTable    移動前の局面テーブル
     * @param newTable    移動後の局面テーブル
     * @param cls         自身のクラス
     * @param displayList デバッグリスト。
     *                    null: 将棋サーバとの対戦処理の場合
     *                    non-null: GUIからの指示で要求された場合
     * @param eval        先手勝率。0.5f が中立。1.0f が先手勝率 100%、0.0f が先手負け率 100%
     */
    public EngineResponse {
    }

    /**
     * @return 手数
     */
    @Override
    public int turn() {
        return turn;
    }

    /**
     * @return 移動前の局面テーブル
     */
    @Override
    public Table oldTable() {
        return oldTable;
    }

    /**
     * @return 移動後の局面テーブル
     */
    @Override
    public Table newTable() {
        return newTable;
    }

    /**
     * @return 自身のクラス
     */
    @Override
    public Class<?> cls() {
        return cls;
    }

    /**
     * @return デバッグリスト (null: 将棋サーバとの対戦処理の場合)
     */
    @Override
    public List<? extends AbstractTable> displayList() {
        return displayList;
    }

    /**
     * @return 先手勝率
     */
    @Override
    public float eval() {
        return eval;
    }

    /**
     * 指し手の取得
     *
     * @return 指し手 (移動前または移動後の局面テーブルが null の場合は LOS)
     */
    public int te() {
        if ((oldTable == null) || (newTable == null)) {
            return TableDefine.LOS;
        }
        return oldTable.getNewTe(newTable);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if ((o == null) || (getClass() != o.getClass())) {
            return false;
        }
        EngineResponse that = (EngineResponse) o;
        return (turn == that.turn)
                && (Float.compare(eval, that.eval) == 0)
                && Objects.equals(oldTable, that.oldTable)
                && Objects.equals(newTable, that.newTable)
                && Objects.equals(cls, that.cls)
                && Objects.equals(displayList, that.displayList);
    }

    @NotNull
    @Override
    public String toString() {
        return getClass().getSimpleName() + "["
                + "turn=" + turn
                + ", oldTable=" + oldTable
                + ", newTable=" + newTable
                + ", cls=" + cls
                + ", displayList=" + displayList
                + ", eval=" + eval
                + "]";
    }
}
