package com.github.tand0.shogio.litert;

import androidx.test.platform.app.InstrumentationRegistry;
import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;

import com.google.ai.edge.litert.Accelerator;

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;


/** TFLiteManagerManager に対するテスト */
public class TFLiteManagerManagerTest {
    /** ログのタグ */
    private static final String TAG = "TFLiteManagerTest";

    /** Asset Manager の取得
     * @return Asset Manager
     */
    private static AssetManager assets() {
        // Context of the app under test.
        final Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assert.assertNotNull(appContext);
        assertEquals("com.github.tand0.shogio", appContext.getPackageName());
        return appContext.getAssets();
    }

    /** 普通のテスト (既定: GPU を試し、だめなら CPU)
     */
    @Test
    public void normalTest() {
        try (TFLiteManager manager = new TFLiteManager(assets())) {
            Log.i(TAG, "default accelerator=" + manager.getAccelerator());
            Assert.assertNotEquals(Accelerator.NONE, manager.getAccelerator());
            checkAll(manager);
        }
    }

    /** CPU 指定のテスト */
    @Test
    public void cpuTest() {
        try (TFLiteManager manager = new TFLiteManager(assets(), Accelerator.CPU)) {
            assertEquals(Accelerator.CPU, manager.getAccelerator());
            checkAll(manager);
        }
    }

    /** GPU と CPU で評価値がほぼ同じで、どちらが速いかを出力する */
    @Test
    public void gpuMatchesCpuTest() {
        AssetManager am = assets();
        try (TFLiteManager gpu = new TFLiteManager(am, Accelerator.GPU);
             TFLiteManager cpu = new TFLiteManager(am, Accelerator.CPU)) {
            Assume.assumeTrue("GPU が使えない端末", gpu.getAccelerator() == Accelerator.GPU);
            List<Table> tables = positions();
            for (Table t : tables) {
                Float g = gpu.runCompiledModel(t);
                Float c = cpu.runCompiledModel(t);
                Assert.assertNotNull(g);
                Assert.assertNotNull(c);
                // GPU は FP16 で計算することがあるので少しずれる
                Assert.assertEquals(c, g, 0.02f);
            }
            long gpuNs = bench(gpu, tables);
            long cpuNs = bench(cpu, tables);
            Log.i(TAG, String.format("1局面あたり GPU=%.1fus CPU=%.1fus",
                    gpuNs / 1000.0, cpuNs / 1000.0));
        }
    }

    /** 評価値の確認
     * @param manager TFLiteManager
     */
    private void checkAll(TFLiteManager manager) {
        // 評価値は先手勝率 (先手番の局面と後手番の局面で向きが揃っていること)
        Table table = new Table(null, 0);
        this.check(manager, table, 0.46f);
        //
        table = new Table(table, Table.changeTeStringToInt("+2726FU"));
        this.check(manager, table, 0.55f);
        //
        table = new Table(table, Table.changeTeStringToInt("-8384FU"));
        this.check(manager, table, 0.5f);
        //
        checkDirection(manager);
    }

    /** 評価値の向きの確認
     * 先手が飛車を1枚多く持つ局面は、先手番でも後手番でも先手勝率が 0.5 より大きい
     * (モデルの出力は手番側の勝率なので、後手番だけ反転する必要がある)
     * @param manager TFLiteManager
     */
    private void checkDirection(TFLiteManager manager) {
        // 初期局面から後手の飛車を外し、先手の持ち駒にした局面
        Table senteTurn = new Table("sfen lnsgkgsnl/7b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b R 1");
        Table goteTurn = new Table("sfen lnsgkgsnl/7b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL w R 1");
        Float s = manager.runCompiledModel(senteTurn);
        Float g = manager.runCompiledModel(goteTurn);
        Assert.assertNotNull(s);
        Assert.assertNotNull(g);
        Log.i(TAG, "飛車得: 先手番=" + s + " 後手番=" + g);
        Assert.assertTrue("先手番で先手有利になっていない: " + s, 0.5f < s);
        Assert.assertTrue("後手番で先手有利になっていない: " + g, 0.5f < g);
    }

    /** 初期局面から2手先までの局面
     * @return 局面のリスト
     */
    private static List<Table> positions() {
        List<Table> list = new ArrayList<>();
        Table init = new Table(null, 0);
        list.add(init);
        for (AbstractTable a : init.createChild()) {
            list.add(a.table);
            for (AbstractTable b : a.table.createChild()) {
                list.add(b.table);
            }
        }
        return list;
    }

    /** 1局面あたりの推論時間 (ナノ秒) を測る
     * @param manager TFLiteManager
     * @param tables 局面
     * @return 1局面あたりの時間
     */
    private static long bench(TFLiteManager manager, List<Table> tables) {
        // キャッシュが効くと推論時間を測れないので、キャッシュを切る
        manager.setCacheMaxSize(0);
        for (Table t : tables) {
            manager.runCompiledModel(t); // ウォームアップ
        }
        long t0 = System.nanoTime();
        for (Table t : tables) {
            manager.runCompiledModel(t);
        }
        return (System.nanoTime() - t0) / tables.size();
    }

    /**
     * 値のチェック
     * @param manager TFLiteManager
     * @param table テーブル情報
     * @param expected 想定値
     */
    public void check(TFLiteManager manager, Table table, float expected) {
        Float result = manager.runCompiledModel(table);
        Assert.assertNotNull(result);
        Assert.assertEquals(expected, result, 0.1f);
        //
    }
}
