package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.TensoInterface;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

/** 見誤りやすい局面を選ぶ処理のテスト */
public class A005DBOverlookTest {
    /** 作業フォルダ */
    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    /** 局面ごとに違う値を返す、でたらめな評価関数 (先手の勝率) */
    private static final TensoInterface FAKE = table -> {
        final long h = A006DBWrite.hash(new TableKey(table).getKey());
        return (h >>> 40) / (float) (1L << 24);
    };

    /** 元の局面を作る */
    private static A005DBOverlook.Row row(Table table, long turn) {
        return new A005DBOverlook.Row(new TableKey(table).getKey(), turn, 100);
    }

    /** 先手番では先手の勝率が一番高い手、後手番では一番低い手の後の局面を選ぶ */
    @Test
    public void selectBestTest() {
        final Table sente = new Table(null, 0);
        final Table gote = new Table(sente, Table.changeTeStringToInt("+7776FU"));
        // まとめて評価しても、局面ごとに選ぶ
        final List<A005DBOverlook.Row> result = A005DBOverlook.selectBest(List.of(row(sente, 40), row(gote, 41)), FAKE);
        Assert.assertEquals(2, result.size());
        int i = 0;
        for (Table parent : new Table[] {sente, gote}) {
            Table best = null;
            for (AbstractTable child : parent.createChild()) {
                final float v = FAKE.runCompiledModel(child.table);
                if ((best == null) || ((i == 0) ? (FAKE.runCompiledModel(best) < v) : (v < FAKE.runCompiledModel(best)))) {
                    best = child.table;
                }
            }
            Assert.assertArrayEquals(new InputGen().createInputGenKey(new TableKey(best)).getKey(), result.get(i).key());
            Assert.assertEquals(41 + i, result.get(i).turn());
            Assert.assertEquals(100, result.get(i).max());
            // 学習データと同じ向き (先手番) にそろっている
            Assert.assertEquals(0, new TableKey(result.get(i).key()).createTable().getSide());
            i++;
        }
    }

    /** 詰んでいる局面と、すぐ勝てる局面は飛ばす */
    @Test
    public void selectBestSkipTest() {
        final Table mated = new Table("sfen 8k/8G/8P/9/9/9/9/9/K8 w - 1");
        final Table win = new Table("sfen 8k/9/9/9/9/9/9/8R/K8 b - 1");
        Assert.assertEquals(List.of(), A005DBOverlook.selectBest(List.of(row(mated, 80), row(win, 80)), FAKE));
    }

    /** DB から読み、選んだ局面を保存する。A004DBSearch が読む条件にも合う */
    @Test
    public void selectDbTest() throws Exception {
        final File middle = tmp.newFile("mytable_middle.db");
        final File save = new File(tmp.getRoot(), "mytable_overlook.db");
        int count = 0;
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + middle.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            for (AbstractTable child : new Table(null, 0).createChild()) {
                final long[] k = new InputGen().createInputGenKey(new TableKey(child.table)).getKey();
                final String key = k[0] + "," + k[1] + "," + k[2] + "," + k[3];
                count += st.executeUpdate("INSERT OR IGNORE INTO mytable VALUES (" + key + ",10,1)");
                st.executeUpdate("INSERT OR IGNORE INTO turntable VALUES (" + key + ",40,90)");
            }
        }
        new A005DBOverlook().select(middle, save, FAKE, 4);
        Assert.assertFalse(MyTimer.tempDbOf(save).exists());
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + save.getAbsolutePath());
             Statement st = c.createStatement()) {
            int rows = 0;
            try (ResultSet rs = st.executeQuery(A004DBSearch.SELECT_TARGET_SQL)) {
                while (rs.next()) {
                    rows++;
                    Assert.assertEquals(1, rs.getInt("win"));
                    Assert.assertEquals(1, rs.getInt("los"));
                    Assert.assertEquals(41, rs.getInt("turn"));
                    Assert.assertEquals(90, rs.getInt("max"));
                }
            }
            Assert.assertTrue("rows=" + rows, (0 < rows) && (rows <= count));
        }
    }

    /** WSL で動かすときは、動かすクラスを環境変数で渡す */
    @Test
    public void wslCommandTest() {
        Assert.assertEquals(List.of("wsl.exe", "-e", "env", "SEARCH_CLASS=com.github.tand0.shogio.tool.A005DBOverlook",
                "bash", A004DBSearch.WSL_SCRIPT, "limit=10"), A005DBOverlook.buildWslCommand(new String[] {"limit=10"}));
        Assert.assertEquals("10", A005DBOverlook.argOf(new String[] {"LIMIT=10"}, "limit"));
        Assert.assertNull(A005DBOverlook.argOf(new String[] {"limit=10"}, "db"));
    }
}
