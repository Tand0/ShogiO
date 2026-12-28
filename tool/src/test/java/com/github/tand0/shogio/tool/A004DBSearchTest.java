package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.engin.EngineExplorerMinMax;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.TensoInterface;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** A004DBSearch のテスト (モデルを使わない部分) */
public class A004DBSearchTest {

    /** 駒の価値 (添字は Table.getKomaNari() の値) */
    private static final int[] KOMA_VALUE = {
            0, 1, 3, 4, 5, 6, 8, 10, 0, 6, 6, 6, 6, 0, 10, 12,
    };

    /** 駒得から先手勝率を返す評価関数 (モデルの代わり) */
    private static final TensoInterface MATERIAL = table -> {
        int diff = 0;
        for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
            byte koma = table.getKoma(pos);
            if (koma == TableDefine.pNull) {
                continue;
            }
            int v = KOMA_VALUE[Table.getKomaNari(koma)];
            diff += (Table.isSideKoma(koma) == 0) ? v : -v;
        }
        for (byte k = TableDefine.pP; k <= TableDefine.pR; k++) {
            diff += KOMA_VALUE[k] * (table.getTegoma(k, 0) - table.getTegoma(k, 1));
        }
        return 0.5f + diff / 100f;
    };

    /** 保存先の DB の名前 */
    @Test
    public void searchDbPathTest() {
        Assert.assertEquals("E:/a/mytable_total_search.db",
                A004DBSearch.toSearchDbPath("E:/a/mytable_total.db"));
        Assert.assertEquals("/x/y_search.db", A004DBSearch.toSearchDbPath("/x/y"));
    }

    /** 名前を .old に変えて残す (前の .old は置き換える)
     * @throws IOException ファイルを作れない場合
     */
    @Test
    public void moveToOldTest() throws IOException {
        File dir = java.nio.file.Files.createTempDirectory("moveToOld").toFile();
        File db = new File(dir, "a.db");
        File old = new File(dir, "a.db.old");
        try {
            java.nio.file.Files.writeString(db.toPath(), "new");
            java.nio.file.Files.writeString(old.toPath(), "older");
            Assert.assertEquals(old, A004DBSearch.moveToOld(db));
            Assert.assertFalse(db.exists());
            Assert.assertEquals("new", java.nio.file.Files.readString(old.toPath()));
        } finally {
            Assert.assertTrue(old.delete());
            Assert.assertTrue(dir.delete());
        }
    }

    /** 作りかけの DB は、ソースか model の方が新しければ使わない
     * @throws IOException ファイルを作れない場合
     */
    @Test
    public void isStaleTempTest() throws IOException {
        File temp = File.createTempFile("search", ".db.tmp");
        File source = File.createTempFile("A004DBSearch", ".java");
        File model = File.createTempFile("saved_model", ".pb");
        try {
            Assert.assertTrue(temp.setLastModified(1_000_000_100_000L));
            Assert.assertTrue(source.setLastModified(1_000_000_000_000L));
            Assert.assertTrue(model.setLastModified(1_000_000_000_000L));
            Assert.assertFalse(A004DBSearch.isStaleTemp(temp, source, model));  // 続きから探索する
            Assert.assertTrue(model.setLastModified(1_000_000_200_000L));
            Assert.assertTrue(A004DBSearch.isStaleTemp(temp, source, model));   // model が新しい
            Assert.assertTrue(model.setLastModified(1_000_000_000_000L));
            Assert.assertTrue(source.setLastModified(1_000_000_200_000L));
            Assert.assertTrue(A004DBSearch.isStaleTemp(temp, source, model));   // ソースが新しい
            Assert.assertEquals(new File("m", "saved_model.pb"), A004DBSearch.savedModelFile("m"));
        } finally {
            Assert.assertTrue(temp.delete());
            Assert.assertTrue(source.delete());
            Assert.assertTrue(model.delete());
        }
    }

    /** 元の DB が新しくなったときは、探索値の DB を作りかけに戻して続きから探索する。
     * 作りかけの DB は model より新しくなる (探索済みの局面を消さない)
     * @throws IOException ファイルを作れない場合
     */
    @Test
    public void reopenAsTempTest() throws IOException {
        File dir = java.nio.file.Files.createTempDirectory("reopen").toFile();
        File db = new File(dir, "mytable_total_search.db");
        File temp = MyTimer.tempDbOf(db);
        File model = new File(dir, "saved_model.pb");
        File source = new File(dir, "A004DBSearch.java");
        try {
            java.nio.file.Files.writeString(db.toPath(), "searched");
            java.nio.file.Files.writeString(temp.toPath(), "old temp");
            java.nio.file.Files.writeString(model.toPath(), "m");
            java.nio.file.Files.writeString(source.toPath(), "s");
            Assert.assertTrue(db.setLastModified(1_000_000_000_000L));
            Assert.assertTrue(model.setLastModified(1_000_000_100_000L));  // 探索した後に学習した
            Assert.assertTrue(source.setLastModified(1_000_000_000_000L));
            A004DBSearch.reopenAsTemp(db, temp);
            Assert.assertFalse(db.exists());
            Assert.assertEquals("searched", java.nio.file.Files.readString(temp.toPath()));
            Assert.assertFalse(A004DBSearch.isStaleTemp(temp, source, model));  // 続きから探索する
        } finally {
            for (File f : new File[] {db, temp, model, source}) {
                java.nio.file.Files.deleteIfExists(f.toPath());
            }
            Assert.assertTrue(dir.delete());
        }
    }

    /** 探索値を手番側の勝率にする (詰みの ±10 は 0.0 / 1.0 にする) */
    /** ソースが探索値の DB より新しいかの判定
     * @throws IOException ファイルを作れない場合
     */
    @Test
    public void isSourceNewerTest() throws IOException {
        File db = File.createTempFile("search", ".db");
        File source = File.createTempFile("A004DBSearch", ".java");
        try {
            Assert.assertTrue(db.setLastModified(1_000_000_000_000L));
            Assert.assertTrue(source.setLastModified(1_000_000_100_000L));
            Assert.assertTrue(A004DBSearch.isSourceNewer(db, source));  // ソースの方が新しい
            Assert.assertTrue(db.setLastModified(1_000_000_200_000L));
            Assert.assertFalse(A004DBSearch.isSourceNewer(db, source)); // DB の方が新しい
            Assert.assertFalse(A004DBSearch.isSourceNewer(db, new File(source + ".none")));
        } finally {
            Assert.assertTrue(db.delete());
            Assert.assertTrue(source.delete());
        }
    }

    @Test
    public void sideToMoveRateTest() {
        Table sente = new Table(null, 0);
        Table gote = new Table(sente, Table.changeTeStringToInt("+7776FU"));
        Assert.assertEquals(0.7f, A004DBSearch.toSideToMoveRate(0.7f, sente), 1e-6f);
        Assert.assertEquals(0.3f, A004DBSearch.toSideToMoveRate(0.7f, gote), 1e-6f);
        Assert.assertEquals(1.0f, A004DBSearch.toSideToMoveRate(EngineExplorerMinMax.MAX_VALUE, sente), 0f);
        Assert.assertEquals(0.0f, A004DBSearch.toSideToMoveRate(EngineExplorerMinMax.MIN_VALUE, sente), 0f);
        Assert.assertEquals(0.0f, A004DBSearch.toSideToMoveRate(EngineExplorerMinMax.MAX_VALUE, gote), 0f);
    }

    /** 駒をただで取れる局面は、探索値が静的な評価より手番側に良くなる */
    @Test
    public void searchFindsCaptureTest() {
        // 先手の角道に後手の飛車がただで置いてある局面 (先手番)
        Table table = new Table("sfen lnsgkgsnl/9/ppppppppp/9/9/2P6/PP1PPPPPP/1B3r1R1/LNSGKGSNL b - 1");
        float staticRate = A004DBSearch.toSideToMoveRate(MATERIAL.runCompiledModel(table), table);
        EngineExplorerMinMax engine = A004DBSearch.createEngine(MATERIAL, 2, 10, 20000);
        Float rate = A004DBSearch.searchOne(engine, table, 30);
        Assert.assertNotNull(rate);
        Assert.assertTrue("static=" + staticRate + " search=" + rate, staticRate < rate);
    }

    /** DB に入っている形 (TableKey から作った局面) でも探索できる */
    @Test
    public void searchFromKeyTest() {
        Table init = new Table(null, 0);
        Table fromKey = new TableKey(new TableKey(init).getKey()).createTable();
        EngineExplorerMinMax engine = A004DBSearch.createEngine(MATERIAL, 1, 10, 20000);
        Float rate = A004DBSearch.searchOne(engine, fromKey, 0);
        Assert.assertNotNull(rate);
        Assert.assertTrue(0f <= rate && rate <= 1f);
    }

    /** Windows のパスの変換 (Linux のときだけ /mnt/x/ にする) */
    @Test
    public void localPathTest() {
        final boolean isLinux = System.getProperty("os.name", "").toLowerCase().contains("linux");
        Assert.assertEquals(isLinux ? "/mnt/e/assets/result/a.db" : "E:/assets/result/a.db",
                MyPropertiesAccess.toLocalPath("E:/assets/result/a.db"));
        Assert.assertEquals("/tmp/a.db", MyPropertiesAccess.toLocalPath("/tmp/a.db"));
        Assert.assertNull(MyPropertiesAccess.toLocalPath(null));
    }

    /** 引数の解析 */
    @Test(expected = IllegalArgumentException.class)
    public void unknownArgTest() {
        new A004DBSearch().parseArgs(new String[] {"foo=1"});
    }

    /** 探索する局面は、win と los がどちらも 0 より大きい局面だけ (詰み手順の局面は読まない) */
    @Test
    public void selectTargetSqlTest() throws Exception {
        try (java.sql.Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite::memory:");
             java.sql.Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            st.execute("INSERT INTO mytable VALUES (1, 0, 0, 0, 10, 1), (2, 0, 0, 0, 1, 0),"
                    + " (3, 0, 0, 0, 0, 1), (4, 0, 0, 0, 1, 10)");
            st.execute("INSERT INTO turntable VALUES (1, 0, 0, 0, 5, 80), (2, 0, 0, 0, 79, 80),"
                    + " (3, 0, 0, 0, 79, 80), (4, 0, 0, 0, 6, 80)");
            java.util.Set<Long> keys = new java.util.TreeSet<>();
            try (java.sql.ResultSet rs = st.executeQuery(A004DBSearch.SELECT_TARGET_SQL)) {
                while (rs.next()) {
                    keys.add(rs.getLong("key1"));
                }
            }
            Assert.assertEquals(java.util.Set.of(1L, 4L), keys);
        }
    }

    /** 手番側がもう詰んでいる (指せる手が無い) 局面は、探索せずに手番側の勝率 0.0 を返す (fail にしない) */
    @Test
    public void searchMatedTest() {
        // 後手玉 1一、先手の金 1二 (歩 1三 が守る)。後手番で指せる手が無い
        Table table = new Table("sfen 8k/8G/8P/9/9/9/9/9/K8 w - 1");
        Assert.assertTrue(table.createChild().isEmpty());
        EngineExplorerMinMax engine = A004DBSearch.createEngine(MATERIAL, 2, 10, 20000);
        Assert.assertEquals(0.0f, A004DBSearch.searchOne(engine, table, 80), 0f);
    }

    /** 手番側がすぐ勝てる (相手の玉を取れる) 局面は、探索せずに手番側の勝率 1.0 を返す (fail にしない) */
    @Test
    public void searchWinTest() {
        // 先手の飛車 1八 から後手玉 1一 を取れる。先手番
        Table table = new Table("sfen 8k/9/9/9/9/9/9/8R/K8 b - 1");
        EngineExplorerMinMax engine = A004DBSearch.createEngine(MATERIAL, 2, 10, 20000);
        Assert.assertEquals(1.0f, A004DBSearch.searchOne(engine, table, 80), 0f);
    }

    /** 標準では total と中盤の局面の両方を読む (中盤の設定が無ければ total だけ)。db= も受け付ける */
    @Test
    public void defaultDbsTest() {
        Assert.assertEquals(List.of(PropertyDefine.APP_DB_TOTAL, PropertyDefine.APP_DB_MIDDLE),
                A004DBSearch.defaultDbs(true));
        Assert.assertEquals(List.of(PropertyDefine.APP_DB_TOTAL), A004DBSearch.defaultDbs(false));
        new A004DBSearch().parseArgs(new String[] {"db=" + PropertyDefine.APP_DB_MIDDLE});
    }
}
