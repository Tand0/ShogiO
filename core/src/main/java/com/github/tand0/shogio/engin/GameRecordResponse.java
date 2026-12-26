package com.github.tand0.shogio.engin;

/**
 * 棋譜と消費時間の記録を GUI に渡す
 * @param fileName ファイル名 (20270503_100000.csa など)
 * @param csa CSA 標準棋譜形式の棋譜
 * @param auto true: 対局が終わったので自動で渡した、false: 利用者が保存を頼んだ
 */
public record GameRecordResponse(String fileName, String csa, boolean auto) {
}
