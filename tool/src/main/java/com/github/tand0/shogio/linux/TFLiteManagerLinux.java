package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.tool.MyPropertiesAccess;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TensoInterface;

import org.tensorflow.Result;
import org.tensorflow.SavedModelBundle;
import org.tensorflow.SessionFunction;
import org.tensorflow.Signature;
import org.tensorflow.Tensor;
import org.tensorflow.ndarray.Shape;
import org.tensorflow.ndarray.buffer.DataBuffers;
import org.tensorflow.proto.ConfigProto;
import org.tensorflow.types.TFloat32;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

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
 * </ul>
 */
public class TFLiteManagerLinux implements AutoCloseable, TensoInterface {

    /** SavedModel のフォルダ名 (A001_create_mobilenetv5.py の model_name_savedmodel) */
    public static final String SAVED_MODEL_NAME = "model_savedmodel";

    /** 1 回の推論でまとめる局面数の上限 */
    public static final int MAX_BATCH = 256;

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
     * app.db.eval のフォルダ (A001_create_mobilenetv5.py の保存先) の model_savedmodel を読み込む。
     * 読み込めなかった場合は、推論結果が null になる
     */
    public TFLiteManagerLinux() {
        this(defaultModelDir());
    }

    /** コンストラクタ
     * @param modelDir SavedModel のフォルダ (null の場合は読み込まない)
     */
    public TFLiteManagerLinux(String modelDir) {
        if (modelDir == null) {
            return;
        }
        try {
            load(modelDir);
        } catch (RuntimeException e) {
            System.out.println("モデルを読み込めませんでした: " + modelDir + " " + e);
            close();
        }
    }

    /** 標準の SavedModel のフォルダを求める
     * @return SavedModel のフォルダ (求められない場合は null)
     */
    public static String defaultModelDir() {
        try {
            final String evalDb = MyPropertiesAccess.toLocalPath(
                    MyPropertiesAccess.getString(PropertyDefine.APP_DB_EVAL));
            final File parent = new File(evalDb).getAbsoluteFile().getParentFile();
            return new File(parent, SAVED_MODEL_NAME).toString();
        } catch (IOException e) {
            return null;
        }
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
        if ((signature.inputNames().size() != 1) || (signature.outputNames().size() != 1)) {
            throw new IllegalStateException("入出力が 1 つではありません: " + signature);
        }
        this.inputName = signature.inputNames().iterator().next();
        this.outputName = signature.outputNames().iterator().next();
        System.out.println("モデルを読み込みました: " + modelDir
                + " input=" + inputName + " output=" + outputName);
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
        final Float[] results = new Float[tables.size()];
        final SessionFunction f = this.function;
        if (f == null) {
            return results;
        }
        for (int start = 0; start < tables.size(); start += MAX_BATCH) {
            final int count = Math.min(MAX_BATCH, tables.size() - start);
            final long t0 = System.nanoTime();
            final float[] output = runModel(f, tables, start, count);
            evalNanos.addAndGet(System.nanoTime() - t0);
            evalCount.addAndGet(count);
            callCount.incrementAndGet();
            for (int j = 0; j < count; j++) {
                float result = output[j];
                if (Float.isNaN(result) || Float.isInfinite(result)) {
                    continue;  // 異常な出力は推論失敗扱い (null のまま)
                }
                // モデルの出力は手番側の勝率なので、後手番は反転して先手勝率にする
                final Table table = tables.get(start + j);
                results[start + j] = (table.getSide() == 0) ? result : 1.0f - result;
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
     * @return モデルの出力 (手番側の勝率)
     */
    private float[] runModel(SessionFunction f, List<Table> tables, int start, int count) {
        final InputGen gen = inputGen.get();
        final float[] input = new float[count * InputGen.INPUT_SIZE];
        for (int j = 0; j < count; j++) {
            gen.updateTable(tables.get(start + j));
            System.arraycopy(gen.getInput(), 0, input, j * InputGen.INPUT_SIZE, InputGen.INPUT_SIZE);
        }
        final Shape shape = Shape.of(count, TableDefine.B_MAX, TableDefine.B_MAX, InputGen.MAX_CHANNEL);
        try (TFloat32 inputTensor = TFloat32.tensorOf(shape, DataBuffers.of(input, true, false));
             Result result = f.call(Map.of(inputName, inputTensor))) {
            final Tensor tensor = result.get(outputName).orElseGet(() -> result.get(0));
            final TFloat32 out = (TFloat32) tensor;
            final float[] output = new float[count];
            final boolean is2d = out.shape().numDimensions() == 2;
            for (int j = 0; j < count; j++) {
                output[j] = is2d ? out.getFloat(j, 0) : out.getFloat(j);
            }
            return output;
        }
    }

    /** モデルを解放する */
    @Override
    public synchronized void close() {
        this.function = null;
        if (model == null) {
            return;
        }
        model.close();
        model = null;
    }
}
