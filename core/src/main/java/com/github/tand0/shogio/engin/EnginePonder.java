package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;

/**
 * 相手の手番の間に読む (先読み、ponder) ことの要求。
 * 結果は返さない。エンジンに次の要求が来たら、すぐにやめる
 * @param addTableList 開始局面からの局面のリスト (最後が今の局面。相手の手番)
 * @param turn 今の局面の手数
 */
public record EnginePonder(List<? extends AbstractTable> addTableList, int turn) {
}
