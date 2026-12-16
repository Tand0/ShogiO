package com.github.tand0.shogio.util;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

/**
 * 高速化の前後で結果が変わらないことを確かめるテスト用の道具。
 * 乱数の種を固定した対局で局面を集め、計算結果をまとめて SHA-256 にする
 */
final class RegressionHelper {

    /** 使わない */
    private RegressionHelper() {
    }

    /** 結果を書き込む処理 */
    interface Writer {
        /**
         * 結果を書き込む
         * @param out 書き込み先
         * @throws IOException 書き込みに失敗した場合
         */
        void write(DataOutputStream out) throws IOException;
    }

    /**
     * 乱数の種を固定した対局で局面を集める (成った駒・持ち駒・後手番・王手の局面も入る)
     * @param games 対局の数
     * @param maxPly 1 局の最大の手数
     * @return 局面のリスト
     */
    static List<Table> randomTables(int games, int maxPly) {
        final List<Table> list = new ArrayList<>();
        for (int seed = 1; seed <= games; seed++) {
            final Random r = new Random(seed);
            Table t = new Table(null, 0);
            list.add(t);
            for (int ply = 0; ply < maxPly; ply++) {
                final List<AbstractTable> ch = t.createChild();
                if (ch.isEmpty() || ch.getFirst().table.equals(t)) {
                    break; // 詰み、または勝ち (玉を取れる・入玉宣言)
                }
                // 駒を取る手を選びやすくして、持ち駒の多い局面も作る
                Table next = ch.get(r.nextInt(ch.size())).table;
                for (int k = 0; k < 3; k++) {
                    final Table c = ch.get(r.nextInt(ch.size())).table;
                    if (c.getTegomaNum(0) + c.getTegomaNum(1) > t.getTegomaNum(0) + t.getTegomaNum(1)) {
                        next = c;
                        break;
                    }
                }
                t = next;
                list.add(t);
            }
        }
        return list;
    }

    /**
     * 書き込んだ結果の SHA-256 を求める
     * @param writer 結果を書き込む処理
     * @return SHA-256 (16 進数)
     */
    static String digest(Writer writer) {
        try {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                writer.write(out);
            }
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * long の配列を書き込む
     * @param out 書き込み先
     * @param values 配列
     * @throws IOException 書き込みに失敗した場合
     */
    static void writeLongs(DataOutputStream out, long[] values) throws IOException {
        out.writeInt(values.length);
        for (long v : values) {
            out.writeLong(v);
        }
    }
}
