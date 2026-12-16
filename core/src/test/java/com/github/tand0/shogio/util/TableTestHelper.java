package com.github.tand0.shogio.util;

/**
 * テスト用の補助。本体の高速な判定の答え合わせに使う、遅いけれど確かな判定を置く
 */
public final class TableTestHelper {

    /** インスタンスを作らない */
    private TableTestHelper() {
    }

    /** 王手のチェック (相手の全ての効きを作って調べる)
     * @param table 局面テーブル
     * @param side 手番 (0:先手, 1:後手)
     * @param all 局面テーブルのビットボード
     * @return side の王に王手が掛かっていれば true
     */
    public static boolean checkSelfMate(Table table, int side, AllBitboard all) {
        final int pos = table.getMyOu(side);
        return (all.getEffect(1 - side)[pos >> 6] & (1L << (pos & 63))) != 0;
    }

    /** toString() の 16 進 64 文字から TableKey を作る (TableKey.toString() の逆)
     * @param hex 16 進 64 文字
     * @return 主キー
     */
    public static TableKey fromHex(String hex) {
        if (hex.length() != 64) {
            throw new IllegalArgumentException("64 文字ではない: " + hex.length());
        }
        final long[] key = new long[4];
        for (int i = 0; i < 4; i++) {
            key[i] = Long.parseUnsignedLong(hex.substring(i * 16, i * 16 + 16), 16);
        }
        return new TableKey(key);
    }
}
