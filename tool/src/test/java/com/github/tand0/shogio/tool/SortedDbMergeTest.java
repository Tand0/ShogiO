package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** SortedDbMerge (k-way マージ) のテスト */
public class SortedDbMergeTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /**
     * 元の DB を作る。行はわざとばらばらの順に入れる (読む側が主キーの順に読めることを確かめる)
     * @param file DB
     * @param rnd 乱数
     * @param rows 行の数
     * @throws SQLException SQL の例外
     */
    private static void makeSource(File file, Random rnd, int rows) throws SQLException {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath())) {
            conn.setAutoCommit(false);
            try (Statement stmt = conn.createStatement()) {
                new MyTimer().createSQL(stmt);
            }
            try (PreparedStatement my = conn.prepareStatement(
                    "INSERT OR IGNORE INTO mytable VALUES (?, ?, ?, ?, ?, ?)");
                 PreparedStatement turn = conn.prepareStatement(
                         "INSERT OR IGNORE INTO turntable VALUES (?, ?, ?, ?, ?, ?)")) {
                for (int i = 0; i < rows; i++) {
                    // キーは少ない種類から選び、DB の間で同じ局面がよく重なるようにする (負の値も入れる)
                    final long[] key = {rnd.nextInt(3) - 1, rnd.nextInt(4), rnd.nextInt(5) - 2,
                            (rnd.nextBoolean() ? Long.MIN_VALUE + rnd.nextInt(3) : rnd.nextInt(6))};
                    for (int k = 0; k < 4; k++) {
                        my.setLong(k + 1, key[k]);
                        turn.setLong(k + 1, key[k]);
                    }
                    // 値 1 (「回数なし」の印) をよく出す
                    my.setLong(5, rnd.nextInt(3) == 0 ? 1 : rnd.nextInt(5) * 2 + 2);
                    my.setLong(6, rnd.nextInt(3) == 0 ? 1 : rnd.nextInt(5) * 2 + 2);
                    my.addBatch();
                    // 手数は同じ値がよく重なるようにする (同じなら先の DB の行が残ること)
                    turn.setLong(5, rnd.nextInt(3));
                    // 総手数 1 以下は「手数が分からない」印なので、よく出す
                    turn.setLong(6, rnd.nextInt(3) == 0 ? rnd.nextInt(2) : rnd.nextInt(1000));
                    turn.addBatch();
                }
                my.executeBatch();
                turn.executeBatch();
            }
            conn.commit();
        }
    }

    /**
     * 前のやり方 (SQL の ATTACH で 1 つずつ結合する) で作る
     * @param target 作る DB
     * @param sources 元の DB
     * @throws SQLException SQL の例外
     */
    private static void attachBySql(File target, List<File> sources) throws SQLException {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + target.getAbsolutePath());
             Statement stmt = conn.createStatement()) {
            new MyTimer().createSQL(stmt);
            for (File source : sources) {
                stmt.executeUpdate("ATTACH DATABASE '" + source.getAbsolutePath() + "' AS a");
                stmt.executeUpdate(MyTimer.ATTACH_DATABASE);
                stmt.executeUpdate(MyTimer.ATTACH_TURN_DATABASE);
                stmt.executeUpdate("DETACH DATABASE a");
            }
        }
    }

    /**
     * k-way マージで作る
     * @param target 作る DB
     * @param sources 元の DB
     * @throws SQLException SQL の例外
     * @throws IOException 元の DB が無い場合
     */
    private static void mergeByJava(File target, List<File> sources) throws SQLException, IOException {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + target.getAbsolutePath())) {
            conn.setAutoCommit(false);
            try (Statement stmt = conn.createStatement()) {
                new MyTimer().createSQL(stmt);
            }
            SortedDbMerge.merge(conn, sources, new MyTimer());
        }
    }

    /**
     * 表の中身を主キーの順に読む
     * @param file DB
     * @param table 表の名前
     * @return 行 (キー 4 つと値 2 つ)
     * @throws SQLException SQL の例外
     */
    private static List<String> dump(File file, String table) throws SQLException {
        final List<String> rows = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM " + table + " ORDER BY key1, key2, key3, key4")) {
            while (rs.next()) {
                rows.add(rs.getLong(1) + "," + rs.getLong(2) + "," + rs.getLong(3) + "," + rs.getLong(4)
                        + "=" + rs.getLong(5) + "," + rs.getLong(6));
            }
        }
        return rows;
    }

    /** 1 つの局面の手数だけを入れた DB を作る
     * @param row 手数と総手数
     * @return DB
     */
    private File turnSource(long[] row) throws Exception {
        final File f = tmp.newFile();
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
             Statement stmt = conn.createStatement()) {
            new MyTimer().createSQL(stmt);
            stmt.executeUpdate("INSERT INTO mytable VALUES (1, 2, 3, 4, 10, 1)");
            stmt.executeUpdate("INSERT INTO turntable VALUES (1, 2, 3, 4, " + row[0] + ", " + row[1] + ")");
        }
        return f;
    }

    /** 3 つの行をどの順番で入れても、SQL (INSERT と ATTACH) でも Java でも、同じ行が残る
     * @param expected 残る行
     * @param rows 入れる行 (手数と総手数)
     */
    private void assertTurn(String expected, long[]... rows) throws Exception {
        final int[][] orders = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
        for (int[] order : orders) {
            final List<File> sources = new ArrayList<>();
            final File byInsert = tmp.newFile();
            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + byInsert.getAbsolutePath());
                 Statement stmt = conn.createStatement()) {
                new MyTimer().createSQL(stmt);
                try (PreparedStatement ps = conn.prepareStatement(MyTimer.INSERT_TURN_SQL)) {
                    for (int i : order) {
                        sources.add(turnSource(rows[i]));
                        final long[] values = {1, 2, 3, 4, rows[i][0], rows[i][1]};
                        for (int k = 0; k < values.length; k++) {
                            ps.setLong(k + 1, values[k]);
                        }
                        ps.executeUpdate();
                    }
                }
            }
            final File bySql = tmp.newFile();
            attachBySql(bySql, sources);
            final File byJava = tmp.newFile();
            mergeByJava(byJava, sources);
            for (File f : List.of(byInsert, bySql, byJava)) {
                Assert.assertEquals(java.util.Arrays.toString(order), List.of("1,2,3,4=" + expected), dump(f, "turntable"));
            }
        }
    }

    /** 定跡 (手数 0、総手数 1) よりも棋譜の手数を優先する。棋譜どうしは小さい方を残す */
    @Test
    public void knownTurnFirstTest() throws Exception {
        final long[] book = {0, 1};
        assertTurn("18,90", book, new long[] {20, 100}, new long[] {18, 90});
        // 棋譜の初期局面 (0 手目) は、手数が分からない印ではない
        assertTurn("0,120", book, new long[] {0, 120}, new long[] {4, 80});
        // 定跡にしか無い
        assertTurn("0,1", book, book, book);
    }

    /** 前のやり方 (SQL の ATTACH) と同じ中身になる */
    @Test
    public void sameAsAttachTest() throws Exception {
        for (int seed = 0; seed < 5; seed++) {
            final Random rnd = new Random(seed);
            final List<File> sources = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final File f = tmp.newFile();
                makeSource(f, rnd, 300);
                sources.add(f);
            }
            // 空の DB も混ぜる
            final File empty = tmp.newFile();
            makeSource(empty, rnd, 0);
            sources.add(2, empty);
            //
            final File bySql = tmp.newFile();
            attachBySql(bySql, sources);
            final File byJava = tmp.newFile();
            mergeByJava(byJava, sources);
            for (String table : List.of("mytable", "turntable")) {
                final List<String> expected = dump(bySql, table);
                Assert.assertFalse(expected.isEmpty());
                Assert.assertEquals("seed=" + seed + " " + table, expected, dump(byJava, table));
            }
        }
    }

    /**
     * WAL モードの DB (A001DBCreate が作る年ごとの DB) を結合しても、-wal と -shm が残らない。
     * フォルダの名前に、URL で特別な意味を持つ文字があっても読める
     */
    @Test
    public void noWalFilesTest() throws Exception {
        final File dir = tmp.newFolder("棋譜 100%25#1");
        final Random rnd = new Random(1);
        final List<File> sources = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final File f = new File(dir, "source" + i + ".db");
            makeSource(f, rnd, 100);
            try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("PRAGMA journal_mode=WAL")) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals("wal", rs.getString(1));
            }
            sources.add(f);
        }
        final File target = tmp.newFile();
        mergeByJava(target, sources);
        Assert.assertFalse(dump(target, "mytable").isEmpty());
        // 元の DB 以外のファイルが増えていない
        final String[] names = dir.list();
        Assert.assertNotNull(names);
        Arrays.sort(names);
        Assert.assertArrayEquals(new String[] {"source0.db", "source1.db", "source2.db"}, names);
    }

    /** 足し方は INSERT_SQL と同じ (値 1 は「回数なし」の印) */
    @Test
    public void addTest() {
        Assert.assertEquals(5, SortedDbMerge.add(5, 1));
        Assert.assertEquals(4, SortedDbMerge.add(1, 4));
        Assert.assertEquals(1, SortedDbMerge.add(1, 1));
        Assert.assertEquals(9, SortedDbMerge.add(5, 4));
    }

    /** 結合する DB が無いときは例外にする */
    @Test(expected = IOException.class)
    public void missingSourceTest() throws Exception {
        mergeByJava(tmp.newFile(), List.of(new File(tmp.getRoot(), "none.db")));
    }
}
