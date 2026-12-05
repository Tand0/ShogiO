package com.github.tand0.shogio.litert;

import android.content.res.AssetManager;
import android.util.Log;

import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.LiteRtException;
import com.google.ai.edge.litert.TensorBuffer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tenso Flow とのアクセスを管理するクラス
 */
public class TFLiteManager implements AutoCloseable, TensoInterface {
    /** ログのタグ */
    private static final String TAG = "TFLiteManager";

    /** 局面テーブルをインプットに変換するためのもの */
    public final InputGen inputGen = new InputGen();

    /** コンパイル済みのモデル (作れなかった場合は null) */
    public CompiledModel compiledModel = null;

    /** 入力のテンソルバッファ */
    List<TensorBuffer> inputTensors = null;

    /** 出力のテンソルバッファ */
    List<TensorBuffer> outputTensors = null;

    /** 実際に使っているアクセラレータ。モデルが作れなかった場合は NONE */
    private Accelerator accelerator = Accelerator.NONE;

    /** キャッシュする局面数の標準値 */
    public static final int DEFAULT_CACHE_SIZE = 20000;

    /** モデルが 1 回の推論で受け取れる局面数 (モデルのバッチの大きさ) */
    private int batchSize = 1;

    /** まとめて推論するときのインプット (batchSize が 2 以上の場合だけ作る) */
    private float[] batchInput = null;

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

    /** コンストラクタ。GPU を試し、使えなければ CPU にする
     * @param am Asset Manager
     */
    public TFLiteManager(AssetManager am) {
        this(am, Accelerator.GPU);
    }

    /** コンストラクタ
     * @param am Asset Manager
     * @param preferred 優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     */
    public TFLiteManager(AssetManager am, Accelerator preferred) {
        createInterpreter(am, preferred);
    }

    /** インタプリタの生成
     * @param am Asset Manager
     * @param preferred 優先するアクセラレータ。CPU 以外が使えなければ CPU にする
     */
    public synchronized void createInterpreter(AssetManager am, Accelerator preferred) {
        close();
        if ((preferred != Accelerator.CPU) && tryCreate(am, preferred)) {
            return;
        }
        if (!tryCreate(am, Accelerator.CPU)) {
            Log.e(TAG, "モデルを作れませんでした");
        }
    }

    /** 指定したアクセラレータでモデルを作り、1回推論して動くか確かめる
     * @param am Asset Manager
     * @param target アクセラレータ
     * @return 使えるなら true
     */
    private boolean tryCreate(AssetManager am, Accelerator target) {
        try {
            this.compiledModel = CompiledModel.create(
                    am, MODEL_PATH, new CompiledModel.Options(target));
            this.inputTensors = this.compiledModel.createInputBuffers();
            this.outputTensors = this.compiledModel.createOutputBuffers();
            this.accelerator = target;
            //
            // モデルが 1 回で何局面受け取れるかを調べる
            this.batchSize = detectBatchSize();
            this.batchInput = (1 < this.batchSize) ? new float[this.batchSize * InputGen.INPUT_SIZE] : null;
            //
            // GPU は作成できても初回の推論で失敗することがあるので、ここで確かめる
            if (runCompiledModel(new Table(null, 0)) == null) {
                throw new IllegalStateException("推論に失敗しました");
            }
            Log.i(TAG, "アクセラレータ: " + target + " バッチ: " + this.batchSize);
            return true;
        } catch (LiteRtException | RuntimeException e) {
            Log.w(TAG, target + " は使えません: " + e.getMessage());
            close();
            return false;
        }
    }

    /** 実際に使っているアクセラレータを取得する
     * @return GPU, CPU のどちらか。モデルが作れなかった場合は NONE
     */
    public Accelerator getAccelerator() {
        return accelerator;
    }

    /** テーブルを入れると InputGen に変換し、TensorFlow を使って勝率を取得する
     * @param table 局面テーブル
     * @return 先手勝率 (モデルが無い場合や推論に失敗した場合は null)
     * @throws RuntimeException 取得に失敗した場合
     */
    @Override
    public synchronized Float runCompiledModel(Table table) throws RuntimeException {
        if (this.compiledModel == null) {
            return null;
        }
        Float cached = cache.get(table);
        if (cached != null) {
            return cached;  // キャッシュにあれば推論しない
        }
        return runCompiledModelBatch(List.of(table))[0];
    }

    /** 複数の局面テーブルをまとめて評価する
     * キャッシュに無い局面だけを、モデルのバッチの大きさごとにまとめて推論する
     * @param tables 局面テーブルのリスト
     * @return 先手勝率の配列 (tables と同じ順番。モデルが無い場合や推論に失敗した局面は null)
     * @throws RuntimeException 取得に失敗した場合
     */
    @Override
    public synchronized Float[] runCompiledModelBatch(List<Table> tables) throws RuntimeException {
        final Float[] results = new Float[tables.size()];
        if (this.compiledModel == null) {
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
        // バッチの大きさごとに推論する
        for (int start = 0; start < missList.size(); start += batchSize) {
            final int count = Math.min(batchSize, missList.size() - start);
            final float[] output = runModel(tables, missList, start, count);
            if (output == null) {
                continue;  // 推論に失敗した局面は null のまま
            }
            for (int j = 0; j < count; j++) {
                final int index = missList.get(start + j);
                final Table table = tables.get(index);
                float result = output[j];
                if (Float.isNaN(result) || Float.isInfinite(result)) {
                    continue;  // 異常な出力は推論失敗扱い (null のまま、キャッシュもしない)
                }
                // モデルの出力は手番側の勝率なので、後手番は反転して先手勝率にする
                result = (table.getSide() == 0)  ? result : 1.0f - result;
                results[index] = result;
                if (0 < cacheMaxSize) {
                    // 呼び出し元が局面テーブルを書き換えることがあるので、コピーをキーにする
                    cache.put(table.clone(), result);
                }
            }
        }
        return results;
    }

    /** 局面テーブルを最大 batchSize 個まとめて推論する
     * @param tables 局面テーブルのリスト
     * @param missList 推論する局面の tables の添字のリスト
     * @param start missList の中で推論を始める位置
     * @param count 推論する局面の数 (batchSize 以下)
     * @return モデルの出力 (先頭から count 個が各局面の手番側から見た勝率)。失敗した場合は null
     */
    private float[] runModel(List<Table> tables, List<Integer> missList, int start, int count) {
        try {
            //
            // インプットとして書き込む
            if (batchInput == null) {
                inputGen.updateTable(tables.get(missList.get(start)));
                inputTensors.getFirst().writeFloat(inputGen.getInput());
            } else {
                for (int j = 0; j < count; j++) {
                    inputGen.updateTable(tables.get(missList.get(start + j)));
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
            final float[] output = outputTensors.getFirst().readFloat();
            return (count <= output.length) ? output : null;
        } catch (LiteRtException e) {
            return null;
        }
    }

    /** モデルが 1 回の推論で受け取れる局面数を調べる
     * 入力のテンソルバッファの大きさを 1 局面分のインプットの大きさで割って求める
     * @return 1 回の推論で受け取れる局面数 (分からない場合は 1)
     * @throws IllegalStateException モデルの入力が 1 局面分より小さい (チャネル数が違う) 場合
     */
    private int detectBatchSize() {
        final int inputLength;
        try {
            inputLength = this.inputTensors.getFirst().readFloat().length;
        } catch (Exception e) {
            return 1;  // 大きさが分からない
        }
        if (inputLength < InputGen.INPUT_SIZE) {
            // チャネル数が違う古いモデル (学習し直していない) を使っている
            throw new IllegalStateException("モデルの入力の大きさが合いません: model=" + inputLength
                    + " InputGen=" + InputGen.INPUT_SIZE + " (チャネル数=" + InputGen.MAX_CHANNEL + ")");
        }
        try {
            final int outputLength = this.outputTensors.getFirst().readFloat().length;
            final int size = inputLength / InputGen.INPUT_SIZE;
            // 出力も局面数分ある場合だけまとめて推論する
            return ((1 < size) && (size <= outputLength)) ? size : 1;
        } catch (Exception e) {
            return 1;
        }
    }

    /** キャッシュする局面数の上限を設定する
     * 上限を下げた場合は、キャッシュを空にする
     * @param cacheMaxSize キャッシュする局面数の上限 (0 の場合はキャッシュしない)
     */
    public synchronized void setCacheMaxSize(int cacheMaxSize) {
        if (cacheMaxSize < this.cacheMaxSize) {
            this.cache.clear();
        }
        this.cacheMaxSize = Math.max(0, cacheMaxSize);
    }

    /** AutoCloseable を使って try 文でクローズできるようにする
     * テンソルバッファとモデルを解放し、アクセラレータを NONE に戻す。キャッシュも空にする
     */
    @Override
    public synchronized void close() {
        closeBuffers(inputTensors);
        closeBuffers(outputTensors);
        inputTensors = null;
        outputTensors = null;
        if (compiledModel != null) {
            compiledModel.close();
            compiledModel = null;
        }
        accelerator = Accelerator.NONE;
        batchSize = 1;
        batchInput = null;
        cache.clear();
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
