package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.tool.MyPropertiesAccess;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.PolicyTenso;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import org.tensorflow.Result;
import org.tensorflow.SavedModelBundle;
import org.tensorflow.SessionFunction;
import org.tensorflow.Signature;
import org.tensorflow.Tensor;
import org.tensorflow.ndarray.Shape;
import org.tensorflow.ndarray.buffer.FloatDataBuffer;
import org.tensorflow.proto.ConfigProto;
import org.tensorflow.types.TFloat32;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

/**
 * TensorFlow (SavedModel) で評価値を求めるクラス (PC 用)。
 * <p>
 * A001_create_mobilenetv5.py が model.export() で保存した SavedModel を読み込む。
 * TensorFlow Java には Windows 用のネイティブライブラリが無いので、Linux (WSL) で動かすこと。
 * </p>
 * <ul>
 * <li>入出力の名前は SavedModel のシグネチャ (serving_default) から取得する</li>
 * <li>入力は [局面数, 9, 9, チャネル数] の形にして、まとめて推論する</li>
 * <li>モデルの出力は手番側の勝率なので、後手番は反転して先手勝率にする (TFLiteManager と同じ)</li>
 * <li>GPU 版の TensorFlow (run_search.sh が GPU を見つけた場合) では、複数のスレッドの推論を BatchMerger で 1 回にまとめる</li>
 * </ul>
 */
public class TFLiteManagerLinux implements AutoCloseable, PolicyTenso {

    /** 1 回の推論で Policy を計算する局面の数 (モデルが、入力の先頭のこの数だけ計算する)。
     * GPU のときに、探索が 1 回にまとめる局面の数でもある。端末の model_policy_large.tflite と同じ数にする */
    static final int POLICY_ROWS = 64;

    /** 読み込んだモデルが、Policy を計算する局面の数 (前に作ったモデルは POLICY_ROWS より少ないことがある) */
    private int policyRows = POLICY_ROWS;

    /** Policy 付きの SavedModel のフォルダ名 (A004_create_policy.py の保存先。勝率も出力する) */
    public static final String POLICY_MODEL_NAME = "policy_saved_model";

    /** Policy の出力の名前 (Policy の無いモデルなら null) */
    private String policyName;

    /** 推論を頼む 1 局面
     * @param table 局面
     * @param policy true: Policy も求める
     */
    private record Item(Table table, boolean policy) {
    }

    /** モデルの出力 (勝率は手番側)
     * @param values 勝率
     * @param policies Policy (先頭から、頼まれた数だけ)
     */
    private record Raw(float[] values, float[][] policies) {
    }

    /** SavedModel のフォルダ名 (A001_create.py の model_name_saved_model) */
    public static final String SAVED_MODEL_NAME = "model_saved_model";

    /** 1 回の推論でまとめる局面数の上限 (CPU) */
    public static final int MAX_BATCH = 256;

    /** 1 回の推論でまとめる局面数の上限 (GPU。GPU はまとめるほど速い) */
    public static final int MAX_BATCH_GPU = 1024;

    /** 推論に渡す局面数の最小の大きさ (これより少ないときは空の局面で埋める) */
    static final int MIN_PADDED_BATCH = 16;

    /** 256 を超えたときに切り上げる刻み */
    static final int PADDED_STEP = 128;

    /** 推論に渡す局面数を、決まった大きさに切り上げる。
     * TensorFlow は入力の大きさ (局面数) が初めての値のときに、その大きさ用の準備をやり直すので、とても遅い
     * (RTX 4060 で、局面数を毎回変えると 1 回 100 ms 以上。同じ大きさなら 256 局面で約 11 ms)。
     * 16, 32, 64, 128, 256 と、それより上は 128 刻みにして、大きさの種類を少なくする
     * @param count 実際の局面数
     * @return 推論に渡す局面数 (count 以上)
     */
    static int paddedBatch(int count) {
        if (count <= MIN_PADDED_BATCH) {
            return MIN_PADDED_BATCH;
        }
        if (count <= 256) {
            return Integer.highestOneBit(count - 1) << 1;  // 2 のべき乗に切り上げる
        }
        return ((count + PADDED_STEP - 1) / PADDED_STEP) * PADDED_STEP;
    }

    /** 推論に渡す局面数の種類 (paddedBatch() が返す値) を、小さい順に全部求める
     * @param max 1 回の推論に渡す局面数の上限
     * @return 局面数のリスト
     */
    static List<Integer> paddedSizes(int max) {
        return IntStream.rangeClosed(1, max).map(TFLiteManagerLinux::paddedBatch).distinct().boxed().toList();
    }

    /** GPU 版で、対局の前に全部の大きさの推論を済ませておく (CPU 版やモデルが無い場合は何もしない)。
     * TensorFlow は、初めての大きさの推論のときに GPU の準備をするので、数秒かかることがある。
     * 対局中に準備が始まると、その間は 1 局面も読めず、残り時間が少ないときにランダムな手を指してしまう
     */
    public void warmUp() {
        if ((merger == null) || !isAvailable()) {
            return;
        }
        final long start = System.nanoTime();
        final Table table = new Table(null, 0);
        try {
            for (int size : paddedSizes(maxBatch)) {
                for (int i = 0; i < WARM_UP_REPEAT; i++) {
                    if (hasPolicy()) {
                        inferPolicyBatch(Collections.nCopies(size, table), List.of());
                    } else {
                        runCompiledModelBatch(Collections.nCopies(size, table));
                    }
                }
            }
        } catch (RuntimeException e) {
            System.out.println("GPU の準備に失敗しました (対局は続けます): " + e);
        }
        System.out.println("GPU の準備が終わりました: " + (System.nanoTime() - start) / 1_000_000 + " ms");
    }

    /** warmUp() で、1 つの大きさを推論する回数 (2 回目に XLA のコンパイルをすることがある) */
    private static final int WARM_UP_REPEAT = 2;

    /** GPU 版の TensorFlow を使っているか (run_search.sh が GPU を見つけたときに付ける javacpp の設定) */
    public static final String PLATFORM_EXTENSION = "org.bytedeco.javacpp.platform.extension";

    /** 複数のスレッドの推論を 1 回にまとめるか (標準: GPU 版を使っている場合だけ true) */
    public static final String MERGE_PROPERTY = "shogio.tf.merge";

    /** 複数のスレッドの推論をまとめる仕組み (まとめない場合は null) */
    private final BatchMerger<Item, Out> merger;

    /** 1 回の推論でまとめる局面数の上限 */
    private final int maxBatch;

    /** モデル (読み込めなかった場合は null) */
    private volatile SavedModelBundle model;

    /** 推論に使うシグネチャの関数 */
    private volatile SessionFunction function;

    /** 推論した局面数 */
    private final AtomicLong evalCount = new AtomicLong();

    /** 推論した回数 */
    private final AtomicLong callCount = new AtomicLong();

    /** 推論にかかった時間 (ナノ秒、全スレッドの合計) */
    private final AtomicLong evalNanos = new AtomicLong();

    /** 入力の名前 */
    private String inputName;

    /** 出力の名前 */
    private String outputName;

    /** input gen (InputGen は作業用の配列を持つので、スレッドごとに作る) */
    private final ThreadLocal<InputGen> inputGen = ThreadLocal.withInitial(InputGen::new);

    /** コンストラクタ。
     * 対局に使う model (playModelDir()) を読み込む。
     * 読み込めなかった場合は、推論結果が null になる
     */
    public TFLiteManagerLinux() {
        this(playModelDir());
    }

    /** コンストラクタ
     * @param modelDir SavedModel のフォルダ (null の場合は読み込まない)
     */
    public TFLiteManagerLinux(String modelDir) {
        final boolean merge = isMergeEnabled();
        this.maxBatch = merge ? MAX_BATCH_GPU : MAX_BATCH;
        this.merger = merge ? new BatchMerger<>(t -> Arrays.asList(runDirect(t)), MAX_BATCH_GPU) : null;
        if (modelDir == null) {
            return;
        }
        waitInferenceAtShutdown();
        try {
            load(modelDir);
        } catch (RuntimeException e) {
            System.out.println("モデルを読み込めませんでした: " + modelDir + " " + e);
            close();
        }
    }

    /** 標準の SavedModel のフォルダを求める。
     * config.properties の app.model.dir (学習した model の置き場。Python 側と同じ設定) の下の model_saved_model
     * @return SavedModel のフォルダ (求められない場合は null)
     */
    public static String defaultModelDir() {
        final String root = modelRootDir();
        return (root == null) ? null : new File(root, SAVED_MODEL_NAME).toString();
    }

    /** 対局に使う SavedModel のフォルダを求める。Policy 付きの model があれば、そちらを使う。
     * 学習データを作る探索 (A004DBSearch など) は、defaultModelDir() の model (Policy なし) を使う
     * @return SavedModel のフォルダ (求められない場合は null)
     */
    public static String playModelDir() {
        final String root = modelRootDir();
        return (root == null) ? null : playModelDirOf(new File(root)).toString();
    }

    /** 置き場の中から、対局に使う SavedModel のフォルダを選ぶ
     * @param root 学習した model の置き場
     * @return Policy 付きの model。無い場合や、勝率の model より古い (学習し直した後に Policy を学習していない) 場合は、
     *         勝率だけの model
     */
    static File playModelDirOf(File root) {
        final File value = new File(root, SAVED_MODEL_NAME);
        final File policy = new File(root, POLICY_MODEL_NAME);
        final long policyTime = new File(policy, "saved_model.pb").lastModified();  // 無ければ 0
        return ((0 < policyTime) && (new File(value, "saved_model.pb").lastModified() <= policyTime)) ? policy : value;
    }

    /** config.properties の app.model.kind の代わりに使う model の種類を渡す Java のシステムプロパティ
     * (FightMatch で、種類の違う model どうしを指させるときに使う) */
    public static final String MODEL_KIND_PROPERTY = "shogio.model.kind";

    /** 学習する model の種類の既定値 (config.properties に app.model.kind が無い場合) */
    public static final String DEFAULT_MODEL_KIND = "resnet";

    /** 学習した model の置き場 (model.keras、model_saved_model などがあるフォルダ) を求める。
     * config.properties の app.model.dir と app.model.kind から決める (Python の A001_create.model_dir_of() と同じ決まり)
     * @return 置き場 (実行している OS で使えるパス。求められない場合は null)
     */
    public static String modelRootDir() {
        try {
            final String kind = modelKind(MyPropertiesAccess.getString(PropertyDefine.APP_MODEL_KIND));
            return modelRootDirOf(MyPropertiesAccess.getString(PropertyDefine.APP_MODEL_DIR),
                    PropertyDefine.APP_MODEL_KIND.equals(kind) ? null : kind);
        } catch (IOException e) {
            return null;
        }
    }

    /** 使う model の種類 (システムプロパティ shogio.model.kind があれば、そちらを優先する)
     * @param configKind config.properties の app.model.kind の値
     * @return model の種類
     */
    static String modelKind(String configKind) {
        return System.getProperty(MODEL_KIND_PROPERTY, configKind);
    }

    /** model の種類ごとの置き場を求める
     * @param modelDir app.model.dir の値 (Windows のパスでもよい)
     * @param kind model の種類 (null や空なら resnet)。resnet は modelDir そのもの、ほかは「modelDir + _ + 種類」
     * @return 置き場 (実行している OS で使えるパス)
     */
    static String modelRootDirOf(String modelDir, String kind) {
        final String local = MyPropertiesAccess.toLocalPath(modelDir);
        final String k = (kind == null) ? "" : kind.trim();
        if (k.isEmpty() || k.equals(DEFAULT_MODEL_KIND)) {
            return local;
        }
        return local.replaceAll("[/\\\\]+$", "") + "_" + k;
    }

    /** SavedModel を読み込み、入出力の名前を決める
     * @param modelDir SavedModel のフォルダ
     */
    private void load(String modelDir) {
        // 小さな推論を多くのスレッドから同時に呼ぶので、1 つの演算は 1 スレッドで計算する (intra=1)。
        // 演算を実行するスレッド (inter) は Session 全体で共有されるので CPU 数にする
        // (1 にすると、複数のスレッドから呼んでも 1 つずつしか推論できない)。
        // TensorFlow の Session は複数スレッドから同時に呼べる
        final ConfigProto config = ConfigProto.newBuilder()
                .setIntraOpParallelismThreads(1)
                .setInterOpParallelismThreads(Runtime.getRuntime().availableProcessors())
                .build();
        this.model = SavedModelBundle.loader(modelDir)
                .withTags(SavedModelBundle.DEFAULT_TAG)
                .withConfigProto(config)
                .load();
        this.function = model.function(Signature.DEFAULT_KEY);
        final Signature signature = function.signature();
        if ((signature.inputNames().size() != 1) || (2 < signature.outputNames().size())) {
            throw new IllegalStateException("入出力の数が合いません: " + signature);
        }
        this.inputName = signature.inputNames().iterator().next();
        this.modelChannels = (int) signature.getInputs().get(inputName).shape.get(3);
        if ((modelChannels != InputGen.MAX_CHANNEL) && (modelChannels != OLD_CHANNELS)) {
            throw new IllegalStateException("モデルの入力のチャネル数が合いません: model=" + modelChannels
                    + " InputGen=" + InputGen.MAX_CHANNEL);
        }
        final boolean two = signature.outputNames().size() == 2;
        this.outputName = two ? "value" : signature.outputNames().iterator().next();
        this.policyName = two ? "policy" : null;
        if (two) {
            this.policyRows = detectPolicyRows();
        }
        System.out.println("モデルを読み込みました: " + modelDir
                + " input=" + inputName + " output=" + outputName
                + ((merger != null) ? " (GPU 版: 複数のスレッドの推論を 1 回にまとめる)" : ""));
    }

    /** 空の局面を POLICY_ROWS 個渡し、モデルが Policy を計算する局面の数を調べる
     * @return 局面の数 (POLICY_ROWS 以下)
     */
    private int detectPolicyRows() {
        try (TFloat32 input = newInputTensor(POLICY_ROWS);
             Result result = function.call(Map.of(inputName, input))) {
            // 出力の Tensor は Result が解放する
            //noinspection resource
            return (int) result.get(policyName).orElseThrow().shape().get(0);
        }
    }

    /** モデルが使えるか
     * @return true:使える
     */
    public boolean isAvailable() {
        return this.function != null;
    }

    /** 1 局面の先手勝率を求める
     * @param table 局面テーブル
     * @return 先手勝率 (モデルが無い場合や推論に失敗した場合は null)
     * @throws RuntimeException 推論に失敗した場合
     */
    @Override
    public Float runCompiledModel(Table table) throws RuntimeException {
        return runCompiledModelBatch(List.of(table))[0];
    }

    /** 複数の局面の先手勝率をまとめて求める
     * @param tables 局面テーブルのリスト
     * @return 先手勝率の配列 (tables と同じ順番。モデルが無い場合や異常な出力の局面は null)
     * @throws RuntimeException 推論に失敗した場合
     */
    @Override
    public Float[] runCompiledModelBatch(List<Table> tables) throws RuntimeException {
        final List<Out> outs = runPolicyBatch(List.of(), tables);
        final Float[] results = new Float[outs.size()];
        for (int i = 0; i < results.length; i++) {
            results[i] = outs.get(i).value();
        }
        return results;
    }

    @Override
    public boolean hasPolicy() {
        return (this.function != null) && (this.policyName != null);
    }

    /** 端末のアプリと同じ探索になるように、GPU なら端末の GPU 用のモデル (model_policy_large.tflite) と同じ数をまとめる */
    @Override
    public int leaves() {
        return leaves(isGpuBuild());
    }

    /** まとめる局面の数
     * @param gpu true: GPU で推論する
     * @return 局面の数
     */
    static int leaves(boolean gpu) {
        return gpu ? POLICY_ROWS : DEFAULT_LEAVES;
    }

    /** 推論の速さをタブレットに合わせる係 (合わせない場合は null) */
    private final TabletSpeed tabletSpeed = Boolean.getBoolean(TabletSpeed.PROPERTY) ? new TabletSpeed() : null;

    @Override
    public List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables) {
        return (tabletSpeed == null) ? inferPolicyBatch(policyTables, tables)
                : tabletSpeed.run(policyTables.size(), tables.size(), () -> inferPolicyBatch(policyTables, tables));
    }

    /** Policy 付きの推論をする
     * @param policyTables Policy も求める局面
     * @param tables 勝率だけを求める局面
     * @return 推論の結果 (policyTables、tables の順)
     */
    private List<Out> inferPolicyBatch(List<Table> policyTables, List<Table> tables) {
        final List<Item> items = new ArrayList<>(policyTables.size() + tables.size());
        for (Table t : policyTables) {
            items.add(new Item(t, true));
        }
        for (Table t : tables) {
            items.add(new Item(t, false));
        }
        return ((merger == null) || (this.function == null)) ? Arrays.asList(runDirect(items)) : merger.run(items);
    }

    /** GPU 版の TensorFlow を使っているか
     * @return true: GPU 版 (javacpp の platform.extension に gpu が入っている)
     */
    public static boolean isGpuBuild() {
        return System.getProperty(PLATFORM_EXTENSION, "").contains("gpu");
    }

    /** 複数のスレッドの推論を 1 回にまとめるか。
     * GPU は複数のスレッドから同時に呼ぶと取り合って遅くなり、まとめるほど速いので、GPU 版ではまとめる。
     * CPU は各スレッドが同時に計算した方が速いので、まとめない。
     * システムプロパティ shogio.tf.merge で変えられる
     * @return true: まとめる
     */
    static boolean isMergeEnabled() {
        return Boolean.parseBoolean(System.getProperty(MERGE_PROPERTY, String.valueOf(isGpuBuild())));
    }

    /** 推論中は読み取りロックを持つ。{@link #stopForExit(int)} が書き込みロックを取ると、推論を始められなくなる */
    private final ReentrantReadWriteLock exitLock = new ReentrantReadWriteLock(true);

    /** プロセスを終える直前に呼び、動いている推論が終わるのを待って、新しい推論を始められなくする。
     * 推論中に System.exit() を呼ぶと、GPU のライブラリの後片付けと推論がぶつかって、プロセスが異常終了する。
     * ロックは返さないので、この後に推論を呼んだスレッドは、プロセスが終わるまで止まる
     * @param seconds 待つ時間の上限 (秒)
     * @return true: 推論が止まった。false: 時間内に止まらなかった
     */
    public boolean stopForExit(int seconds) {
        try {
            return exitLock.writeLock().tryLock(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 対局プログラムから止められたとき (SIGTERM) も、推論が終わるのを待ってから終わるようにする */
    private void waitInferenceAtShutdown() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (!exitLock.isWriteLocked()) {  // stopForExit() を呼んだ後なら、待たなくてよい
                stopForExit(SHUTDOWN_WAIT_SECONDS);
            }
        }));
    }

    /** 止められたときに、推論が終わるのを待つ時間の上限 (秒) */
    private static final int SHUTDOWN_WAIT_SECONDS = 3;

    /** 複数の局面を、ほかのスレッドとまとめずに推論する。
     * モデルは先頭の policyRows 局面だけ Policy を計算するので、Policy を頼まれた局面を先頭に集める
     * @param items 推論する局面
     * @return 結果 (items と同じ順番。モデルが無い場合や異常な出力の局面は、勝率が null)
     * @throws RuntimeException 推論に失敗した場合
     */
    private Out[] runDirect(List<Item> items) throws RuntimeException {
        final Out[] results = new Out[items.size()];
        Arrays.fill(results, new Out(null, null));
        final SessionFunction f = this.function;
        if (f == null) {
            return results;
        }
        final int[] policyAt = IntStream.range(0, results.length).filter(i -> items.get(i).policy()).toArray();
        final int[] valueAt = IntStream.range(0, results.length).filter(i -> !items.get(i).policy()).toArray();
        int p = 0;
        int v = 0;
        while ((p < policyAt.length) || (v < valueAt.length)) {
            final int policyCount = Math.min(policyRows, policyAt.length - p);
            final int count = policyCount + Math.min(maxBatch - policyCount, valueAt.length - v);
            final int[] at = new int[count];
            final List<Table> tables = new ArrayList<>(count);
            for (int j = 0; j < count; j++) {
                at[j] = (j < policyCount) ? policyAt[p++] : valueAt[v++];
                tables.add(items.get(at[j]).table());
            }
            final long t0 = System.nanoTime();
            final Raw output;
            exitLock.readLock().lock();
            try {
                output = runModel(f, tables, 0, count, policyCount);
            } finally {
                exitLock.readLock().unlock();
            }
            evalNanos.addAndGet(System.nanoTime() - t0);
            evalCount.addAndGet(count);
            callCount.incrementAndGet();
            for (int j = 0; j < count; j++) {
                final float result = output.values()[j];
                if (Float.isNaN(result) || Float.isInfinite(result)) {
                    continue;  // 異常な出力は推論失敗扱い
                }
                // モデルの出力は手番側の勝率なので、後手番は反転して先手勝率にする
                results[at[j]] = new Out((tables.get(j).getSide() == 0) ? result : 1.0f - result,
                        (j < output.policies().length) ? output.policies()[j] : null);
            }
        }
        return results;
    }

    /** 推論の統計を文字列にする (局面数、回数、1 局面あたりの時間)
     * @return 推論の統計
     */
    public String getStatistics() {
        final long n = evalCount.get();
        final long calls = callCount.get();
        return String.format(Locale.JAPANESE, "eval=%,d calls=%,d avgBatch=%.1f %.1fus/局面",
                n, calls, (calls == 0) ? 0.0 : (double) n / calls,
                (n == 0) ? 0.0 : evalNanos.get() / 1000.0 / n);
    }

    /** 局面をまとめて推論する
     * @param f 推論に使うシグネチャの関数
     * @param tables 局面テーブルのリスト
     * @param start 推論を始める位置
     * @param count 推論する局面の数
     * @param policyCount Policy を取り出す局面の数 (先頭から)
     * @return モデルの出力 (手番側の勝率と Policy)
     */
    private Raw runModel(SessionFunction f, List<Table> tables, int start, int count, int policyCount) {
        // 局面数を決まった大きさに切り上げ、余りは 0 (空の入力) で埋める。余りの出力は使わない
        final int padded = paddedBatch(count);
        if (merger == null) {
            // CPU 版は複数のスレッドが同時に呼ぶので、入力の Tensor は毎回作る
            try (TFloat32 inputTensor = newInputTensor(padded)) {
                fillInput(inputTensor, tables, start, count, 0, padded);
                return callModel(f, inputTensor, count, policyCount);
            }
        }
        // GPU 版は BatchMerger が 1 度に 1 つしか呼ばないので、大きさごとの Tensor を使い回す
        final CachedInput cached = inputCache.computeIfAbsent(padded, p -> new CachedInput(newInputTensor(p)));
        // 前回より局面が少ない場合は、前回の局面が残っている所だけを 0 に戻す
        fillInput(cached.tensor, tables, start, count, Math.min(cached.filled, padded), padded);
        cached.filled = count;
        return callModel(f, cached.tensor, count, policyCount);
    }

    /** 使い回す入力の Tensor (GPU 版。BatchMerger の計算する役だけが使う) */
    private static final class CachedInput {
        /** 入力の Tensor */
        final TFloat32 tensor;
        /** 局面を書き込んだ数 (これより後ろは 0) */
        int filled;

        /** コンストラクタ
         * @param tensor 入力の Tensor (全部 0 にしてあること)
         */
        CachedInput(TFloat32 tensor) {
            this.tensor = tensor;
            this.filled = 0;
        }
    }

    /** 局面数ごとの、使い回す入力の Tensor (GPU 版だけ使う。close() で解放する) */
    private final Map<Integer, CachedInput> inputCache = new HashMap<>();

    /** 王手のチャネルを足す前の model の、入力のチャネル数 */
    private static final int OLD_CHANNELS = InputGen.MAX_CHANNEL - (InputGen.DANGER_CHANNEL - InputGen.CHECK_CHANNEL);

    /** 読み込んだモデルの入力のチャネル数 (InputGen.MAX_CHANNEL か OLD_CHANNELS) */
    private int modelChannels = InputGen.MAX_CHANNEL;

    /** 1 局面分の 0 (入力の余りを 0 に戻すのに使う) */
    private static final float[] ZERO_INPUT = new float[InputGen.INPUT_SIZE];

    /** 1 局面分の入力の大きさ
     * @return 大きさ (float の数)
     */
    private int inputSize() {
        return TableDefine.B_MAX * TableDefine.B_MAX * modelChannels;
    }

    /** 王手のチャネルを足す前の model に渡すために、入力から王手のチャネルを抜く
     * @param input InputGen の入力
     * @return 王手のチャネルが無い入力
     */
    static float[] removeCheck(float[] input) {
        final int squares = TableDefine.B_MAX * TableDefine.B_MAX;
        final float[] result = new float[squares * OLD_CHANNELS];
        for (int p = 0; p < squares; p++) {
            final int from = p * InputGen.MAX_CHANNEL;
            final int to = p * OLD_CHANNELS;
            System.arraycopy(input, from, result, to, InputGen.CHECK_CHANNEL);
            System.arraycopy(input, from + InputGen.DANGER_CHANNEL, result, to + InputGen.CHECK_CHANNEL,
                    InputGen.MAX_CHANNEL - InputGen.DANGER_CHANNEL);
        }
        return result;
    }

    /** 入力の Tensor を作り、全部 0 にする
     * (以前は Java の配列に入力を作ってから Tensor にコピーしていたが、配列の確保とコピーに時間がかかるので、
     * Tensor に直接書き込む。Tensor を作った直後の中身は決まっていないので、0 で埋める)
     * @param padded 局面数
     * @return 入力の Tensor
     */
    private TFloat32 newInputTensor(int padded) {
        final TFloat32 tensor = TFloat32.tensorOf(
                Shape.of(padded, TableDefine.B_MAX, TableDefine.B_MAX, modelChannels));
        final FloatDataBuffer data = tensor.asRawTensor().data().asFloats();
        for (int j = 0; j < padded; j++) {
            data.offset((long) j * inputSize()).write(ZERO_INPUT, 0, inputSize());
        }
        return tensor;
    }

    /** 局面を入力の Tensor に書き込む (InputGen の結果を直接書き込む)
     * @param tensor 入力の Tensor
     * @param tables 局面テーブルのリスト
     * @param start 書き込む最初の局面の位置
     * @param count 書き込む局面の数
     * @param dirty 0 以外が残っている局面の数 (count からここまでを 0 に戻す)
     * @param padded Tensor の局面数
     */
    private void fillInput(TFloat32 tensor, List<Table> tables, int start, int count, int dirty, int padded) {
        final InputGen gen = inputGen.get();
        final FloatDataBuffer data = tensor.asRawTensor().data().asFloats();
        for (int j = 0; j < count; j++) {
            gen.updateTable(tables.get(start + j));
            data.offset((long) j * inputSize()).write(
                    (modelChannels == InputGen.MAX_CHANNEL) ? gen.getInput() : removeCheck(gen.getInput()));
        }
        for (int j = count; j < Math.min(dirty, padded); j++) {
            data.offset((long) j * inputSize()).write(ZERO_INPUT, 0, inputSize());
        }
    }

    /** 入力の Tensor でモデルを呼ぶ
     * @param f 推論に使うシグネチャの関数
     * @param inputTensor 入力の Tensor (閉じない)
     * @param count 出力を取り出す局面の数
     * @param policyCount Policy を取り出す局面の数 (先頭から)
     * @return モデルの出力 (手番側の勝率と Policy)
     */
    private Raw callModel(SessionFunction f, TFloat32 inputTensor, int count, int policyCount) {
        try (Result result = f.call(Map.of(inputName, inputTensor))) {
            // 出力の Tensor は Result が持っていて、Result の close() で一緒に解放される。
            // ここで try-with-resources にすると二重に解放するので、閉じない
            //noinspection resource
            final Tensor tensor = result.get(outputName).orElseGet(() -> result.get(0));
            final TFloat32 out = (TFloat32) tensor;
            final float[] output = new float[count];
            final boolean is2d = out.shape().numDimensions() == 2;
            for (int j = 0; j < count; j++) {
                output[j] = is2d ? out.getFloat(j, 0) : out.getFloat(j);
            }
            final float[][] policies = new float[(policyName == null) ? 0 : policyCount][];
            if (0 < policies.length) {
                //noinspection resource
                final TFloat32 policy = (TFloat32) result.get(policyName).orElseThrow();
                final FloatDataBuffer data = policy.asRawTensor().data().asFloats();
                final int size = (int) policy.shape().get(1);
                for (int j = 0; j < policies.length; j++) {
                    policies[j] = new float[size];
                    data.offset((long) j * size).read(policies[j]);
                }
            }
            return new Raw(output, policies);
        }
    }

    /** モデルと、使い回している入力の Tensor を解放する (推論が全部終わってから呼ぶこと) */
    @Override
    public synchronized void close() {
        this.function = null;
        for (CachedInput cached : inputCache.values()) {
            cached.tensor.close();
        }
        inputCache.clear();
        if (model == null) {
            return;
        }
        model.close();
        model = null;
    }
}
