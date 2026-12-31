package com.github.tand0.shogio.litert;

import androidx.test.platform.app.InstrumentationRegistry;
import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.MoveLabel;
import com.github.tand0.shogio.util.PolicyTenso;
import com.github.tand0.shogio.util.Table;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;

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

    /** 普通のテスト (既定: 1 局面ずつは CPU、まとめて推論は GPU を試し、だめなら CPU)
     */
    @Test
    public void normalTest() {
        try (TFLiteManager manager = new TFLiteManager(assets())) {
            Log.i(TAG, "default accelerator=" + manager.getAccelerator()
                    + " batch=" + manager.getBatchAccelerator());
            Assert.assertNotEquals(Accelerator.NONE, manager.getAccelerator());
            checkAll(manager);
        }
    }

    /** 作ったスレッドと別のスレッドから、まとめて推論しても戻ってくる
     * (GPU のモデルを別のスレッドから推論すると、nativeRun の中で止まって戻ってこなかった)
     * @throws Exception テストの失敗
     */
    @Test
    public void otherThreadTest() throws Exception {
        try (TFLiteManager manager = new TFLiteManager(assets())) {
            Log.i(TAG, "otherThread accelerator=" + manager.getAccelerator()
                    + " batch=" + manager.getBatchAccelerator() + " size=" + manager.getBatchSize());
            // まとめて推論するモデルを使うくらいの局面数にする (初期局面の子局面)
            final List<Table> tables = new ArrayList<>();
            for (TableInfo child : new Table(null, 0).createChild()) {
                tables.add(child.table);
            }
            final Float[][] results = new Float[1][];
            final Thread other = new Thread(() -> results[0] = manager.runCompiledModelBatch(tables),
                    "other");
            other.start();
            other.join(30_000);
            Assert.assertFalse("別のスレッドからの推論が 30 秒で戻らない", other.isAlive());
            Assert.assertNotNull(results[0]);
            Assert.assertEquals(tables.size(), results[0].length);
            for (Float r : results[0]) {
                Assert.assertNotNull(r);
            }
            // 同じ局面を 1 局面ずつ推論した結果と合う (呼んだスレッドに関係なく同じ結果)
            manager.setCacheMaxSize(0);
            for (int i = 0; i < tables.size(); i++) {
                Assert.assertEquals(results[0][i], manager.runCompiledModel(tables.get(i)),
                        TFLiteManager.MODEL_MATCH_TOLERANCE);
            }
        }
    }

    /** close() の後に推論しても止まらず、null を返す */
    @Test
    public void afterCloseTest() {
        TFLiteManager manager = new TFLiteManager(assets(), Accelerator.CPU);
        manager.close();
        Assert.assertNull(manager.runCompiledModel(new Table(null, 0)));
        Float[] r = manager.runCompiledModelBatch(List.of(new Table(null, 0)));
        Assert.assertEquals(1, r.length);
        Assert.assertNull(r[0]);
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
                // GPU は FP16 で計算するので少しずれる
                Assert.assertEquals(c, g, TFLiteManager.MODEL_MATCH_TOLERANCE);
            }
            long gpuNs = bench(gpu, tables);
            long cpuNs = bench(cpu, tables);
            Log.i(TAG, String.format("1局面あたり GPU=%.1fus CPU=%.1fus",
                    gpuNs / 1000.0, cpuNs / 1000.0));
            // まとめて推論した場合 (model_batch.tflite が無いときは 1 局面ずつと同じ)
            long gpuBatchNs = benchBatch(gpu, tables);
            long cpuBatchNs = benchBatch(cpu, tables);
            Log.i(TAG, String.format("1局面あたり まとめて(バッチ %d) GPU=%.1fus CPU=%.1fus",
                    gpu.getBatchSize(), gpuBatchNs / 1000.0, cpuBatchNs / 1000.0));
        }
    }

    /** GPU の精度ごとに、CPU との差と速さを出力する (FP16 が FP32 と比べて十分に正確か確かめる) */
    @Test
    public void gpuPrecisionTest() {
        AssetManager am = assets();
        try (TFLiteManager cpu = new TFLiteManager(am, Accelerator.CPU)) {
            List<Table> tables = positions();
            Float[] expected = cpu.runCompiledModelBatch(tables);
            for (CompiledModel.GpuOptions.Precision precision : new CompiledModel.GpuOptions.Precision[] {
                    CompiledModel.GpuOptions.Precision.FP32,
                    CompiledModel.GpuOptions.Precision.FP16,
                    CompiledModel.GpuOptions.Precision.DEFAULT}) {
                try (TFLiteManager gpu = new TFLiteManager(am, Accelerator.GPU, precision)) {
                    Assume.assumeTrue("GPU が使えない端末", gpu.getAccelerator() == Accelerator.GPU);
                    gpu.setCacheMaxSize(0);
                    Float[] actual = gpu.runCompiledModelBatch(tables);
                    float maxDiff = 0f;
                    for (int i = 0; i < tables.size(); i++) {
                        Assert.assertNotNull(actual[i]);
                        maxDiff = Math.max(maxDiff, Math.abs(expected[i] - actual[i]));
                    }
                    long singleNs = bench(gpu, tables);
                    long batchNs = benchBatch(gpu, tables);
                    Log.i(TAG, String.format("GPU %s: CPU との差の最大値=%.5f 1局面あたり 1局面ずつ=%.1fus"
                                    + " まとめて(バッチ %d)=%.1fus",
                            precision, maxDiff, singleNs / 1000.0, gpu.getBatchSize(), batchNs / 1000.0));
                    // 評価値は勝率 (0～1) なので、少しずれても指し手はほとんど変わらない
                    Assert.assertEquals("GPU " + precision + " が CPU とずれすぎる", 0f, maxDiff,
                            TFLiteManager.MODEL_MATCH_TOLERANCE);
                }
            }
        }
    }

    /** まとめて推論した結果が 1 局面ずつ推論した結果と同じで、速さも測る
     * (model_batch.tflite が無い端末・ビルドでは飛ばす)
     */
    @Test
    public void batchMatchesSingleTest() {
        try (TFLiteManager manager = new TFLiteManager(assets(), Accelerator.CPU)) {
            Assume.assumeTrue("model_batch.tflite が無い", 1 < manager.getBatchSize());
            manager.setCacheMaxSize(0);  // キャッシュが効くと比べられないので切る
            List<Table> tables = positions();
            //
            // 1 局面ずつ
            Float[] single = new Float[tables.size()];
            long t0 = System.nanoTime();
            for (int i = 0; i < tables.size(); i++) {
                single[i] = manager.runCompiledModel(tables.get(i));
            }
            long singleNs = System.nanoTime() - t0;
            //
            // まとめて (端数は 1 局面ずつのモデルになる)
            t0 = System.nanoTime();
            Float[] batch = manager.runCompiledModelBatch(tables);
            long batchNs = System.nanoTime() - t0;
            for (int i = 0; i < tables.size(); i++) {
                Assert.assertNotNull(single[i]);
                Assert.assertNotNull(batch[i]);
                Assert.assertEquals("i=" + i, single[i], batch[i], 0.001f);
            }
            Log.i(TAG, String.format("CPU 1局面あたり 1局面ずつ=%.1fus まとめて(バッチ %d)=%.1fus",
                    singleNs / 1000.0 / tables.size(), manager.getBatchSize(),
                    batchNs / 1000.0 / tables.size()));
        }
    }

    /** Policy を、既定 (ふつうは GPU) と CPU で求めて比べ、速さも測る
     * (model_policy.tflite が無いビルドでは飛ばす)
     */
    @Test
    public void policyTest() {
        final List<Table> all = positions();
        final List<Table> tables = all.subList(0, Math.min(41, all.size()));  // バッチの倍数にしない
        try (TFLiteManager manager = new TFLiteManager(assets());
             TFLiteManager cpu = new TFLiteManager(assets(), Accelerator.CPU)) {
            Assume.assumeTrue("model_policy.tflite が無い", cpu.hasPolicy());
            Assert.assertTrue(manager.hasPolicy());
            Assert.assertEquals("CPU ではまとめる数を増やさない", PolicyTenso.DEFAULT_LEAVES, cpu.leaves());
            final List<PolicyTenso.Out> expected = cpu.runPolicyBatch(tables, List.of());
            final List<PolicyTenso.Out> actual = manager.runPolicyBatch(tables, tables.subList(0, 3));
            Assert.assertEquals(tables.size() + 3, actual.size());
            int same = 0;
            for (int i = 0; i < tables.size(); i++) {
                Assert.assertEquals(MoveLabel.SIZE, actual.get(i).policy().length);
                Assert.assertEquals("勝率も一緒に求まる", cpu.runCompiledModel(tables.get(i)), actual.get(i).value(),
                        TFLiteManager.MODEL_MATCH_TOLERANCE);
                if (bestMove(tables.get(i), expected.get(i).policy()) == bestMove(tables.get(i), actual.get(i).policy())) {
                    same++;
                }
            }
            for (int i = tables.size(); i < actual.size(); i++) {
                Assert.assertNotNull("勝率だけを頼んだ局面", actual.get(i).value());
            }
            for (TFLiteManager m : List.of(manager, cpu)) {
                for (int size : new int[]{PolicyTenso.DEFAULT_LEAVES, 64}) {
                    final List<Table> some = all.subList(0, Math.min(size, all.size()));
                    final long t0 = System.nanoTime();
                    for (int i = 0; i < 20; i++) {
                        m.runPolicyBatch(some, List.of());
                    }
                    Log.i(TAG, String.format("Policy %s: %d局面 %.1fms まとめる数=%d 一番の手が CPU と同じ=%d/%d",
                            m.getPolicyAccelerator(), some.size(), (System.nanoTime() - t0) / 20e6, m.leaves(), same, tables.size()));
                }
            }
            // GPU は FP16 で計算するので、値の近い手が入れ替わることはある
            Assert.assertTrue("CPU と違いすぎる: " + same + "/" + tables.size(), tables.size() * 0.9 <= same);
        }
    }

    /** 合法手の中で、Policy の値が一番大きい手
     * @param table 局面
     * @param policy Policy
     * @return 指し手
     */
    private static int bestMove(Table table, float[] policy) {
        final MoveLabel label = new MoveLabel(table);
        int best = 0;
        float max = Float.NEGATIVE_INFINITY;
        for (TableInfo child : table.createChild()) {
            final int te = table.getNewTe(child.table);
            final int index = label.toIndex(te);
            if ((0 <= index) && (max < policy[index])) {
                max = policy[index];
                best = te;
            }
        }
        return best;
    }

    /** 評価値の確認
     * @param manager TFLiteManager
     */
    private void checkAll(TFLiteManager manager) {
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
        for (TableInfo a : init.createChild()) {
            list.add(a.table);
            for (TableInfo b : a.table.createChild()) {
                list.add(b.table);
            }
        }
        return list;
    }

    /** まとめて推論したときの 1 局面あたりの時間を測る
     * @param manager TFLiteManager
     * @param tables 局面のリスト
     * @return 1 局面あたりの時間 (ns)
     */
    private static long benchBatch(TFLiteManager manager, List<Table> tables) {
        // キャッシュが効くと推論時間を測れないので、キャッシュを切る
        manager.setCacheMaxSize(0);
        manager.runCompiledModelBatch(tables); // ウォームアップ
        long t0 = System.nanoTime();
        manager.runCompiledModelBatch(tables);
        return (System.nanoTime() - t0) / tables.size();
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
