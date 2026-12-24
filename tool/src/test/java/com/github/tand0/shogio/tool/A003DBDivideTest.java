package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.TableDefine;

import org.junit.Assert;
import org.junit.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

/** A003DBDivide の、1 局だけの局面 (REMAIN) と 2 局以上の局面 (TOTAL) の振り分けのテスト */
public class A003DBDivideTest {

    /** 勝ち 1 局分 */
    private static final long W = TableDefine.ONE_WIN;
    /** 「数なし」の印 */
    private static final long L = TableDefine.ONE_LOS;

    /** 局面 (key1 で区別する) と、その win, los, turn
     * key1: 1=先手勝ち 1 局、2=後手勝ち 1 局、3=千日手 1 局、4=詰み (勝ち確定)、
     * 5=先手勝ち 2 局、6=1 勝 1 敗、7=初期局面 (turn=0) の 1 局、8=初期局面の 2 局
     */
    private static final long[][] ROWS = {
            {1, W, L, 5},
            {2, L, W, 5},
            {3, L, L, 5},
            {4, 1, 0, 5},
            {5, 2 * W, L, 5},
            {6, W, W, 5},
            {7, W, L, 0},
            {8, 2 * W, L, 0},
    };

    /** where 句で選ばれる局面の key1
     * @param where where 句
     * @return key1 の集合
     * @throws SQLException SQL の失敗
     */
    private static Set<Long> select(String where) throws SQLException {
        Set<Long> keys = new HashSet<>();
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
             Statement st = conn.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            for (long[] r : ROWS) {
                st.execute("INSERT INTO mytable VALUES (" + r[0] + ", 0, 0, 0, " + r[1] + ", " + r[2] + ")");
                st.execute("INSERT INTO turntable VALUES (" + r[0] + ", 0, 0, 0, " + r[3] + ", 10)");
            }
            try (ResultSet rs = st.executeQuery(MyTimer.SELECT_ALL_TABLE + where)) {
                while (rs.next()) {
                    keys.add(rs.getLong("key1"));
                }
            }
        }
        return keys;
    }

    /** 1 勝 1 敗 (ONE_WIN, ONE_WIN) は 2 局なので TOTAL に入る */
    @Test
    public void totalTest() throws SQLException {
        Assert.assertEquals(Set.of(5L, 6L, 8L), select(A003DBDivide.totalWhere()));
    }

    /** 1 局だけの局面は REMAIN に入る (2 局以上の初期局面 (turn=0) は TOTAL だけに入る) */
    @Test
    public void remainTest() throws SQLException {
        Assert.assertEquals(Set.of(1L, 2L, 3L, 4L, 7L), select(A003DBDivide.remainWhere()));
    }
}
