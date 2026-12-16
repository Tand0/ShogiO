package com.github.tand0.shogio.tool;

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
    public void testLambda() {
        final long max = A005DBWrite.toProgressMax(100);  // 棋譜の局面
        Assert.assertEquals(A005DBWrite.LAMBDA_OPENING, A005DBWrite.searchLambda(-1, max), 1e-6f);
        Assert.assertEquals(A005DBWrite.LAMBDA_ENDING,
                A005DBWrite.searchLambda(A005DBWrite.PROGRESS_FULL_TURN, max), 1e-6f);
        Assert.assertTrue(A005DBWrite.searchLambda(60, max) < A005DBWrite.searchLambda(10, max));
        // 手数が分からない局面 (max=1) は終盤扱い
        Assert.assertEquals(A005DBWrite.LAMBDA_ENDING,
                A005DBWrite.searchLambda(0, A005DBWrite.toProgressMax(1)), 1e-6f);
    }

    /** 教師信号 = λ × 探索値 + (1 - λ) × 勝敗の勝率 */
    @Test
    public void testMix() {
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

    /** main() の select 文から探索値付きの select 文を作る */
    @Test
    public void testSelectWithSearch() {
        String sql = A005DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        Assert.assertTrue(sql.startsWith(A005DBWrite.SELECT_ALL_TABLE_WITH_SEARCH));
        Assert.assertTrue(sql.endsWith(" ORDER BY RANDOM();"));
    }

    /** 探索値の DB をアタッチして LEFT JOIN すると、探索値の無い局面は NULL になる */
    @Test
    public void testAttachAndJoin() throws Exception {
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

    /** 探索値の DB が total の学習データ (count.json) より新しい場合だけ作り直す
     * @throws Exception ファイルを作れない場合
     */
    @Test
    public void isSearchNewerTest() throws Exception {
        File search = tmp.newFile("mytable_total_search.db");
        java.nio.file.Path bin = tmp.newFolder("bin_mytable_total").toPath();
        Assert.assertFalse(A005DBWrite.isSearchNewer(search, bin));  // count.json が無い (どのみち作る)
        File count = bin.resolve(A005DBWrite.COUNT_FILE).toFile();
        Assert.assertTrue(count.createNewFile());
        Assert.assertTrue(count.setLastModified(1_000_000_000_000L));
        Assert.assertTrue(search.setLastModified(1_000_000_100_000L));
        Assert.assertTrue(A005DBWrite.isSearchNewer(search, bin));
        Assert.assertTrue(count.setLastModified(1_000_000_200_000L));
        Assert.assertFalse(A005DBWrite.isSearchNewer(search, bin));
        Assert.assertFalse(A005DBWrite.isSearchNewer(new File(search + ".none"), bin));
    }
}
