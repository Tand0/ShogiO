package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

/** DBBase の、select 文の読み込みの途中経過を表示する仕組みのテスト */
public class DBBaseProgressTest {

    /** ORDER BY がある場合だけ、ORDER BY の前に WHERE 句で関数を入れる */
    @Test
    public void withProgressTest() {
        Assert.assertEquals(MyTimer.SELECT_ALL_TABLE + " WHERE " + DBBase.PROGRESS_FUNCTION + "(m.key1) ORDER BY RANDOM();",
                DBBase.withProgress(MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();"));
        Assert.assertEquals(A005DBWrite.SELECT_ALL_TABLE_WITH_SEARCH
                        + " WHERE " + DBBase.PROGRESS_FUNCTION + "(m.key1) ORDER BY RANDOM();",
                DBBase.withProgress(A005DBWrite.SELECT_ALL_TABLE_WITH_SEARCH + " ORDER BY RANDOM();"));
        //
        // ORDER BY が無い場合と、WHERE が既にある場合はそのまま
        final String noOrder = MyTimer.SELECT_ALL_TABLE + " WHERE (10 < (win + los))";
        Assert.assertEquals(noOrder, DBBase.withProgress(noOrder));
        Assert.assertEquals(MyTimer.SELECT_ALL_TABLE, DBBase.withProgress(MyTimer.SELECT_ALL_TABLE));
        final String whereOrder = MyTimer.SELECT_ALL_TABLE + " WHERE (10 < win) ORDER BY RANDOM();";
        Assert.assertEquals(whereOrder, DBBase.withProgress(whereOrder));
    }

    /** 件数 */
    private static final int N = 500;

    /** mytable と turntable に N 行入れたメモリ上の DB を作る
     * @return 接続
     * @throws SQLException 作れなかった場合
     */
    private static Connection createDb() throws SQLException {
        final Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE mytable (key1 INTEGER, key2 INTEGER, key3 INTEGER, key4 INTEGER,"
                    + " win INTEGER, los INTEGER, PRIMARY KEY (key1, key2, key3, key4))");
            st.execute("CREATE TABLE turntable (key1 INTEGER, key2 INTEGER, key3 INTEGER, key4 INTEGER,"
                    + " turn INTEGER, max INTEGER, PRIMARY KEY (key1, key2, key3, key4))");
            for (int i = 0; i < N; i++) {
                st.execute("INSERT INTO mytable VALUES (" + i + ", 0, 0, 0, 1, 2)");
                st.execute("INSERT INTO turntable VALUES (" + i + ", 0, 0, 0, 3, 4)");
            }
        }
        return conn;
    }

    /** ORDER BY RANDOM() の結果 (全行) は変わらない */
    @Test
    public void executeQueryWithProgressTest() throws SQLException {
        final DBBase db = new DBBase() {
            @Override
            public void createSaveData(com.github.tand0.shogio.util.MainDatabase base,
                                       java.sql.PreparedStatement ps1, java.sql.PreparedStatement ps2,
                                       com.github.tand0.shogio.util.TableKey tableKey,
                                       long win, long los, long turn, long max) {
                // EMPTY (テストでは使わない)
            }
        };
        try (Connection conn = createDb();
             Statement st = conn.createStatement()) {
            final Set<Long> keys = new HashSet<>();
            try (ResultSet rs = db.executeQueryWithProgress(st, MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();", N)) {
                while (rs.next()) {
                    keys.add(rs.getLong("key1"));
                }
            } finally {
                db.endQueryProgress(st);
            }
            Assert.assertEquals(N, keys.size());
        }
    }

    /** 関数は行ごとに呼ばれ、1 行目が返る前に全行を読んでいる */
    @Test
    public void queryProgressCountTest() throws SQLException {
        try (Connection conn = createDb();
             Statement st = conn.createStatement()) {
            final DBBase.QueryProgress progress = new DBBase.QueryProgress(N, "test");
            org.sqlite.Function.create(conn, DBBase.PROGRESS_FUNCTION, progress);
            try (ResultSet rs = st.executeQuery(DBBase.withProgress(MyTimer.SELECT_ALL_TABLE + " ORDER BY RANDOM();"))) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(N, progress.getCount());
            }
        }
    }
}
