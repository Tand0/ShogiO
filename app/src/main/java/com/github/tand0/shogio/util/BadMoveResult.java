package com.github.tand0.shogio.util;

import java.util.List;

/** 悪手の学習用の結果
 * @param tableList 悪手として学習させる手テーブルのリスト
 * @param win 先手勝数
 * @param los 先手負数
 */
public record BadMoveResult(List<AbstractTable> tableList, long win, long los) {}