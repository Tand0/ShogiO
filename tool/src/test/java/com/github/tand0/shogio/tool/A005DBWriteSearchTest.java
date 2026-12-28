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

/** A005DBWrite の探索値を混ぜる処理のテスト */
public class A005DBWriteSearchTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 探索値を混ぜる割合は、序盤ほど大きい */
    @Test
    public void lambdaTest() {
        final long max = A005DBWrite.toProgressMax(100);  // 棋譜の局面
        Assert.assertEquals(A005DBWrite.LAMBDA_OPENING, A005DBWrite.searchLambda(-1, max), 1e-6f);
        Assert.assertEquals(A005DBWrite.LAMBDA_ENDING,
                A005DBWrite.searchLambda(A005DBWrite.PROGRESS_FULL_TURN, max), 1e-6f);
        Assert.assertTrue(A005DBWrite.searchLambda(60, max) < A005DBWrite.searchLambda(10, max));
        // 手数が分からない局面 (max=1) は終盤扱い
        Assert.assertEquals(A005DBWrite.LAMBDA_ENDING,
                A005DBWrite.searchLambda(0, A005DBWrite.toProgressMax(1)), 1e-6f);
    }

    /** 何局も指されていて探索値と勝敗が大きく食い違う局面は、勝敗の側に寄せる */
    @Test
    public void disagreeTest() {
        final long max = A005DBWrite.toProgressMax(100);
        final float lambda = A005DBWrite.searchLambda(30, max);
        final long win = 6 * TableDefine.ONE_WIN;  // 6 勝
        final long los = 44 * TableDefine.ONE_LOS;  // 重み付きで、合わせて 9 局分ほど
        // 食い違い (0.8 と 0.4): λ を半分にする
        final float half = lambda * A005DBWrite.DISAGREE_LAMBDA_SCALE;
        Assert.assertEquals(half * 0.8f + (1 - half) * 0.4f, A005DBWrite.mixTarget(0.4f, 0.8f, win, los, 30, max), 1e-6f);
        // 差が小さい (0.5 と 0.4): そのまま
        Assert.assertEquals(lambda * 0.5f + (1 - lambda) * 0.4f, A005DBWrite.mixTarget(0.4f, 0.5f, win, los, 30, max), 1e-6f);
        // 対局数が少ない: そのまま
        Assert.assertEquals(1.0f, A005DBWrite.disagreeScale(0.4f, 0.9f, 10, 3), 0f);
        Assert.assertEquals(A005DBWrite.DISAGREE_LAMBDA_SCALE, A005DBWrite.disagreeScale(0.4f, 0.9f, win, los), 0f);
    }

    /** 教師信号 = λ × 探索値 + (1 - λ) × 勝敗の勝率 */
    @Test
    public void mixTest() {
        final long max = A005DBWrite.toProgressMax(100);
        final float lambda = A005DBWrite.searchLambda(30, max);
        Assert.assertEquals(lambda * 0.9f + (1 - lambda) * 0.4f,
                A005DBWrite.mixTarget(0.4f, 0.9f, 10, 3, 30, max), 1e-6f);
        // 探索値が無い場合はそのまま
        Assert.assertEquals(0.4f, A005DBWrite.mixTarget(0.4f, null, 10, 3, 30, max), 0f);
        Assert.assertEquals(0.4f, A005DBWrite.mixTarget(0.4f, Float.NaN, 10, 3, 30, max), 0f);
        // 勝敗が確定している局面 (win か los が 0) はそのまま
        Assert.assertEquals(1.0f, A005DBWrite.mixTarget(1.0f, 0.2f, 1, 0, 30, max), 0f);
        Assert.assertEquals(0.0f, A005DBWrite.mixTarget(0.0f, 0.8f, 0, 1, 30, max), 0f);
        // 探索値は 0.0～1.0 に収める
        Assert.assertEquals(lambda + (1 - lambda) * 0.4f,
                A005DBWrite.mixTarget(0.4f, 10.0f, 10, 3, 30, max), 1e-6f);
    }

    /** 序盤の局面を除く条件。設定が無ければ全部書き出す */
    @Test
    public void skipOpeningWhereTest() throws Exception {
        Assert.assertEquals(" WHERE (15 < t.turn)", A005DBWrite.skipOpeningWhere(" 15 "));
        Assert.assertEquals("", A005DBWrite.skipOpeningWhere(null));
        Assert.assertEquals("", A005DBWrite.skipOpeningWhere(""));
        Assert.assertEquals("", A005DBWrite.skipOpeningWhere(PropertyDefine.APP_DB_WRITE_SKIP_TURN));
        // config.properties に設定がある
        final java.util.Properties p = new java.util.Properties();
        try (var in = java.nio.file.Files.newInputStream(
                java.nio.file.Path.of("..", "app", "src", "main", "assets", "config.properties"))) {
            p.load(in);
        }
        Assert.assertEquals(" WHERE (15 < t.turn)",
                A005DBWrite.skipOpeningWhere(p.getProperty(PropertyDefine.APP_DB_WRITE_SKIP_TURN)));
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
            st.execute("INSERT INTO searchtable VALUES (2,0,0,0,0.5,1), (3,0,0,0,0.5,1)");
        }
        final String where = A005DBWrite.skipOpeningWhere("15");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("ATTACH DATABASE '" + search.getAbsolutePath().replace("'", "''") + "' AS search");
            final String sql = MyTimer.SELECT_ALL_TABLE + where + ";";
            for (String s : new String[] {sql, A005DBWrite.toSelectWithSearch(sql)}) {
                final java.util.Set<Long> found = new java.util.TreeSet<>();
                try (ResultSet rs = st.executeQuery(s)) {
                    while (rs.next()) {
                        found.add(rs.getLong("key1"));
                    }
                }
                Assert.assertEquals(s, java.util.Set.of(3L, 4L), found);
            }
            try (ResultSet rs = st.executeQuery(MyTimer.COUNT_TABLE + where + ";")) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(2, rs.getLong(1));
            }
        }
    }

    /** main() の select 文から探索値付きの select 文を作る */
    @Test
    public void selectWithSearchTest() {
        String sql = A005DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        Assert.assertTrue(sql.startsWith(A005DBWrite.SELECT_ALL_TABLE_WITH_SEARCH));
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
                    A005DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"))) {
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
            st.execute(A005DBWrite.toAttachSql(search.getPath()));
            try (ResultSet rs = st.executeQuery(
                    A005DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"))) {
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
        Assert.assertFalse(A005DBWrite.isAnyNewer(java.util.List.of(search), bin));  // count.json が無い (どのみち作る)
        File count = bin.resolve(A005DBWrite.COUNT_FILE).toFile();
        Assert.assertTrue(count.createNewFile());
        Assert.assertTrue(count.setLastModified(1_000_000_000_000L));
        Assert.assertTrue(search.setLastModified(1_000_000_100_000L));
        Assert.assertTrue(A005DBWrite.isAnyNewer(java.util.List.of(search), bin));
        Assert.assertTrue(count.setLastModified(1_000_000_200_000L));
        Assert.assertFalse(A005DBWrite.isAnyNewer(java.util.List.of(search), bin));
        Assert.assertFalse(A005DBWrite.isAnyNewer(java.util.List.of(new File(search + ".none")), bin));
        // 読み込む DB (mytable_total.db) が新しくなった場合も作り直す
        File total = tmp.newFile("mytable_total.db");
        Assert.assertTrue(total.setLastModified(1_000_000_300_000L));
        Assert.assertTrue(A005DBWrite.isAnyNewer(java.util.List.of(total, search), bin));
    }

    /** 中盤の局面は、探索値がある局面だけを読む */
    @Test
    public void searchedOnlyTest() throws Exception {
        final String sql = A005DBWrite.toSearchedOnly(A005DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"));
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
