package com.github.tand0.shogio.util;


/** 指し手の評価結果
 * @param win 先手勝数
 * @param los 先手負数
 */
public record EvalMoveResult(long win, long los) {}