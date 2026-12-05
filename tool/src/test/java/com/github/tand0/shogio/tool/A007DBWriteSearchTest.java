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

/** A007DBWrite の探索値を混ぜる処理のテスト */
public class A007DBWriteSearchTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 探索値を混ぜる割合は、序盤ほど大きい */
    @Test
    public void testLambda() {
        final long max = A007DBWrite.toProgressMax(100);  // 棋譜の局面
        Assert.assertEquals(A007DBWrite.LAMBDA_OPENING, A007DBWrite.searchLambda(-1, max), 1e-6f);
        Assert.assertEquals(A007DBWrite.LAMBDA_ENDING,
                A007DBWrite.searchLambda(A007DBWrite.PROGRESS_FULL_TURN, max), 1e-6f);
        Assert.assertTrue(A007DBWrite.searchLambda(60, max) < A007DBWrite.searchLambda(10, max));
        // 手数が分からない局面 (max=1) は終盤扱い
        Assert.assertEquals(A007DBWrite.LAMBDA_ENDING,
                A007DBWrite.searchLambda(0, A007DBWrite.toProgressMax(1)), 1e-6f);
    }

    /** 教師信号 = λ × 探索値 + (1 - λ) × 勝敗の勝率 */
    @Test
    public void testMix() {
        final long max = A007DBWrite.toProgressMax(100);
        final float lambda = A007DBWrite.searchLambda(30, max);
        Assert.assertEquals(lambda * 0.9f + (1 - lambda) * 0.4f,
                A007DBWrite.mixTarget(0.4f, 0.9f, 10, 3, 30, max), 1e-6f);
        // 探索値が無い場合はそのまま
        Assert.assertEquals(0.4f, A007DBWrite.mixTarget(0.4f, null, 10, 3, 30, max), 0f);
        Assert.assertEquals(0.4f, A007DBWrite.mixTarget(0.4f, Float.NaN, 10, 3, 30, max), 0f);
        // 勝敗が確定している局面 (win か los が 0) はそのまま
        Assert.assertEquals(1.0f, A007DBWrite.mixTarget(1.0f, 0.2f, 1, 0, 30, max), 0f);
        Assert.assertEquals(0.0f, A007DBWrite.mixTarget(0.0f, 0.8f, 0, 1, 30, max), 0f);
        // 探索値は 0.0～1.0 に収める
        Assert.assertEquals(lambda + (1 - lambda) * 0.4f,
                A007DBWrite.mixTarget(0.4f, 10.0f, 10, 3, 30, max), 1e-6f);
    }

    /** main() の select 文から探索値付きの select 文を作る */
    @Test
    public void testSelectWithSearch() {
        String sql = A007DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        Assert.assertTrue(sql.startsWith(A007DBWrite.SELECT_ALL_TABLE_WITH_SEARCH));
        Assert.assertTrue(sql.endsWith(" ORDER BY RANDOM();"));
    }

    /** 探索値の DB をアタッチして LEFT JOIN すると、探索値の無い局面は NULL になる */
    @Test
    public void testAttachAndJoin() throws Exception {
        File source = tmp.newFile("mytable_total.db");
        File search = new File(A006bDBSearch.toSearchDbPath(source.getAbsolutePath()));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            st.execute("INSERT INTO mytable VALUES (1, 2, 3, 4, 20, 2), (5, 6, 7, 8, 3, 30)");
            st.execute("INSERT INTO turntable VALUES (1, 2, 3, 4, 10, 80), (5, 6, 7, 8, 50, 80)");
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + search.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(A006bDBSearch.CREATE_SEARCH_TABLE_SQL);
            st.execute("INSERT INTO searchtable VALUES (1, 2, 3, 4, 0.25, 1)");
        }
        Map<Long, Double> result = new HashMap<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("ATTACH DATABASE '" + search.getAbsolutePath().replace("'", "''") + "' AS search");
            try (ResultSet rs = st.executeQuery(
                    A007DBWrite.toSelectWithSearch(MyTimer.SELECT_ALL_TABLE + ";"))) {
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
}
