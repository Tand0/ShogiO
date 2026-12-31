package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.engin.EngineExplorerMinMax;
import com.github.tand0.shogio.tool.A004DBSearch;
import com.github.tand0.shogio.util.PolicyTenso;
import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.Table;

import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * TFLiteManagerLinux のテスト。
 * TensorFlow Java は Linux でしか動かないので、Linux (WSL) で
 * 環境変数 SHOGIO_TEST_SAVEDMODEL に SavedModel のフォルダを指定した場合だけ動かす
 * (それ以外は飛ばす)。
 */
public class TFLiteManagerLinuxTest {

    /** テストに使うモデル */
    private static TFLiteManagerLinux manager;

    /** モデルを読み込む (条件を満たさない場合はテストを飛ばす) */
    @BeforeClass
    public static void setUp() {
        final String dir = System.getenv("SHOGIO_TEST_SAVEDMODEL");
        Assume.assumeTrue("SHOGIO_TEST_SAVEDMODEL が無い", dir != null);
        Assume.assumeTrue("Linux でない",
                System.getProperty("os.name", "").toLowerCase().contains("linux"));
        manager = new TFLiteManagerLinux(dir);
        Assert.assertTrue("モデルを読み込めない: " + dir, manager.isAvailable());
    }

    /** モデルを解放する */
    @AfterClass
    public static void tearDown() {
        if (manager != null) {
            manager.close();
        }
    }

    /** 初期局面から 2 手先までの局面 */
    private static List<Table> positions() {
        List<Table> list = new ArrayList<>();
        Table init = new Table(null, 0);
        list.add(init);
        for (TableInfo a : init.createChild()) {
            list.add(a.table);
            for (TableInfo b : a.table.createChild()) {
                list.add(b.table);
            }
        }
        return list;
    }

    /** まとめて推論しても 1 局面ずつ推論しても同じ値で、0.0～1.0 に入る */
    @Test
    public void batchMatchesSingleTest() {
        List<Table> tables = positions();  // MAX_BATCH より多い
        Assert.assertTrue(TFLiteManagerLinux.MAX_BATCH < tables.size());
        Float[] batch = manager.runCompiledModelBatch(tables);
        for (int i = 0; i < tables.size(); i += 37) {
            Float single = manager.runCompiledModel(tables.get(i));
            Assert.assertNotNull(single);
            Assert.assertNotNull(batch[i]);
            Assert.assertEquals(single, batch[i], 1e-3f);  // GPU の半精度の計算は、まとめる数で少し変わる
            Assert.assertTrue(0f <= single && single <= 1f);
        }
    }

    /** 探索が GPU で 1 回にまとめる数だけ Policy を頼んでも、1 局面ずつ頼んでも、勝率と Policy は同じ (Policy の無いモデルでは飛ばす) */
    @Test
    public void policyBatchMatchesSingleTest() {
        Assume.assumeTrue("Policy の無いモデル", manager.hasPolicy());
        final List<Table> all = positions();
        final List<Table> parents = all.subList(0, TFLiteManagerLinux.leaves(true));
        final List<Table> values = all.subList(100, 110);
        final List<PolicyTenso.Out> outs = manager.runPolicyBatch(parents, values);
        Assert.assertEquals(parents.size() + values.size(), outs.size());
        for (int i = 0; i < parents.size(); i++) {
            final PolicyTenso.Out single = manager.runPolicyBatch(List.of(parents.get(i)), List.of()).getFirst();
            Assert.assertEquals(single.value(), outs.get(i).value(), 3e-3f);
            Assert.assertArrayEquals("i=" + i, single.policy(), outs.get(i).policy(), 0.1f);
        }
        for (int i = 0; i < values.size(); i++) {
            final PolicyTenso.Out out = outs.get(parents.size() + i);
            Assert.assertEquals(manager.runCompiledModel(values.get(i)), out.value(), 3e-3f);
            Assert.assertNull(out.policy());
        }
    }

    /** 上下反転して手番を入れ替えた局面は、先手勝率が反対になる (後手番の反転の確認) */
    @Test
    public void sideFlipTest() {
        for (Table t : positions().subList(0, 40)) {
            Float a = manager.runCompiledModel(t);
            Float b = manager.runCompiledModel(t.flippingVertical());
            Assert.assertNotNull(a);
            Assert.assertNotNull(b);
            Assert.assertEquals(1.0f, a + b, 1e-5f);
        }
    }

    /** 探索エンジンと組み合わせて探索値が出る */
    @Test
    public void searchTest() {
        EngineExplorerMinMax engine = A004DBSearch.createEngine(manager, 2, 10, 20000);
        Float rate = A004DBSearch.searchOne(engine, new Table(null, 0), 0);
        Assert.assertNotNull(rate);
        Assert.assertTrue(0f <= rate && rate <= 1f);
    }

    /** GPU 版と同じく入力の Tensor を使い回しても、毎回作る場合と同じ値になる
     * (同じ大きさで局面が減ったとき、前回の局面が残っていても結果が変わらないこと) */
    @Test
    public void reusedInputMatchesFreshTest() {
        final String dir = System.getenv("SHOGIO_TEST_SAVEDMODEL");
        final String old = System.getProperty(TFLiteManagerLinux.MERGE_PROPERTY);
        System.setProperty(TFLiteManagerLinux.MERGE_PROPERTY, "true");
        try (TFLiteManagerLinux merged = new TFLiteManagerLinux(dir)) {
            List<Table> all = positions();
            // 256 にまとめる大きさで 250 → 130 と減らし、16 にまとめる大きさで 16 → 3 と減らす
            for (int[] range : new int[][] {{0, 250}, {300, 430}, {0, 16}, {500, 503}, {0, 250}}) {
                List<Table> tables = all.subList(range[0], range[1]);
                Float[] expected = manager.runCompiledModelBatch(tables);
                Float[] actual = merged.runCompiledModelBatch(tables);
                for (int i = 0; i < tables.size(); i++) {
                    Assert.assertNotNull(actual[i]);
                    Assert.assertEquals("range=" + range[0] + " i=" + i, expected[i], actual[i], 1e-5f);
                }
            }
        } finally {
            if (old == null) {
                System.clearProperty(TFLiteManagerLinux.MERGE_PROPERTY);
            } else {
                System.setProperty(TFLiteManagerLinux.MERGE_PROPERTY, old);
            }
        }
    }
}
