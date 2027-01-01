package com.github.tand0.shogio.litert;

import android.content.res.AssetManager;
import android.util.Log;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.PolicyTenso;
import com.github.tand0.shogio.util.Table;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.LiteRtException;
import com.google.ai.edge.litert.TensorBuffer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Tenso Flow とのアクセスを管理するクラス
 * <p>
 * 1 局面ずつ推論するモデル (model.tflite) と、まとめて推論するモデル (model_batch.tflite) を持つ。
 * まとめて推論するモデルは空いた枠も計算するので、推論する局面が少ないときは 1 局面ずつのモデルを使う。
 * model_batch.tflite が無い場合や、2 つのモデルの結果が合わない場合は 1 局面ずつのモデルだけを使う。
 * 勝率と指し手の確率分布 (Policy) を一緒に出力するモデル (model_policy.tflite) もあれば使う。
 * 読む局面ごとに 2 つのモデルを動かすと、同じ計算 (モデルの下の部分) を 2 回することになるため。
 * 無い場合や使えない場合は hasPolicy() が false になり、探索は勝率だけで手を選ぶ。
 * </p>
 * <p>
 * モデルを作る・推論する・解放するのは、すべて専用のスレッド (tflite) で行う。
 * GPU (OpenGL) のモデルは作ったスレッド以外から推論すると戻ってこなくなる
 * (2026-12-15 エミュレータで、メインスレッドで作った GPU のモデルを探索エンジンのスレッドから推論すると、
 *  nativeRun の中で CPU を 100% 使ったまま止まり、探索エンジンが 1 手も返せなかった)。
 * どのスレッドから呼んでも、専用のスレッドに頼んで結果を待つ。推論は専用のスレッドで 1 つずつ行うので、
 * キャッシュなどの中身は専用のスレッドだけが触る (synchronized は要らない)。
 * </p>
 */
public class TFLiteManager implements AutoCloseable, PolicyTenso {
    /** ログのタグ */
    private static final String TAG = "TFLiteManager";

    /** 専用のスレッドの名前 */
    public static final String WORKER_THREAD_NAME = "tflite";

    /** 専用のスレッド (最初に頼みごとをしたときに作られる) */
    private volatile Thread workerThread = null;

    /** モデルを作る・推論する・解放する専用のスレッド (1 本だけ。GPU のモデルを同じスレッドから使うため) */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, WORKER_THREAD_NAME);
        t.setDaemon(true);  // アプリの終了を妨げない
        workerThread = t;
        return t;
    });

    /** まとめて推論するモデルのパス (無くても良い) */
    public static final String BATCH_MODEL_PATH = "model_batch.tflite";

    /** 勝率と Policy (指し手の確率分布) を一緒に出力するモデルのパス (無くても良い) */
    public static final String POLICY_MODEL_PATH = "model_policy.tflite";

    /** POLICY_MODEL_PATH と同じ重みで、1 回に受け取る局面を増やしたモデルのパス (無くても良い)。GPU だけで使う。
     * GPU は 1 回ごとに、局面の数によらない時間がかかるので、まとめるほど速い
     * (2026-12-31 Pixel Tablet、1 回の推論: 8 局面=36ms、16=40ms、32=49ms、64=67ms、128=109ms。
     *  同じ時間に読める量は、8 局面ずつに比べて 64 で約 3 倍になり、128 では増えなかった)
     */
    public static final String LARGE_POLICY_MODEL_PATH = "model_policy_large.tflite";

    /** GPU の使い方の候補 (前から順に試し、モデルを作れたものを使う。null は LiteRT の標準)。
     * Pixel Tablet (Tensor G2、Mali) で測ると、OpenGL は標準 (OpenCL と同じ速さ) より、
     * 64 局面の推論が約 67 → 45 ミリ秒、8 局面の推論が約 29 → 14 ミリ秒と速く、値の正しさは変わらない */
    private static final CompiledModel.GpuOptions.Backend[] GPU_BACKENDS = {
            CompiledModel.GpuOptions.Backend.OPENGL, null};

    /** GPU で計算する精度の標準値。FP16 は FP32 より速く、評価値の差は小さい */
    public static final CompiledModel.GpuOptions.Precision DEFAULT_GPU_PRECISION =
            CompiledModel.GpuOptions.Precision.FP16;

    /** 2 つのモデルの結果 (勝率) の差の許容値。
     * GPU は FP16 で計算し、tflite の重みも float16 なので少しずれる
     * (2026-12-12 Pixel Tablet で GPU と CPU の差は最大 0.025。勝率で 0.03 ずれても指し手はほとんど変わらない)
     */
    public static final float MODEL_MATCH_TOLERANCE = 0.03f;

    /** 局面テーブルをインプットに変換するためのもの */
    public final InputGen inputGen = new InputGen();

    /** 1 局面ずつ推論するモデル (作れなかった場合は null) */
    private Runner single = null;

    /** まとめて推論するモデル (無い場合や使えない場合は null) */
    private Runner batch = null;

    /** まとめて推論するモデルが失敗したときに、1 局面ずつのモデルで計算し直すもの */
    private final BatchFallback fallback = new BatchFallback();

    /** Policy を出力するモデル (無い場合や使えない場合は null) */
    private Runner policy = null;

    /** 多くの局面をまとめて、勝率と Policy を出力するモデル (無い場合や使えない場合は null) */
    private Runner largePolicy = null;

    /** 探索が 1 回にまとめる局面の数 (ほかのスレッドからも読む) */
    private volatile int leaves = DEFAULT_LEAVES;

    /** Policy のモデルの出力を局面ごとに分けるもの */
    private final PolicyRows policyRows = new PolicyRows();

    /** モデルを作り直すときに使う Asset Manager */
    private AssetManager assetManager = null;

    /** 1 局面ずつのモデルで実際に使っているアクセラレータ。モデルが作れなかった場合は NONE */
    private volatile Accelerator accelerator = Accelerator.NONE;

    /** まとめて推論するモデルで実際に使っているアクセラレータ。使わない場合は NONE */
    private volatile Accelerator batchAccelerator = Accelerator.NONE;

    /** Policy のモデルで実際に使っているアクセラレータ。使わない場合は NONE */
    private volatile Accelerator policyAccelerator = Accelerator.NONE;

    /** GPU で計算する精度 (CPU では使わない) */
    private CompiledModel.GpuOptions.Precision gpuPrecision = DEFAULT_GPU_PRECISION;

    /** キャッシュする局面数の標準値 */
    public static final int DEFAULT_CACHE_SIZE = 20000;

    /** キャッシュする局面数の上限 (0 の場合はキャッシュしない) */
    private int cacheMaxSize = DEFAULT_CACHE_SIZE;

    /** 評価値のキャッシュ (局面テーブル → 先手勝率)。古いものから消す LRU */
    private final LinkedHashMap<Table, Float> cache = new LinkedHashMap<>(1024, 0.75f, true) {
        /** 上限を超えたら一番古いものを消す
         * @param eldest 一番古い要素
         * @return 消す場合は true
         */
        @Override
        protected boolean removeEldestEntry(Map.Entry<Table, Float> eldest) {
            return size() > cacheMaxSize;
        }
    };

    /** コンストラクタ。1 局面ずつのモデルは CPU、まとめて推論するモデルは GPU (使えなければ CPU) にする。
     * GPU は 1 回の推論ごとの待ち時間が大きく、1 局面ずつだと CPU より遅いため
     * (2026-12-12 Pixel Tablet、ResNet 10x64 の 1 局面あたり: 1 局面ずつ GPU=15.0ms CPU=3.7ms、
     *  8 局面まとめて GPU=2.2ms CPU=3.6ms)
     * @param am Asset Manager
     */
    public TFLiteManager(AssetManager am) {
        createInterpreter(am, Accelerator.CPU, Accelerator.GPU);
    }

    /** コンストラクタ。2 つのモデルとも同じアクセラレータにする
     * @param am Asset Manager
     * @param preferred 優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     */
    public TFLiteManager(AssetManager am, Accelerator preferred) {
        createInterpreter(am, preferred);
    }

    /** コンストラクタ。2 つのモデルとも同じアクセラレータにし、GPU の精度も指定する
     * @param am Asset Manager
     * @param preferred 優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     * @param gpuPrecision GPU で計算する精度 (CPU では使わない)
     */
    public TFLiteManager(AssetManager am, Accelerator preferred,
                         CompiledModel.GpuOptions.Precision gpuPrecision) {
        this.gpuPrecision = gpuPrecision;
        createInterpreter(am, preferred);
    }

    /** インタプリタの生成 (2 つのモデルとも同じアクセラレータにする)
     * @param am Asset Manager
     * @param preferred 優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     */
    public void createInterpreter(AssetManager am, Accelerator preferred) {
        createInterpreter(am, preferred, preferred);
    }

    /** インタプリタの生成
     * @param am Asset Manager
     * @param preferred 1 局面ずつのモデルで優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     * @param batchPreferred まとめて推論するモデルで優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     */
    public void createInterpreter(AssetManager am, Accelerator preferred, Accelerator batchPreferred) {
        onWorker(() -> {
            createOnWorker(am, preferred, batchPreferred);
            return null;
        });
    }

    /** インタプリタの生成 (専用のスレッドで呼ぶ)
     * @param am Asset Manager
     * @param preferred 1 局面ずつのモデルで優先するアクセラレータ
     * @param batchPreferred まとめて推論するモデルで優先するアクセラレータ
     */
    private void createOnWorker(AssetManager am, Accelerator preferred, Accelerator batchPreferred) {
        closeOnWorker();
        this.assetManager = am;
        if ((preferred != Accelerator.CPU) && tryCreate(am, preferred, batchPreferred)) {
            return;
        }
        if (!tryCreate(am, Accelerator.CPU, batchPreferred)) {
            Log.e(TAG, "モデルを作れませんでした");
        }
    }

    /** モデルを作る。GPU では GPU_BACKENDS の順に試す
     * @param am アセットマネージャ
     * @param path モデルのアセットのパス
     * @param target 使うアクセラレータ
     * @return 作ったモデル
     * @throws LiteRtException どの使い方でもモデルが作れない場合
     */
    private Runner newRunner(AssetManager am, String path, Accelerator target) throws LiteRtException {
        if (target != Accelerator.GPU) {
            return new Runner(am, path, target, gpuPrecision, null);
        }
        for (int i = 0; ; i++) {
            try {
                final Runner runner = new Runner(am, path, target, gpuPrecision, GPU_BACKENDS[i]);
                Log.i(TAG, path + " の GPU の使い方: " + ((GPU_BACKENDS[i] == null) ? "標準" : GPU_BACKENDS[i]));
                return runner;
            } catch (LiteRtException | RuntimeException e) {
                if (GPU_BACKENDS.length <= i + 1) {
                    throw e;
                }
                Log.w(TAG, path + " を " + GPU_BACKENDS[i] + " で作れないので、次の使い方を試します: " + e.getMessage());
            }
        }
    }

    /** 指定したアクセラレータでモデルを作り、1回推論して動くか確かめる
     * @param am Asset Manager
     * @param target 1 局面ずつのモデルのアクセラレータ
     * @param batchTarget まとめて推論するモデルで優先するアクセラレータ
     * @return 使えるなら true (まとめて推論するモデルは作れなくても良い)
     */
    private boolean tryCreate(AssetManager am, Accelerator target, Accelerator batchTarget) {
        try {
            this.single = newRunner(am, MODEL_PATH, target);
            this.accelerator = target;
            //
            // GPU は作成できても初回の推論で失敗することがあるので、ここで確かめる
            final Table init = new Table(null, 0);
            final Float expected = runCompiledModel(init);
            if (expected == null) {
                throw new IllegalStateException("推論に失敗しました");
            }
            Log.i(TAG, "アクセラレータ: " + target + " バッチ: " + this.single.batchSize);
        } catch (LiteRtException | RuntimeException e) {
            Log.w(TAG, target + " は使えません: " + e.getMessage());
            closeOnWorker();
            return false;
        }
        if ((batchTarget == Accelerator.CPU) || !tryCreateBatch(am, batchTarget)) {
            tryCreateBatch(am, Accelerator.CPU);
        }
        if ((batchTarget == Accelerator.CPU) || !tryCreatePolicy(am, batchTarget)) {
            tryCreatePolicy(am, Accelerator.CPU);
        }
        return true;
    }

    /** Policy のモデルを作り、1 回推論して動くか確かめる (無い場合や使えない場合は作らない)
     * @param am Asset Manager
     * @param target アクセラレータ
     * @return 作れた場合は true
     */
    private boolean tryCreatePolicy(AssetManager am, Accelerator target) {
        this.policy = createPolicy(am, POLICY_MODEL_PATH, target);
        if (this.policy == null) {
            return false;
        }
        this.policyAccelerator = target;
        // CPU はまとめても速くならないので、大きいモデルは使わない
        this.largePolicy = (target == Accelerator.CPU) ? null : createPolicy(am, LARGE_POLICY_MODEL_PATH, target);
        this.leaves = (this.largePolicy == null) ? DEFAULT_LEAVES : this.largePolicy.batchSize;
        return true;
    }

    /** 勝率と Policy を出力するモデルを 1 つ作り、1 回推論して動くか確かめる
     * @param am Asset Manager
     * @param path モデルのパス
     * @param target アクセラレータ
     * @return モデル (無い場合や使えない場合は null)
     */
    private Runner createPolicy(AssetManager am, String path, Accelerator target) {
        if (isModelMissing(am, path)) {
            return null;
        }
        Runner runner = null;
        try {
            runner = newRunner(am, path, target);
            // 勝率は、1 局面ずつのモデルと同じ結果になるか確かめる (違う学習結果を組み合わせていないか)
            final List<Table> init = List.of(new Table(null, 0));
            final PolicyRows.Row row = policyRows.split(runner.runAll(inputGen, init, List.of(0), 0, 1), 1, runner.batchSize)[0];
            final float[] expected = this.single.run(inputGen, init, List.of(0), 0, 1);
            if (row == null) {
                throw new IllegalStateException("出力が勝率と Policy の形ではありません");
            }
            if ((expected == null) || (MODEL_MATCH_TOLERANCE < Math.abs(row.value() - expected[0]))) {
                throw new IllegalStateException("勝率が " + MODEL_PATH + " と合いません");
            }
            Log.i(TAG, "Policy のモデル: アクセラレータ: " + target + " バッチ: " + runner.batchSize);
            return runner;
        } catch (LiteRtException | RuntimeException e) {
            Log.w(TAG, path + " は " + target + " で使えません: " + e.getMessage());
            if (runner != null) {
                runner.close();
            }
            return null;
        } finally {
            policyRows.reset();
        }
    }

    /** まとめて推論するモデルを作る (無い場合や使えない場合は作らない)
     * 1 局面ずつのモデルと結果が合わない場合 (違う学習結果を組み合わせた場合など) も使わない
     * @param am Asset Manager
     * @param target アクセラレータ
     * @return 作れた場合は true
     */
    private boolean tryCreateBatch(AssetManager am, Accelerator target) {
        if (isModelMissing(am, BATCH_MODEL_PATH)) {
            return false;  // まとめて推論するモデルは無くても良い
        }
        try {
            final Runner runner = newRunner(am, BATCH_MODEL_PATH, target);
            if (runner.batchSize <= this.single.batchSize) {
                Log.w(TAG, BATCH_MODEL_PATH + " のバッチが小さいので使いません: " + runner.batchSize);
                runner.close();
                return false;
            }
            //
            // 1 局面ずつのモデルと同じ結果になるか確かめる (初期局面と、その子局面)
            final List<Table> tables = new ArrayList<>();
            final Table init = new Table(null, 0);
            tables.add(init);
            for (TableInfo child : init.createChild()) {
                if (runner.batchSize <= tables.size()) {
                    break;
                }
                tables.add(child.table);
            }
            final List<Integer> indexList = new ArrayList<>();
            for (int i = 0; i < tables.size(); i++) {
                indexList.add(i);
            }
            final float[] batchOutput = runner.run(inputGen, tables, indexList, 0, tables.size());
            for (int i = 0; i < tables.size(); i++) {
                final float[] singleOutput = this.single.run(inputGen, tables, indexList, i, 1);
                if ((batchOutput == null) || (singleOutput == null)
                        || (MODEL_MATCH_TOLERANCE < Math.abs(batchOutput[i] - singleOutput[0]))) {
                    Log.w(TAG, BATCH_MODEL_PATH + " の結果が " + MODEL_PATH + " と合わないので使いません");
                    runner.close();
                    return false;
                }
            }
            this.batch = runner;
            this.batchAccelerator = target;
            Log.i(TAG, "まとめて推論するモデル: アクセラレータ: " + target + " バッチ: " + runner.batchSize);
            return true;
        } catch (LiteRtException | RuntimeException e) {
            Log.w(TAG, BATCH_MODEL_PATH + " は " + target + " で使えません: " + e.getMessage());
            return false;
        }
    }

    /** assets にモデルが無いか
     * @param am Asset Manager
     * @param path モデルのパス
     * @return 無ければ true (一覧を読めない場合も true)
     */
    private static boolean isModelMissing(AssetManager am, String path) {
        try {
            final String[] list = am.list("");
            return (list == null) || !Arrays.asList(list).contains(path);
        } catch (IOException e) {
            return true;
        }
    }

    /** 1 局面ずつのモデルで実際に使っているアクセラレータを取得する
     * @return GPU, CPU のどちらか。モデルが作れなかった場合は NONE
     */
    public Accelerator getAccelerator() {
        return accelerator;
    }

    /** まとめて推論するモデルで実際に使っているアクセラレータを取得する
     * @return GPU, CPU のどちらか。まとめて推論するモデルを使わない場合は NONE
     */
    public Accelerator getBatchAccelerator() {
        return batchAccelerator;
    }

    /** Policy のモデルで実際に使っているアクセラレータを取得する
     * @return GPU, CPU のどちらか。Policy を使わない場合は NONE
     */
    public Accelerator getPolicyAccelerator() {
        return policyAccelerator;
    }

    /** まとめて推論するモデルのバッチの大きさを取得する
     * @return バッチの大きさ (まとめて推論するモデルを使わない場合は 1)
     */
    public int getBatchSize() {
        return onWorker(() -> (batch == null) ? 1 : batch.batchSize, 1);
    }

    /** テーブルを入れると InputGen に変換し、TensorFlow を使って勝率を取得する
     * @param table 局面テーブル
     * @return 先手勝率 (モデルが無い場合や推論に失敗した場合は null)
     * @throws RuntimeException 取得に失敗した場合
     */
    @Override
    public Float runCompiledModel(Table table) throws RuntimeException {
        return onWorker(() -> runOnWorker(table), null);
    }

    /** 1 局面の先手勝率を求める (専用のスレッドで呼ぶ)
     * @param table 局面テーブル
     * @return 先手勝率 (モデルが無い場合や推論に失敗した場合は null)
     */
    private Float runOnWorker(Table table) {
        if (this.single == null) {
            return null;
        }
        Float cached = cache.get(table);
        if (cached != null) {
            return cached;  // キャッシュにあれば推論しない
        }
        return runBatchOnWorker(List.of(table))[0];
    }

    /** 複数の局面テーブルをまとめて評価する
     * キャッシュに無い局面だけを推論する。
     * 残りの局面が多い間はまとめて推論するモデルを使い、少なくなったら 1 局面ずつのモデルを使う
     * @param tables 局面テーブルのリスト
     * @return 先手勝率の配列 (tables と同じ順番。モデルが無い場合や推論に失敗した局面は null)
     * @throws RuntimeException 取得に失敗した場合
     */
    @Override
    public Float[] runCompiledModelBatch(List<Table> tables) throws RuntimeException {
        return onWorker(() -> runBatchOnWorker(tables), new Float[tables.size()]);
    }

    /** 複数の局面テーブルをまとめて評価する (専用のスレッドで呼ぶ)
     * @param tables 局面テーブルのリスト
     * @return 先手勝率の配列 (tables と同じ順番。モデルが無い場合や推論に失敗した局面は null)
     */
    private Float[] runBatchOnWorker(List<Table> tables) {
        final Float[] results = new Float[tables.size()];
        if (this.single == null) {
            return results;
        }
        //
        // キャッシュに無い局面を集める
        final List<Integer> missList = new ArrayList<>();
        for (int i = 0; i < results.length; i++) {
            results[i] = cache.get(tables.get(i));
            if (results[i] == null) {
                missList.add(i);
            }
        }
        //
        // 残りの局面数に合わせてモデルを選んで推論する
        int start = 0;
        while (start < missList.size()) {
            final int remain = missList.size() - start;
            final Runner runner = selectRunner(remain);
            final int count = Math.min(runner.batchSize, remain);
            final float[] output;
            if (runner == this.batch) {
                output = runBatchWithFallback(tables, missList, start, count);
            } else {
                output = runner.run(inputGen, tables, missList, start, count);
            }
            if (output != null) {
                setResults(tables, missList, start, count, output, results);
            }
            start += count;  // 推論に失敗した局面は null のまま
        }
        return results;
    }

    /** Policy を求められるか
     * @return true: 求められる
     */
    @Override
    public boolean hasPolicy() {
        return policyAccelerator != Accelerator.NONE;
    }

    /** 端末は 1 局面ごとの推論が遅いので、Policy を先に求めて、勝率を推論する手を減らす */
    @Override
    public boolean isPolicyFirst() {
        return true;
    }

    /** Policy のモデルは、勝率も一緒に出力する */
    @Override
    public boolean isValueWithPolicy() {
        return true;
    }

    /** 大きいモデルを使えるときは、それがちょうど埋まる数 */
    @Override
    public int leaves() {
        return this.leaves;
    }

    /** Policy と勝率をまとめて推論する。Policy を求める局面の勝率も一緒に求める
     * (Policy の推論に失敗した局面は、勝率だけのモデルで求める)
     * @param policyTables Policy と勝率を求める局面
     * @param tables 勝率を求める局面
     * @return policyTables、tables の順に並べた結果 (推論に失敗した局面は、どちらも null)
     */
    @Override
    public List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables) {
        return onWorker(() -> {
            final List<Out> outs = new ArrayList<>(policyTables.size() + tables.size());
            // Policy に失敗した局面と、勝率だけを頼まれた局面を、まとめて求める
            final List<Table> rest = new ArrayList<>();
            for (Out out : runPolicyOnWorker(policyTables)) {
                outs.add(out);
                if (out.policy() == null) {
                    rest.add(policyTables.get(outs.size() - 1));
                }
            }
            final int failed = rest.size();
            rest.addAll(tables);
            final Float[] values = runBatchOnWorker(rest);
            for (int i = 0, k = 0; k < failed; i++) {
                if (outs.get(i).policy() == null) {
                    outs.set(i, new Out(values[k++], null));
                }
            }
            for (Float value : Arrays.asList(values).subList(failed, values.length)) {
                outs.add(new Out(value, null));
            }
            return outs;
        }, Collections.nCopies(policyTables.size() + tables.size(), new Out(null, null)));
    }

    /** Policy と勝率を求める (専用のスレッドで呼ぶ)。失敗が続いたら CPU に切り替え、CPU でも続いたら使うのをやめる
     * @param tables 局面テーブルのリスト
     * @return 勝率と Policy (tables と同じ順番。失敗した局面は、どちらも null)
     */
    private List<Out> runPolicyOnWorker(List<Table> tables) {
        final List<Integer> indexList = new ArrayList<>(tables.size());
        for (int i = 0; i < tables.size(); i++) {
            indexList.add(i);
        }
        final List<Out> results = new ArrayList<>(tables.size());
        while (results.size() < tables.size()) {
            final int left = tables.size() - results.size();
            final Runner runner = selectPolicyRunner(left);
            if (runner == null) {
                results.add(new Out(null, null));
                continue;
            }
            final int count = Math.min(runner.batchSize, left);
            List<float[]> output = null;
            try {
                output = runner.runAll(inputGen, tables, indexList, results.size(), count);
            } catch (RuntimeException e) {
                Log.w(TAG, POLICY_MODEL_PATH + " の推論に失敗しました: " + e.getMessage());
            }
            for (PolicyRows.Row row : policyRows.split(output, count, runner.batchSize)) {
                results.add((row == null) ? new Out(null, null)
                        : new Out(toSenteRate(tables.get(results.size()), row.value()), row.policy()));
            }
            if (policyRows.isBroken()) {
                replacePolicy();
            }
        }
        return results;
    }

    /** 残りの局面数から、使う Policy のモデルを選ぶ。小さいモデルに入りきるなら、小さい方が速い
     * @param left 残りの局面数
     * @return 使うモデル (無ければ null)
     */
    private Runner selectPolicyRunner(int left) {
        return ((this.largePolicy != null) && (this.policy.batchSize < left)) ? this.largePolicy : this.policy;
    }

    /** 失敗が続いた Policy のモデルを捨てる。CPU 以外だった場合は、CPU で作り直す */
    private void replacePolicy() {
        final Accelerator old = this.policyAccelerator;
        final Runner[] broken = {this.policy, this.largePolicy};
        this.policy = null;
        this.largePolicy = null;
        this.leaves = DEFAULT_LEAVES;
        this.policyAccelerator = Accelerator.NONE;
        policyRows.reset();
        for (Runner x : broken) {
            try {
                if (x != null) {
                    x.close();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "壊れたモデルを解放できませんでした: " + e.getMessage());
            }
        }
        if (old != Accelerator.CPU) {
            tryCreatePolicy(assetManager, Accelerator.CPU);
        }
        Log.w(TAG, "Policy のモデルを切り替えました: " + old + " → " + policyAccelerator);
    }

    /** まとめて推論する。失敗した局面は 1 局面ずつのモデルで計算し直し、失敗が続いたら CPU に切り替える
     * (GPU が対局中に使えなくなると、どの局面も 0.5 (互角) として読んでしまい、気づかないまま弱くなるため)
     * @param tables 局面テーブルのリスト
     * @param missList 推論する局面の tables の添字のリスト
     * @param start missList の中で推論を始める位置
     * @param count 推論する局面の数
     * @return モデルの出力 (両方で失敗した局面は NaN)
     */
    private float[] runBatchWithFallback(List<Table> tables, List<Integer> missList, int start, int count) {
        final Runner batchRunner = this.batch;
        final Runner singleRunner = this.single;
        final float[] output = fallback.run(
                (s, c) -> batchRunner.run(inputGen, tables, missList, s, c),
                (s, c) -> singleRunner.run(inputGen, tables, missList, s, c), start, count);
        if (fallback.failed()) {
            Log.w(TAG, BATCH_MODEL_PATH + " の推論に失敗したので、" + MODEL_PATH + " で計算し直しました: " + batchAccelerator);
        }
        if (fallback.isBroken()) {
            replaceBatch();
        }
        return output;
    }

    /** 失敗が続いた、まとめて推論するモデルを捨てる。CPU 以外だった場合は、CPU で作り直す */
    private void replaceBatch() {
        final Accelerator old = this.batchAccelerator;
        final Runner broken = this.batch;
        this.batch = null;
        this.batchAccelerator = Accelerator.NONE;
        fallback.reset();
        try {
            broken.close();
        } catch (RuntimeException e) {
            Log.w(TAG, "壊れたモデルを解放できませんでした: " + e.getMessage());
        }
        if (old != Accelerator.CPU) {
            tryCreateBatch(assetManager, Accelerator.CPU);
        }
        Log.w(TAG, "まとめて推論するモデルを切り替えました: " + old + " → " + batchAccelerator);
    }

    /** 残りの局面数から、使うモデルを選ぶ
     * 残りがバッチの大きさの半分 + 1 局面以上ならまとめて推論するモデル、それより少なければ 1 局面ずつのモデルを使う
     * (少ないときにまとめて推論すると、空いた枠を計算する無駄のほうが大きくなるため)
     * @param remain 残りの局面数
     * @return 使うモデル
     */
    private Runner selectRunner(int remain) {
        if (this.batch == null) {
            return this.single;
        }
        final int minCount = batch.batchSize / 2 + 1;
        return (minCount <= remain) ? this.batch : this.single;
    }

    /** モデルの出力を先手勝率にして結果に入れ、キャッシュする
     * @param tables 局面テーブルのリスト
     * @param missList 推論した局面の tables の添字のリスト
     * @param start missList の中で推論を始めた位置
     * @param count 推論した局面の数
     * @param output モデルの出力 (先頭から count 個が各局面の手番側から見た勝率)
     * @param results 結果 (tables と同じ順番。上書きする)
     */
    private void setResults(List<Table> tables, List<Integer> missList, int start, int count,
                            float[] output, Float[] results) {
        for (int j = 0; j < count; j++) {
            final int index = missList.get(start + j);
            final Table table = tables.get(index);
            if (Float.isFinite(output[j])) {  // 異常な出力は推論失敗扱い (null のまま、キャッシュもしない)
                results[index] = toSenteRate(table, output[j]);
            }
        }
    }

    /** モデルの出力を先手勝率にして、キャッシュする
     * @param table 推論した局面
     * @param output モデルの出力 (手番側から見た勝率)
     * @return 先手勝率
     */
    private float toSenteRate(Table table, float output) {
        // モデルの出力は手番側の勝率なので、後手番は反転して先手勝率にする
        final float result = (table.getSide() == 0) ? output : 1.0f - output;
        if (0 < cacheMaxSize) {
            // 呼び出し元が局面テーブルを書き換えることがあるので、コピーをキーにする
            cache.put(table.clone(), result);
        }
        return result;
    }

    /** キャッシュする局面数の上限を設定する
     * 上限を下げた場合は、キャッシュを空にする
     * @param cacheMaxSize キャッシュする局面数の上限 (0 の場合はキャッシュしない)
     */
    public void setCacheMaxSize(int cacheMaxSize) {
        onWorker(() -> {
            setCacheMaxSizeOnWorker(cacheMaxSize);
            return null;
        }, null);
    }

    /** キャッシュする局面数の上限を設定する (専用のスレッドで呼ぶ)
     * @param cacheMaxSize キャッシュする局面数の上限 (0 の場合はキャッシュしない)
     */
    private void setCacheMaxSizeOnWorker(int cacheMaxSize) {
        if (cacheMaxSize < this.cacheMaxSize) {
            this.cache.clear();
        }
        this.cacheMaxSize = Math.max(0, cacheMaxSize);
    }

    /** AutoCloseable を使って try 文でクローズできるようにする
     * テンソルバッファとモデルを解放し、アクセラレータを NONE に戻す。キャッシュも空にする。
     * 専用のスレッドも止めるので、close() の後は推論できない (推論の結果は null になる)
     */
    @Override
    public void close() {
        onWorker(() -> {
            closeOnWorker();
            return null;
        }, null);
        worker.shutdown();
    }

    /** 専用のスレッドで処理する (専用のスレッドから呼んだ場合は、そのまま処理する)
     * @param task 処理
     * @param <T> 処理の結果の型
     * @return 処理の結果
     * @throws RuntimeException 処理が例外を投げた場合 (例外はそのまま投げ直す)
     * @throws IllegalStateException close() の後に呼んだ場合や、待っている間に割り込まれた場合
     */
    private <T> T onWorker(Callable<T> task) {
        if (Thread.currentThread() == workerThread) {
            return callDirect(task);  // 専用のスレッドの中から呼ばれた (例えばモデルを作るときの試しの推論)
        }
        try {
            return worker.submit(task).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("推論を待っている間に割り込まれました", e);
        } catch (ExecutionException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException(cause);
        } catch (RejectedExecutionException e) {
            throw new IllegalStateException("close() の後に呼ばれました", e);
        }
    }

    /** 専用のスレッドで処理する。close() の後や割り込まれた場合は、代わりの値を返す
     * @param task 処理
     * @param fallback close() の後や割り込まれた場合に返す値
     * @param <T> 処理の結果の型
     * @return 処理の結果 (close() の後や割り込まれた場合は fallback)
     * @throws RuntimeException 処理が例外を投げた場合 (例外はそのまま投げ直す)
     */
    private <T> T onWorker(Callable<T> task, T fallback) {
        if (worker.isShutdown() && (Thread.currentThread() != workerThread)) {
            return fallback;
        }
        try {
            return onWorker(task);
        } catch (IllegalStateException e) {
            if ((e.getCause() instanceof RejectedExecutionException)
                    || (e.getCause() instanceof InterruptedException)) {
                return fallback;
            }
            throw e;
        }
    }

    /** 今のスレッドで処理する
     * @param task 処理
     * @param <T> 処理の結果の型
     * @return 処理の結果
     */
    private static <T> T callDirect(Callable<T> task) {
        try {
            return task.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** テンソルバッファとモデルを解放し、アクセラレータを NONE に戻す。キャッシュも空にする (専用のスレッドで呼ぶ) */
    private void closeOnWorker() {
        if (single != null) {
            single.close();
            single = null;
        }
        if (batch != null) {
            batch.close();
            batch = null;
        }
        if (policy != null) {
            policy.close();
            policy = null;
        }
        if (largePolicy != null) {
            largePolicy.close();
            largePolicy = null;
        }
        leaves = DEFAULT_LEAVES;
        accelerator = Accelerator.NONE;
        batchAccelerator = Accelerator.NONE;
        policyAccelerator = Accelerator.NONE;
        fallback.reset();
        policyRows.reset();
        cache.clear();
    }

    /**
     * 1 つのモデルと、その入出力のテンソルバッファ。
     * TFLiteManager が持ち続けて推論のたびに使い回し、TFLiteManager.close() でまとめて解放する。
     * 使うたびに解放するものではないので、AutoCloseable にはしない
     * (AutoCloseable にすると、try-with-resources を使っていないという警告が出るため)
     */
    private static final class Runner {
        /** コンパイル済みのモデル */
        private final CompiledModel compiledModel;

        /** 入力のテンソルバッファ */
        private final List<TensorBuffer> inputTensors;

        /** 出力のテンソルバッファ */
        private final List<TensorBuffer> outputTensors;

        /** モデルが 1 回の推論で受け取れる局面数 (モデルのバッチの大きさ) */
        private final int batchSize;

        /** まとめて推論するときのインプット (batchSize が 2 以上の場合だけ作る) */
        private final float[] batchInput;

        /** モデルを作る
         * @param am Asset Manager
         * @param path モデルのパス
         * @param target アクセラレータ
         * @param gpuPrecision GPU で計算する精度 (target が GPU のときだけ使う)
         * @param gpuBackend GPU の使い方 (target が GPU のときだけ使う。null は LiteRT の標準)
         * @throws LiteRtException モデルが作れない場合
         */
        Runner(AssetManager am, String path, Accelerator target,
               CompiledModel.GpuOptions.Precision gpuPrecision,
               CompiledModel.GpuOptions.Backend gpuBackend) throws LiteRtException {
            final CompiledModel.Options options = new CompiledModel.Options(target);
            if (target == Accelerator.GPU) {
                // 精度と使い方だけを指定し、ほかは null (LiteRT の標準値) のままにする
                options.setGpuOptions(new CompiledModel.GpuOptions(
                        null, null, null, gpuPrecision, null, null, null, null,
                        null, null, null, null, gpuBackend, null, null));
            }
            this.compiledModel = CompiledModel.create(am, path, options);
            List<TensorBuffer> in = null;
            List<TensorBuffer> out = null;
            try {
                in = this.compiledModel.createInputBuffers();
                out = this.compiledModel.createOutputBuffers();
                this.batchSize = detectBatchSize(in, out);
            } catch (LiteRtException | RuntimeException e) {
                closeBuffers(in);
                closeBuffers(out);
                this.compiledModel.close();
                throw e;
            }
            this.inputTensors = in;
            this.outputTensors = out;
            this.batchInput = (1 < this.batchSize) ? new float[this.batchSize * InputGen.INPUT_SIZE] : null;
        }

        /** 局面テーブルを最大 batchSize 個まとめて推論する
         * @param inputGen 局面テーブルをインプットに変換するもの
         * @param tables 局面テーブルのリスト
         * @param indexList 推論する局面の tables の添字のリスト
         * @param start indexList の中で推論を始める位置
         * @param count 推論する局面の数 (batchSize 以下)
         * @return モデルの出力 (先頭から count 個が、各局面の手番側から見た勝率)。失敗した場合は null
         */
        float[] run(InputGen inputGen, List<Table> tables, List<Integer> indexList, int start, int count) {
            final List<float[]> outputs = runAll(inputGen, tables, indexList, start, count);
            return ((outputs != null) && (count <= outputs.getFirst().length)) ? outputs.getFirst() : null;
        }

        /** 局面テーブルを最大 batchSize 個まとめて推論し、全部の出力を返す
         * @param inputGen 局面テーブルをインプットに変換するもの
         * @param tables 局面テーブルのリスト
         * @param indexList 推論する局面の tables の添字のリスト
         * @param start indexList の中で推論を始める位置
         * @param count 推論する局面の数 (batchSize 以下)
         * @return モデルの出力 (モデルの出力の順)。失敗した場合は null
         */
        List<float[]> runAll(InputGen inputGen, List<Table> tables, List<Integer> indexList, int start, int count) {
            try {
                //
                // インプットとして書き込む
                if (batchInput == null) {
                    inputGen.updateTable(tables.get(indexList.get(start)));
                    inputTensors.getFirst().writeFloat(inputGen.getInput());
                } else {
                    for (int j = 0; j < count; j++) {
                        inputGen.updateTable(tables.get(indexList.get(start + j)));
                        System.arraycopy(inputGen.getInput(), 0,
                                batchInput, j * InputGen.INPUT_SIZE, InputGen.INPUT_SIZE);
                    }
                    // 余った枠は前回のデータのままで良い (結果は使わない)
                    inputTensors.getFirst().writeFloat(batchInput);
                }
                //
                // 推論する
                compiledModel.run(inputTensors, outputTensors);
                //
                // 1次元の結果を得る
                final List<float[]> outputs = new ArrayList<>(outputTensors.size());
                for (TensorBuffer buffer : outputTensors) {
                    outputs.add(buffer.readFloat());
                }
                return outputs;
            } catch (LiteRtException e) {
                Log.w(TAG, "推論に失敗しました: " + e.getMessage());
                return null;
            }
        }

        /** モデルが 1 回の推論で受け取れる局面数を調べる
         * 入力のテンソルバッファの大きさを 1 局面分のインプットの大きさで割って求める
         * @param in 入力のテンソルバッファ
         * @param out 出力のテンソルバッファ
         * @return 1 回の推論で受け取れる局面数 (分からない場合は 1)
         * @throws IllegalStateException モデルの入力が 1 局面分より小さい (チャネル数が違う) 場合
         */
        private static int detectBatchSize(List<TensorBuffer> in, List<TensorBuffer> out) {
            final int inputLength;
            try {
                inputLength = in.getFirst().readFloat().length;
            } catch (Exception e) {
                return 1;  // 大きさが分からない
            }
            if (inputLength < InputGen.INPUT_SIZE) {
                // チャネル数が違う古いモデル (学習し直していない) を使っている
                throw new IllegalStateException("モデルの入力の大きさが合いません: model=" + inputLength
                        + " InputGen=" + InputGen.INPUT_SIZE + " (チャネル数=" + InputGen.MAX_CHANNEL + ")");
            }
            try {
                final int outputLength = out.getFirst().readFloat().length;
                final int size = inputLength / InputGen.INPUT_SIZE;
                // 出力も局面数分ある場合だけまとめて推論する
                return ((1 < size) && (size <= outputLength)) ? size : 1;
            } catch (Exception e) {
                return 1;
            }
        }

        /** テンソルバッファとモデルを解放する */
        void close() {
            closeBuffers(inputTensors);
            closeBuffers(outputTensors);
            compiledModel.close();
        }

        /** テンソルバッファを解放する
         * @param buffers テンソルバッファのリスト (null の場合は何もしない)
         */
        private static void closeBuffers(List<TensorBuffer> buffers) {
            if (buffers == null) {
                return;
            }
            for (TensorBuffer b : buffers) {
                b.close();
            }
        }
    }
}
