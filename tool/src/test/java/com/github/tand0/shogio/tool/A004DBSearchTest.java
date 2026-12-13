package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.engin.EngineExplorerMinMax;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.TensoInterface;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.IOException;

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
    public void testSearchDbPath() {
        Assert.assertEquals("E:/a/mytable_total_search.db",
                A004DBSearch.toSearchDbPath("E:/a/mytable_total.db"));
        Assert.assertEquals("/x/y_search.db", A004DBSearch.toSearchDbPath("/x/y"));
    }

    /** 探索値を手番側の勝率にする (詰みの ±10 は 0.0 / 1.0 にする) */
    /** ソースが探索値の DB より新しいかの判定
     * @throws IOException ファイルを作れない場合
     */
    @Test
    public void testIsSourceNewer() throws IOException {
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
    public void testSideToMoveRate() {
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
    public void testSearchFindsCapture() {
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
    public void testSearchFromKey() {
        Table init = new Table(null, 0);
        Table fromKey = new TableKey(new TableKey(init).getKey()).createTable();
        EngineExplorerMinMax engine = A004DBSearch.createEngine(MATERIAL, 1, 10, 20000);
        Float rate = A004DBSearch.searchOne(engine, fromKey, 0);
        Assert.assertNotNull(rate);
        Assert.assertTrue(0f <= rate && rate <= 1f);
    }

    /** Windows のパスの変換 (Linux のときだけ /mnt/x/ にする) */
    @Test
    public void testLocalPath() {
        final boolean isLinux = System.getProperty("os.name", "").toLowerCase().contains("linux");
        Assert.assertEquals(isLinux ? "/mnt/e/assets/result/a.db" : "E:/assets/result/a.db",
                MyPropertiesAccess.toLocalPath("E:/assets/result/a.db"));
        Assert.assertEquals("/tmp/a.db", MyPropertiesAccess.toLocalPath("/tmp/a.db"));
        Assert.assertNull(MyPropertiesAccess.toLocalPath(null));
    }

    /** 引数の解析 */
    @Test(expected = IllegalArgumentException.class)
    public void testUnknownArg() {
        new A004DBSearch().parseArgs(new String[] {"foo=1"});
    }
}
