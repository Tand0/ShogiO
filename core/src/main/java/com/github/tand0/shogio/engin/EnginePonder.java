package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MaxMoves;

import java.util.List;

/**
 * 相手の手番の間に読む (先読み、ponder) ことの要求。
 * 結果は返さない。エンジンに次の要求が来たら、すぐにやめる
 * @param addTableList 開始局面からの局面のリスト (最後が今の局面。相手の手番)
 * @param turn 今の局面の手数
 * @param maxMoves 最大手数。達したら引き分け (無ければ MaxMoves.NONE)
 */
public record EnginePonder(List<? extends AbstractTable> addTableList, int turn, int maxMoves) {

    /** 最大手数が無い要求
     * @param addTableList 開始局面からの局面のリスト
     * @param turn 今の局面の手数
     */
    public EnginePonder(List<? extends AbstractTable> addTableList, int turn) {
        this(addTableList, turn, MaxMoves.NONE);
    }
}
