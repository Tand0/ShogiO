package com.github.tand0.shogio.mark;

import com.github.tand0.shogio.engin.EngineRequest;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 合法手生成のベンチマーク。
 * <ol>
 * <li>perft: Table.createChild() だけを繰り返して、合法手生成そのものの速さを測る。</li>
 * <li>search: EngineExplorerMinMax で探索して、探索の中での時間の内訳を測る。
 *     推論はダミー (局面のハッシュ値から勝率を作る) にするので、TensorFlow は使わない。</li>
 * </ol>
 * 引数 (すべて省略可): [探索の深さ=4] [ウォームアップ回数=2] [計測回数=5] [局面数=8] [perft の深さ=3]
 * [実行するもの=all (all / perft / search)]
 * <p>
 * 例: {@code java -cp "tool/build/libs/lib/*;tool/build/libs/tool.jar" com.github.tand0.shogio.mark.MoveGenBenchmark 4 2 5}
 * </p>
 * JFR で調べる場合は java に {@code -XX:StartFlightRecording=filename=mark.jfr} を付ける。
 */
public class MoveGenBenchmark {
    /** ダミーの推論 (局面のハッシュ値から 0.0～1.0 の値を作る。速く、局面ごとに値が決まる) */
    static final TensoInterface DUMMY_TENSO = new TensoInterface() {
        @Override
        public Float runCompiledModel(Table table) {
            MoveGenBenchmark.evalTableCount++;
            return (table.hashCode() & 0xFFFF) / 65535f;
        }

        @Override
        public Float[] runCompiledModelBatch(List<Table> tables) {
            // 1 回の呼び出しで渡された局面数の分布を数える
            int bucket = 0;
            while ((bucket + 1 < BATCH_BUCKETS.length) && (BATCH_BUCKETS[bucket + 1] <= tables.size())) {
                bucket++;
            }
            MoveGenBenchmark.batchCalls[bucket]++;
            MoveGenBenchmark.batchTables[bucket] += tables.size();
            return TensoInterface.super.runCompiledModelBatch(tables);
        }
    };

    /** ダミーの推論で評価した局面の数 (実際のモデルなら推論する局面の数。1 スレッドでだけ使う) */
    static long evalTableCount = 0;

    /** 1 回の推論の呼び出しで渡された局面数の区切り (この値以上、次の値未満) */
    static final int[] BATCH_BUCKETS = {1, 2, 5, 8, 16, 32, 64};

    /** 区切りごとの呼び出し回数 */
    static final long[] batchCalls = new long[BATCH_BUCKETS.length];

    /** 区切りごとの局面数の合計 */
    static final long[] batchTables = new long[BATCH_BUCKETS.length];

    /** 局面を作るときの乱数の種 (毎回同じ局面で測るために固定する) */
    static final long SEED = 20261212L;

    /** コンストラクタ (使わない) */
    private MoveGenBenchmark() {
    }

    /**
     * メイン処理
     * @param args [探索の深さ] [ウォームアップ回数] [計測回数] [局面数] [perft の深さ] [実行するもの]
     */
    public static void main(String[] args) {
        System.setOut(
                new PrintStream(
                        new FileOutputStream(FileDescriptor.out),
                        true, StandardCharsets.UTF_8));
        final int depth = intArg(args, 0, 4);
        final int warmup = intArg(args, 1, 2);
        final int repeat = intArg(args, 2, 5);
        final int positionNum = intArg(args, 3, 8);
        final int perftDepth = intArg(args, 4, 3);
        final String mode = (5 < args.length) ? args[5] : "all";
        //
        final List<Table> positions = createPositions(positionNum);
        System.out.printf(Locale.ROOT,
                "depth=%d warmup=%d repeat=%d positions=%d perftDepth=%d mode=%s%n",
                depth, warmup, repeat, positions.size(), perftDepth, mode);
        //
        // 1. perft (合法手生成だけ)
        if (!mode.equals("search")) {
            System.out.println("=== perft (Table.createChild だけ) ===");
            for (int i = 0; i < warmup; i++) {
                runPerft(positions, perftDepth, false);
            }
            for (int i = 0; i < repeat; i++) {
                runPerft(positions, perftDepth, true);
            }
        }
        if (mode.equals("perft")) {
            return;
        }
        //
        // 2. EngineExplorerMinMax による探索
        System.out.println("=== search (EngineExplorerMinMax) ===");
        final MarkExplorerMinMax engine = new MarkExplorerMinMax(DUMMY_TENSO, new HashSet<>());
        engine.maxLevel(depth);
        engine.maxNoChange(Integer.MAX_VALUE); // 最善手が変わらなくても途中で止めない (毎回同じ量を測る)
        for (int i = 0; i < warmup; i++) {
            runSearch(engine, positions, false);
        }
        for (int i = 0; i < repeat; i++) {
            runSearch(engine, positions, true);
        }
    }

    /**
     * perft を全ての局面で行い、結果を表示する
     * @param positions 局面のリスト
     * @param perftDepth perft の深さ
     * @param print true:結果を表示する
     */
    static void runPerft(List<Table> positions, int perftDepth, boolean print) {
        final long[] count = new long[2]; // [0]=末端の局面数, [1]=createChild の呼び出し回数
        final long start = System.nanoTime();
        for (Table t : positions) {
            perft(t, perftDepth, count);
        }
        final long nanos = System.nanoTime() - start;
        if (print) {
            System.out.printf(Locale.ROOT,
                    "perft: %,d ms, leaves=%,d, createChild=%,d, %,.0f leaves/s, %,.1f us/createChild%n",
                    nanos / 1_000_000, count[0], count[1],
                    count[0] * 1e9 / nanos, nanos / 1e3 / count[1]);
        }
    }

    /**
     * perft: depth 手先までの末端の局面数を数える
     * @param t 局面テーブル
     * @param depth 残りの深さ
     * @param count [0]=末端の局面数, [1]=createChild の呼び出し回数 (加算する)
     */
    static void perft(Table t, int depth, long[] count) {
        count[1]++;
        for (AbstractTable a : t.createChild()) {
            if ((depth <= 1) || a.table.equals(t)) { // 勝ちの場合は同じ局面が返るので展開しない
                count[0]++;
            } else {
                perft(a.table, depth - 1, count);
            }
        }
    }

    /**
     * 全ての局面で探索し、結果を表示する
     * @param engine 計測用のエンジン
     * @param positions 局面のリスト
     * @param print true:結果を表示する
     */
    static void runSearch(MarkExplorerMinMax engine, List<Table> positions, boolean print) {
        engine.resetCounter();
        evalTableCount = 0;
        java.util.Arrays.fill(batchCalls, 0);
        java.util.Arrays.fill(batchTables, 0);
        final long start = System.nanoTime();
        for (Table t : positions) {
            final EngineRequest r = new EngineRequest(
                    null, 0, List.of(new AbstractTable(t)), false, 0);
            engine.createNow(r);
        }
        final long nanos = System.nanoTime() - start;
        if (print) {
            // 残り = 合法手生成 (createChild の中) + ソート + αβ の処理
            final long rest = nanos - engine.childNanos - engine.evalNanos;
            System.out.printf(Locale.ROOT,
                    "search: %,d ms, children=%,d (%,.0f /s) | 子局面の登録 %,d ms (%.1f%%)"
                            + " | 推論 %,d ms (%.1f%%, %,d 回, %,d 局面) | 残り(合法手生成など) %,d ms (%.1f%%)%n",
                    nanos / 1_000_000, engine.childCount, engine.childCount * 1e9 / nanos,
                    engine.childNanos / 1_000_000, 100.0 * engine.childNanos / nanos,
                    engine.evalNanos / 1_000_000, 100.0 * engine.evalNanos / nanos, engine.evalCount,
                    evalTableCount,
                    rest / 1_000_000, 100.0 * rest / nanos);
            // 1 回の推論の呼び出しで渡された局面数の分布
            final StringBuilder sb = new StringBuilder("  推論 1 回あたりの局面数:");
            for (int i = 0; i < BATCH_BUCKETS.length; i++) {
                final String range = (i + 1 < BATCH_BUCKETS.length)
                        ? (BATCH_BUCKETS[i] + "-" + (BATCH_BUCKETS[i + 1] - 1))
                        : (BATCH_BUCKETS[i] + "-");
                sb.append(String.format(Locale.ROOT, " [%s] %,d 回 %,d 局面 (%.1f%%)",
                        range, batchCalls[i], batchTables[i], 100.0 * batchTables[i] / evalTableCount));
            }
            System.out.println(sb);
        }
    }

    /**
     * 計測に使う局面を作る (初期局面と、乱数で指し進めた局面)
     * @param num 局面の数
     * @return 局面のリスト
     */
    static List<Table> createPositions(int num) {
        final List<Table> list = new ArrayList<>();
        list.add(new Table(null, 0)); // 初期局面
        final Random rand = new Random(SEED);
        while (list.size() < num) {
            final Table t = randomPosition(rand, 20 + rand.nextInt(60)); // 序盤から終盤まで
            if (t != null) {
                list.add(t);
            }
        }
        return list;
    }

    /**
     * 初期局面からランダムに指し進めた局面を作る
     * @param rand 乱数
     * @param moves 指す手数
     * @return 局面テーブル (途中で終局した場合は null)
     */
    static Table randomPosition(Random rand, int moves) {
        Table t = new Table(null, 0);
        for (int i = 0; i < moves; i++) {
            final List<AbstractTable> c = t.createChild();
            if (c.size() <= 1) {
                return null;
            }
            final Table next = c.get(rand.nextInt(c.size())).table;
            if (next.equals(t)) {
                return null; // 勝ち (終局)
            }
            t = next;
        }
        return t;
    }

    /**
     * 引数を int で取得する
     * @param args 引数
     * @param index 位置
     * @param defaultValue 省略時の値
     * @return 引数の値
     */
    static int intArg(String[] args, int index, int defaultValue) {
        return (index < args.length) ? Integer.parseInt(args[index]) : defaultValue;
    }
}
