package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.TableKey;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** A003DBDivide の、1 局だけの局面 (REMAIN) と 2 局以上の局面 (TOTAL) の振り分けのテスト */
public class A003DBDivideTest {

    /** 勝ち 1 局分 */
    private static final long W = TableDefine.ONE_WIN;
    /** 「数なし」の印 */
    private static final long L = TableDefine.ONE_LOS;

    /** 局面 (key1 で区別する) と、その win, los, turn
     * key1: 1=先手勝ち 1 局、2=後手勝ち 1 局、3=引き分け 1 局、4=詰み (勝ち確定)、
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

    /** 中盤の局面は、手数の範囲だけで選ぶ (勝った側か負けた側かでは選ばない)。勝敗が確定している局面 (4) は入れない */
    @Test
    public void middleTest() throws SQLException {
        Assert.assertEquals(Set.of(1L, 2L, 3L, 5L, 6L), select(A003DBDivide.middleWhere(5, 5)));
        Assert.assertEquals(Set.of(7L, 8L), select(A003DBDivide.middleWhere(0, 4)));
        Assert.assertEquals(Set.of(), select(A003DBDivide.middleWhere(6, 60)));
    }

    /** 間引きは、同じ局面なら必ず同じ結果になり、およそ 1/16 を選ぶ。推定用の局面の割合 (約 5%) も変わらない */
    @Test
    public void pickedTest() {
        int picked = 0;
        int validation = 0;
        final int all = 160_000;
        for (long i = 0; i < all; i++) {
            final long[] key = {i, i * 31, 7, i << 20};
            Assert.assertTrue(A003DBDivide.isPicked(key, 1));
            Assert.assertEquals(A003DBDivide.isPicked(key, 16), A003DBDivide.isPicked(key.clone(), 16));
            if (A003DBDivide.isPicked(key, 16)) {
                picked++;
                validation += A006DBWrite.isValidation(key) ? 1 : 0;
            }
        }
        Assert.assertEquals(all / 16.0, picked, all / 16.0 * 0.05);
        Assert.assertEquals(0.05, validation / (double) picked, 0.01);
    }

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 対局の途中の局面を集めた DB を作る。左右反転した局面も入れて、先手番にそろえたときに合算されるようにする
     * @param file 作る DB
     */
    private static void createAll(File file) throws SQLException {
        final Random random = new Random(3);
        final Set<TableKey> keys = new HashSet<>();
        for (int game = 0; game < 40; game++) {
            Table table = new Table(null, 0);
            for (int turn = 0; turn < 50; turn++) {
                keys.add(new TableKey(table));
                keys.add(new TableKey(table.flippingHorizontal(Table.createNullTable())));
                final List<TableInfo> children = new ArrayList<>(table.createChild());
                if (children.isEmpty()) {
                    break;
                }
                table = children.get(random.nextInt(children.size())).table;
            }
        }
        final long[] counts = {0, L, W, 2 * W};
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath())) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute(MyTimer.CREATE_TABLE_SQL);
                st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            }
            try (PreparedStatement ps1 = conn.prepareStatement(MyTimer.INSERT_SQL);
                 PreparedStatement ps2 = conn.prepareStatement(MyTimer.INSERT_TURN_SQL)) {
                for (TableKey key : keys) {
                    DBBase.setSQL(key.getKey(), ps1, ps2, counts[random.nextInt(4)], counts[random.nextInt(4)],
                            random.nextInt(60), 100 + random.nextInt(100));
                }
                ps1.executeBatch();
                ps2.executeBatch();
            }
            conn.commit();
        }
    }

    /** DB の全行を読む
     * @param file DB
     * @return 行を文字列にしたもの
     */
    private static List<String> rows(File file) throws SQLException {
        final List<String> result = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement st = conn.createStatement()) {
            for (String table : List.of("mytable", "turntable")) {
                try (ResultSet rs = st.executeQuery("SELECT * FROM " + table + " ORDER BY 1, 2, 3, 4")) {
                    while (rs.next()) {
                        final StringBuilder sb = new StringBuilder(table);
                        for (int c = 1; c <= 6; c++) {
                            sb.append(' ').append(rs.getLong(c));
                        }
                        result.add(sb.toString());
                    }
                }
            }
        }
        return result;
    }

    /** 1 つずつ作る (これまでの作り方)
     * @param from 読み込む DB
     * @param to 作る DB
     * @param where 選ぶ条件
     * @param middleDivide 中盤の局面を間引く割合の分母 (0 なら中盤ではない)
     */
    private static void runOne(File from, File to, String where, int middleDivide) throws Exception {
        final A003DBDivide db = new A003DBDivide();
        db.middleDivide = middleDivide;
        db.setLoadDB(new String[] {from.getPath()});
        db.setSaveDB(to.getPath());
        db.setSelectSql(MyTimer.SELECT_ALL_TABLE + where);
        db.setCountSql(MyTimer.COUNT_TABLE + where);
        db.run();
    }

    /** 1 回の読み込みでまとめて作った DB は、1 つずつ作った DB と同じ中身になる */
    @Test
    public void divideTest() throws Exception {
        // 設定ファイルを読まないようにする (設定に無いキーはそのまま返るので、パスをそのまま渡せる)
        final java.lang.reflect.Field props = MyPropertiesAccess.class.getDeclaredField("properties");
        props.setAccessible(true);
        final Object before = props.get(null);
        props.set(null, new java.util.Properties());
        try {
            final File all = new File(tmp.getRoot(), "all.db");
            createAll(all);
            final File oneRemain = new File(tmp.getRoot(), "one_remain.db");
            final File oneTotal = new File(tmp.getRoot(), "one_total.db");
            final File oneMiddle = new File(tmp.getRoot(), "one_middle.db");
            runOne(all, oneRemain, A003DBDivide.remainWhere(), 0);
            runOne(all, oneTotal, A003DBDivide.totalWhere(), 0);
            runOne(oneRemain, oneMiddle, A003DBDivide.middleWhere(20, 40), 3);
            //
            final File remain = new File(tmp.getRoot(), "remain.db");
            final File total = new File(tmp.getRoot(), "total.db");
            final File middle = new File(tmp.getRoot(), "middle.db");
            Assert.assertTrue(middle.createNewFile());  // 古い DB があれば置き換える
            new A003DBDivide().divide(all, remain, total, middle, 3, 20, 40);
            Assert.assertEquals(rows(oneRemain), rows(remain));
            Assert.assertEquals(rows(oneTotal), rows(total));
            Assert.assertEquals(rows(oneMiddle), rows(middle));
            //
            // 確かめたいことがデータに入っている (合算された局面と、選ばれた中盤の局面)
            Assert.assertTrue(rows(remain).size() + rows(total).size() < rows(all).size());
            Assert.assertTrue(100 < rows(middle).size());
            // 続きの処理が「作り直さなくてよい」とみなす
            Assert.assertTrue(MyTimer.isUpToDate(remain, List.of(all)));
            Assert.assertTrue(MyTimer.isUpToDate(total, List.of(all)));
            Assert.assertTrue(MyTimer.isUpToDate(middle, List.of(remain)));
            Assert.assertFalse(MyTimer.tempDbOf(middle).exists());
        } finally {
            props.set(null, before);
        }
    }
}
