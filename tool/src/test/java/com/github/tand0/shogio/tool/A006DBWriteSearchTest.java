package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.TableDefine;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

/** A006DBWrite の探索値を混ぜる処理のテスト */
public class A006DBWriteSearchTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 探索値を混ぜる割合は、序盤ほど大きい */
    @Test
    public void lambdaTest() {
        final long max = A006DBWrite.toProgressMax(100);  // 棋譜の局面
        Assert.assertEquals(A006DBWrite.LAMBDA_OPENING, A006DBWrite.searchLambda(-1, max), 1e-6f);
        Assert.assertEquals(A006DBWrite.LAMBDA_ENDING,
                A006DBWrite.searchLambda(A006DBWrite.PROGRESS_FULL_TURN, max), 1e-6f);
        Assert.assertTrue(A006DBWrite.searchLambda(60, max) < A006DBWrite.searchLambda(10, max));
        // 手数が分からない局面 (max=1) は終盤扱い
        Assert.assertEquals(A006DBWrite.LAMBDA_ENDING,
                A006DBWrite.searchLambda(0, A006DBWrite.toProgressMax(1)), 1e-6f);
    }

    /** 何局も指されていて探索値と勝敗が大きく食い違う局面は、勝敗の側に寄せる */
    @Test
    public void disagreeTest() {
        final long max = A006DBWrite.toProgressMax(100);
        final float lambda = A006DBWrite.searchLambda(30, max);
        final long win = 6 * TableDefine.ONE_WIN;  // 6 勝
        final long los = 44 * TableDefine.ONE_LOS;  // 重み付きで、合わせて 9 局分ほど
        // 食い違い (0.8 と 0.4): λ を半分にする
        final float half = lambda * A006DBWrite.DISAGREE_LAMBDA_SCALE;
        Assert.assertEquals(half * 0.8f + (1 - half) * 0.4f, A006DBWrite.mixTarget(0.4f, 0.8f, win, los, 30, max), 1e-6f);
        // 差が小さい (0.5 と 0.4): そのまま
        Assert.assertEquals(lambda * 0.5f + (1 - lambda) * 0.4f, A006DBWrite.mixTarget(0.4f, 0.5f, win, los, 30, max), 1e-6f);
        // 対局数が少ない: そのまま
        Assert.assertEquals(1.0f, A006DBWrite.disagreeScale(0.4f, 0.9f, 10, 3), 0f);
        Assert.assertEquals(A006DBWrite.DISAGREE_LAMBDA_SCALE, A006DBWrite.disagreeScale(0.4f, 0.9f, win, los), 0f);
    }

    /** 教師信号 = λ × 探索値 + (1 - λ) × 勝敗の勝率 */
    @Test
    public void mixTest() {
        final long max = A006DBWrite.toProgressMax(100);
        final float lambda = A006DBWrite.searchLambda(30, max);
        Assert.assertEquals(lambda * 0.9f + (1 - lambda) * 0.4f,
                A006DBWrite.mixTarget(0.4f, 0.9f, 10, 3, 30, max), 1e-6f);
        // 探索値が無い場合はそのまま
        Assert.assertEquals(0.4f, A006DBWrite.mixTarget(0.4f, null, 10, 3, 30, max), 0f);
        Assert.assertEquals(0.4f, A006DBWrite.mixTarget(0.4f, Float.NaN, 10, 3, 30, max), 0f);
        // 勝敗が確定している局面 (win か los が 0) はそのまま
        Assert.assertEquals(1.0f, A006DBWrite.mixTarget(1.0f, 0.2f, 1, 0, 30, max), 0f);
        Assert.assertEquals(0.0f, A006DBWrite.mixTarget(0.0f, 0.8f, 0, 1, 30, max), 0f);
        // 探索値は 0.0～1.0 に収める
        Assert.assertEquals(lambda + (1 - lambda) * 0.4f,
                A006DBWrite.mixTarget(0.4f, 10.0f, 10, 3, 30, max), 1e-6f);
    }

    /** 序盤の局面を除く条件。設定が無くても、手数 0 (定跡から入れた局面) は必ず除く */
    @Test
    public void skipOpeningWhereTest() throws Exception {
        Assert.assertEquals(" WHERE (15 < t.turn)", A006DBWrite.skipOpeningWhere(" 15 "));
        for (String none : new String[] {null, "", PropertyDefine.APP_DB_WRITE_SKIP_TURN, "0", "-1"}) {
            Assert.assertEquals(none, " WHERE (0 < t.turn)", A006DBWrite.skipOpeningWhere(none));
        }
        // config.properties に設定がある
        final java.util.Properties p = new java.util.Properties();
        try (var in = java.nio.file.Files.newInputStream(
                java.nio.file.Path.of("..", "app", "src", "main", "assets", "config.properties"))) {
            p.load(in);
        }
        Assert.assertEquals(" WHERE (15 < t.turn)",
                A006DBWrite.skipOpeningWhere(p.getProperty(PropertyDefine.APP_DB_WRITE_SKIP_TURN)));
    }

    /** 15 手目までの局面と、手数が分からない (0) 局面を除く。探索値を付けても、件数を数えても同じ */
    @Test
    public void skipOpeningSelectTest() throws Exception {
        final File source = tmp.newFile("mytable_total.db");
        final File search = new File(A004DBSearch.toSearchDbPath(source.getAbsolutePath()));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            st.execute("INSERT INTO mytable VALUES (1,0,0,0,20,2), (2,0,0,0,20,2), (3,0,0,0,20,2), (4,0,0,0,20,2)");
            st.execute("INSERT INTO turntable VALUES (1,0,0,0,0,1), (2,0,0,0,15,80), (3,0,0,0,16,80), (4,0,0,0,40,80)");
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + search.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(A004DBSearch.CREATE_SEARCH_TABLE_SQL);
            st.execute("INSERT INTO searchtable VALUES (1,0,0,0,0.5,1), (2,0,0,0,0.5,1), (3,0,0,0,0.5,1)");
        }
        checkSkip(source, search, A006DBWrite.skipOpeningWhere("15"), java.util.Set.of(3L, 4L), java.util.Set.of(3L));
        // 設定が無くても、手数 0 の局面 (1) は書き出さない
        checkSkip(source, search, A006DBWrite.skipOpeningWhere(null), java.util.Set.of(2L, 3L, 4L), java.util.Set.of(2L, 3L));
    }

    /** 条件を付けて読んだ局面を確かめる
     * @param source 局面の DB
     * @param search 探索値の DB
     * @param where 条件
     * @param expected 読めるはずの局面 (key1)
     * @param searched そのうち、探索値がある局面 (中盤の局面の書き出しで使う)
     */
    private static void checkSkip(File source, File search, String where, java.util.Set<Long> expected,
            java.util.Set<Long> searched) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("ATTACH DATABASE '" + search.getAbsolutePath().replace("'", "''") + "' AS search");
            final String sql = MyTimer.SELECT_ALL_TABLE + where + ";";
            final String joined = A006DBWrite.toSelectWithSearch(sql);
            for (String s : new String[] {sql, joined, A006DBWrite.toSearchedOnly(joined)}) {
                final java.util.Set<Long> found = new java.util.TreeSet<>();
                try (ResultSet rs = st.executeQuery(s)) {
                    while (rs.next()) {
                        found.add(rs.getLong("key1"));
                    }
                }
                Assert.assertEquals(s, s.contains("INNER JOIN search.") ? searched : expected, found);
            }
            try (ResultSet rs = st.executeQuery(MyTimer.COUNT_TABLE + where + ";")) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(expected.size(), rs.getLong(1));
            }
        }
    }

    /** 見誤りやすい局面は、勝敗を混ぜずに、探索値だけを教師信号にする */
    @Test
    public void searchTargetOnlyTest() throws Exception {
        final File dir = tmp.newFolder("bin_overlook");
        final A006DBWrite db = new A006DBWrite();
        db.setSearchTargetOnly(true);
        db.openForTest(dir.toPath(), 0.125f);
        final com.github.tand0.shogio.util.TableKey key = new com.github.tand0.shogio.util.TableKey(new com.github.tand0.shogio.util.Table(null, 0));
        db.createSaveData(null, null, key, 1, 1, 40, 120);
        db.close();
        final File[] files = dir.listFiles();
        Assert.assertNotNull(files);
        Assert.assertEquals(1, files.length);
        try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.FileInputStream(files[0]))) {
            final byte[] data = in.readAllBytes();
            Assert.assertEquals(A006DBWrite.RECORD_BYTES, data.length);
            final java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            Assert.assertEquals(0.125f, b.getFloat(A006DBWrite.INPUT_BYTES), 0f);
            Assert.assertEquals(A006DBWrite.getSampleWeight(10, 1), b.getFloat(A006DBWrite.INPUT_BYTES + 4), 0f);
        }
    }

    /** main() の select 文から探索値付きの select 文を作る */
    @Test
    public void selectWithSearchTest() {
        String sql = A006DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        Assert.assertTrue(sql.startsWith(A006DBWrite.SELECT_ALL_TABLE_WITH_SEARCH));
        Assert.assertTrue(sql.endsWith(" ORDER BY RANDOM();"));
    }

    /** 探索値の DB をアタッチして LEFT JOIN すると、探索値の無い局面は NULL になる */
    @Test
    public void attachAndJoinTest() throws Exception {
        File source = tmp.newFile("mytable_total.db");
        File search = new File(A004DBSearch.toSearchDbPath(source.getAbsolutePath()));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            st.execute("INSERT INTO mytable VALUES (1, 2, 3, 4, 20, 2), (5, 6, 7, 8, 3, 30)");
            st.execute("INSERT INTO turntable VALUES (1, 2, 3, 4, 10, 80), (5, 6, 7, 8, 50, 80)");
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + search.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(A004DBSearch.CREATE_SEARCH_TABLE_SQL);
            st.execute("INSERT INTO searchtable VALUES (1, 2, 3, 4, 0.25, 1)");
        }
        Map<Long, Double> result = new HashMap<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("ATTACH DATABASE '" + search.getAbsolutePath().replace("'", "''") + "' AS search");
            try (ResultSet rs = st.executeQuery(
                    A006DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"))) {
                while (rs.next()) {
                    double eval = rs.getDouble("seval");
                    Double value = rs.wasNull() ? null : eval;  // wasNull() は getDouble() の直後に呼ぶ
                    result.put(rs.getLong("key1"), value);
                    Assert.assertEquals(80, rs.getLong("max"));
                }
            }
        }
        Assert.assertEquals(2, result.size());
        Assert.assertEquals(0.25, result.get(1L), 1e-9);
        Assert.assertNull(result.get(5L));
    }

    /** WAL モードの DB を読み取り専用で開き、探索値の DB をアタッチしても、-wal と -shm を作らない */
    @Test
    public void readOnlyAttachTest() throws Exception {
        final File dir = tmp.newFolder("it's 100%25");
        final File source = new File(dir, "mytable_total.db");
        final File search = new File(A004DBSearch.toSearchDbPath(source.getAbsolutePath()));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath(),
                DBBase.bulkWriteConfig(null).toProperties());
             Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            st.execute("INSERT INTO mytable VALUES (1, 2, 3, 4, 20, 2)");
            st.execute("INSERT INTO turntable VALUES (1, 2, 3, 4, 10, 80)");
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + search.getAbsolutePath(),
                DBBase.bulkWriteConfig(null).toProperties());
             Statement st = c.createStatement()) {
            st.execute(A004DBSearch.CREATE_SEARCH_TABLE_SQL);
            st.execute("INSERT INTO searchtable VALUES (1, 2, 3, 4, 0.25, 1)");
        }
        try (Connection c = DriverManager.getConnection(DBBase.toReadOnlyUrl(source.getPath()),
                DBBase.readOnlyConfig().toProperties());
             Statement st = c.createStatement()) {
            st.execute(A006DBWrite.toAttachSql(search.getPath()));
            try (ResultSet rs = st.executeQuery(
                    A006DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"))) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(0.25, rs.getDouble("seval"), 1e-9);
            }
        }
        final String[] names = dir.list();
        Assert.assertNotNull(names);
        java.util.Arrays.sort(names);
        Assert.assertArrayEquals(new String[] {"mytable_total.db", "mytable_total_search.db"}, names);
    }

    /** 探索値の DB が total の学習データ (count.json) より新しい場合だけ作り直す
     * @throws Exception ファイルを作れない場合
     */
    @Test
    public void isAnyNewerTest() throws Exception {
        File search = tmp.newFile("mytable_total_search.db");
        java.nio.file.Path bin = tmp.newFolder("bin_mytable_total").toPath();
        Assert.assertFalse(A006DBWrite.isAnyNewer(java.util.List.of(search), bin));  // count.json が無い (どのみち作る)
        File count = bin.resolve(A006DBWrite.COUNT_FILE).toFile();
        Assert.assertTrue(count.createNewFile());
        Assert.assertTrue(count.setLastModified(1_000_000_000_000L));
        Assert.assertTrue(search.setLastModified(1_000_000_100_000L));
        Assert.assertTrue(A006DBWrite.isAnyNewer(java.util.List.of(search), bin));
        Assert.assertTrue(count.setLastModified(1_000_000_200_000L));
        Assert.assertFalse(A006DBWrite.isAnyNewer(java.util.List.of(search), bin));
        Assert.assertFalse(A006DBWrite.isAnyNewer(java.util.List.of(new File(search + ".none")), bin));
        // 読み込む DB (mytable_total.db) が新しくなった場合も作り直す
        File total = tmp.newFile("mytable_total.db");
        Assert.assertTrue(total.setLastModified(1_000_000_300_000L));
        Assert.assertTrue(A006DBWrite.isAnyNewer(java.util.List.of(total, search), bin));
    }

    /** 中盤の局面は、探索値がある局面だけを読む */
    @Test
    public void searchedOnlyTest() throws Exception {
        final String sql = A006DBWrite.toSearchedOnly(A006DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"));
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement st = conn.createStatement()) {
            st.execute("ATTACH DATABASE ':memory:' AS search");
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            st.execute("CREATE TABLE search.searchtable (key1, key2, key3, key4, eval, depth)");
            for (int i = 1; i <= 2; i++) {
                st.execute("INSERT INTO mytable VALUES (" + i + ", 0, 0, 0, 10, 1)");
                st.execute("INSERT INTO turntable VALUES (" + i + ", 0, 0, 0, 40, 90)");
            }
            st.execute("INSERT INTO search.searchtable VALUES (2, 0, 0, 0, 0.25, 1)");
            try (ResultSet rs = st.executeQuery(sql)) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(2, rs.getLong("key1"));
                Assert.assertEquals(0.25, rs.getDouble("seval"), 1e-6);
                Assert.assertFalse(rs.next());
            }
        }
    }
}
