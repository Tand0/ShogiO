package com.github.tand0.shogio.tool;

import org.sqlite.SQLiteConfig;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/**
 * キーの順に並んだ複数の DB (mytable と turntable) を、前から一度だけ読んで 1 つにまとめる (k-way マージ)。
 * <p>
 * 結果は、{@link MyTimer#ATTACH_DATABASE} と {@link MyTimer#ATTACH_TURN_DATABASE} で
 * DB を 1 つずつ順に結合した場合と同じになる。
 * <ul>
 * <li>mytable: 同じ局面の win と los は、{@link MyTimer#INSERT_SQL} と同じ規則で、DB の順に足す
 *     (値が 1 は「回数なし」の印なので足さない。今の値が 1 なら、入れる値で置き換える)。</li>
 * <li>turntable: 同じ局面では、手数 (turn) が一番小さい行を残す。手数が同じなら、先の DB の行を残す。
 *     ただし、手数が分からない行 (棋譜ではない定跡) よりも、棋譜の行を優先する ({@link #isBetterTurn})。</li>
 * </ul>
 * SQL で結合すると、DB ごとに数 GB を並べ替え、同じ局面があるたびに主キーの B-tree のあちこちを読み書きする。
 * ここでは、どの DB も主キーの順に読み (並べ替えは要らない)、まとめた行をキーの順に追記するだけにする。
 */
public final class SortedDbMerge {

    /** 一度に書き込む行の数 */
    static final int BATCH = 10000;

    /** 何行ごとに進み具合を表示するか */
    static final long PRINT_EVERY = 10_000_000L;

    /** インスタンスは作らない */
    private SortedDbMerge() {
    }

    /**
     * まとめ方 (表ごとに違う)
     */
    private interface Combiner {
        /**
         * 同じ局面の値をまとめる
         * @param current 今までにまとめた値 (2 つ)。書き換える
         * @param next 次の DB の値 (2 つ)
         */
        void combine(long[] current, long[] next);
    }

    /** win と los を {@link MyTimer#INSERT_SQL} と同じ規則で足す */
    private static final Combiner SUM_WIN_LOS = (current, next) -> {
        current[0] = add(current[0], next[0]);
        current[1] = add(current[1], next[1]);
    };

    /**
     * 手数の行を、次の行で置き換えるか ({@link MyTimer#TURN_UPDATE_WHERE} と同じ条件)
     * @param current 今の行 (手数、総手数)
     * @param next 次の行 (手数、総手数)
     * @return 置き換えるなら true
     */
    static boolean isBetterTurn(long[] current, long[] next) {
        final boolean currentUnknown = current[1] <= MyTimer.UNKNOWN_TURN_MAX;
        final boolean nextUnknown = next[1] <= MyTimer.UNKNOWN_TURN_MAX;
        if (currentUnknown != nextUnknown) {
            return currentUnknown;  // 手数が分かる方 (棋譜) を残す
        }
        return next[0] < current[0];
    }

    /** 手数が小さい方を残す (同じなら先の値のまま)。手数が分からない行よりも、棋譜の行を優先する */
    private static final Combiner MIN_TURN = (current, next) -> {
        if (isBetterTurn(current, next)) {
            current[0] = next[0];
            current[1] = next[1];
        }
    };

    /**
     * {@link MyTimer#INSERT_SQL} の足し方 (値が 1 は「回数なし」の印)
     * @param now 今の値
     * @param add 入れる値
     * @return 足した値
     */
    static long add(long now, long add) {
        if (add == 1) {
            return now;
        }
        if (now == 1) {
            return add;
        }
        return now + add;
    }

    /**
     * 1 つの DB の読み込み位置
     */
    private static final class Cursor {
        /** DB の順番 (同じ局面では、小さい方を先にまとめる) */
        final int index;
        /** 読んでいる行 */
        final ResultSet rs;
        /** 今の行のキー */
        final long[] key = new long[4];
        /** 今の行の値 */
        final long[] value = new long[2];

        /**
         * @param index DB の順番
         * @param rs 読んでいる行
         */
        Cursor(int index, ResultSet rs) {
            this.index = index;
            this.rs = rs;
        }

        /**
         * 次の行を読む
         * @return 行があれば true
         * @throws SQLException 読めない場合
         */
        boolean next() throws SQLException {
            if (!rs.next()) {
                return false;
            }
            for (int i = 0; i < 4; i++) {
                key[i] = rs.getLong(i + 1);
            }
            value[0] = rs.getLong(5);
            value[1] = rs.getLong(6);
            return true;
        }
    }

    /**
     * キーの大小を比べる (SQLite の INTEGER と同じく、符号付きの 64 ビットで比べる)
     * @param a キー
     * @param b キー
     * @return a が小さければ負、同じなら 0、大きければ正
     */
    static int compareKey(long[] a, long[] b) {
        for (int i = 0; i < 4; i++) {
            final int c = Long.compare(a[i], b[i]);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    /**
     * 複数の DB を 1 つにまとめて、target に書き込む。
     * target には、空の mytable と turntable を作っておくこと。
     * @param target 書き込む先 (autoCommit は false にしておく)
     * @param sources まとめる DB (この順に足す)
     * @param timer 進み具合を表示する (null なら表示しない)
     * @return 書き込んだ行の数 (mytable、turntable)
     * @throws SQLException SQL の例外
     * @throws IOException まとめる DB が無い場合
     */
    public static long[] merge(Connection target, List<File> sources, MyTimer timer)
            throws SQLException, IOException {
        for (File source : sources) {
            if (!source.isFile()) {
                throw new IOException("結合する DB がありません: " + source);
            }
        }
        final List<Connection> conns = new ArrayList<>();
        try {
            final SQLiteConfig config = DBBase.readOnlyConfig();
            for (File source : sources) {
                conns.add(DriverManager.getConnection(DBBase.toReadOnlyUrl(source.getPath()),
                        config.toProperties()));
            }
            final long my = mergeTable(target, conns, "mytable", "win", "los", SUM_WIN_LOS, timer);
            final long turn = mergeTable(target, conns, "turntable", "turn", "max", MIN_TURN, timer);
            return new long[] {my, turn};
        } finally {
            for (Connection conn : conns) {
                conn.close();
            }
        }
    }

    /**
     * 1 つの表をまとめる
     * @param target 書き込む先
     * @param conns まとめる DB (この順に足す)
     * @param table 表の名前
     * @param col1 値の列 1
     * @param col2 値の列 2
     * @param combiner まとめ方
     * @param timer 進み具合を表示する (null なら表示しない)
     * @return 書き込んだ行の数
     * @throws SQLException SQL の例外
     */
    private static long mergeTable(Connection target, List<Connection> conns,
                                   String table, String col1, String col2,
                                   Combiner combiner, MyTimer timer) throws SQLException {
        // 主キーの順に読む。DB は主キーの順に書いてある (DBBase.writeSorted) ので、索引をたどっても前から順に読むことになる
        final String select = "SELECT key1, key2, key3, key4, " + col1 + ", " + col2
                + " FROM " + table + " ORDER BY key1, key2, key3, key4";
        final String insert = "INSERT INTO " + table + " (key1, key2, key3, key4, " + col1 + ", " + col2
                + ") VALUES (?, ?, ?, ?, ?, ?)";
        final List<Statement> stmts = new ArrayList<>();
        final PriorityQueue<Cursor> queue = new PriorityQueue<>((a, b) -> {
            final int c = compareKey(a.key, b.key);
            return (c != 0) ? c : Integer.compare(a.index, b.index);
        });
        final long start = System.currentTimeMillis();
        long count = 0;
        try (PreparedStatement ps = target.prepareStatement(insert)) {
            for (int i = 0; i < conns.size(); i++) {
                final Statement stmt = conns.get(i).createStatement();
                stmts.add(stmt);
                stmt.setFetchSize(BATCH);
                final Cursor cursor = new Cursor(i, stmt.executeQuery(select));
                if (cursor.next()) {
                    queue.add(cursor);
                }
            }
            final long[] key = new long[4];
            final long[] value = new long[2];
            int batch = 0;
            while (!queue.isEmpty()) {
                Cursor cursor = queue.poll();
                System.arraycopy(cursor.key, 0, key, 0, 4);
                value[0] = cursor.value[0];
                value[1] = cursor.value[1];
                advance(queue, cursor);
                // 同じ局面を、DB の順にまとめる (queue はキーが同じなら DB の順番で並ぶ)
                while (!queue.isEmpty() && (compareKey(queue.peek().key, key) == 0)) {
                    cursor = queue.poll();
                    combiner.combine(value, cursor.value);
                    advance(queue, cursor);
                }
                for (int i = 0; i < 4; i++) {
                    ps.setLong(i + 1, key[i]);
                }
                ps.setLong(5, value[0]);
                ps.setLong(6, value[1]);
                ps.addBatch();
                count++;
                if (BATCH <= ++batch) {
                    ps.executeBatch();
                    batch = 0;
                }
                if ((timer != null) && (count % PRINT_EVERY == 0)) {
                    System.out.println(stamp(timer, start) + " merge " + table + " rows=" + count);
                }
            }
            if (0 < batch) {
                ps.executeBatch();
            }
            target.commit();
        } finally {
            for (Statement stmt : stmts) {
                stmt.close();
            }
        }
        System.out.println(((timer != null) ? stamp(timer, start) + " ": "")
                + "merge " + table + " rows=" + count);
        return count;
    }

    /**
     * 読み込み位置を次の行に進め、まだ行があれば queue に戻す
     * @param queue 読み込み位置の queue
     * @param cursor 読み込み位置
     * @throws SQLException 読めない場合
     */
    private static void advance(PriorityQueue<Cursor> queue, Cursor cursor) throws SQLException {
        if (cursor.next()) {
            queue.add(cursor);
        }
    }

    /**
     * 今の時刻と、かかった時間の文字列
     * @param timer 時間を文字列にする
     * @param start 始めた時刻
     * @return 今の時刻と、かかった時間
     */
    private static String stamp(MyTimer timer, long start) {
        final long now = System.currentTimeMillis();
        return timer.getTime(now) + "elapsed=" + timer.getTimeDiff(now - start);
    }
}
