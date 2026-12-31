package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.PnDnInfo;
import com.github.tand0.shogio.util.Table;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 詰み確認係。探索エンジン (EngineExplorerPuct) が読んでいる局面の詰みを、別のスレッドで調べる。
 * <p>
 * 探索エンジンは offer() で局面を渡し、result() で結果を受け取る。
 * 詰み確認係は探索木 (Node) には触らない。結果は局面で引く表に入れるだけなので、
 * 探索木を触るのは探索エンジンのスレッドだけになり、探索木にロックは要らない。
 * </p>
 * <p>
 * 調べるのは「手番側が、王手を続けて相手の玉を詰ませられるか」だけ。
 * 手番側が自分なら勝ちが分かり、相手なら、その局面に進む手は負けと分かる。
 * 詰めの探索 (PnDnSearch) はフィールドを持つので、このクラス専用のものを使い、EnginePnDn とは共有しない。
 * </p>
 * <p>
 * 探索をやめるとき、探索木を捨てるときなどは cancel() を呼ぶ。
 * 世代 (generation) が変わり、調べている途中の局面はすぐにやめ、溜まっている局面も捨てる。
 * 結果は局面で引くので、cancel() の後も使える (相手が指して根が変わっても使い回せる)。
 * ダメな手が変わったときなど、結果が使えなくなったときは clear() で消す。
 * </p>
 */
final class MateProver implements Runnable {
    /** 溜めておく局面の数の上限。溢れた局面は捨てる (大事な局面は、また送られる) */
    static final int QUEUE_SIZE = 256;

    /** 覚えておく結果の数の上限 (古く使われていないものから消す) */
    static final int RESULT_SIZE = 20_000;

    /**
     * 調べる局面
     * @param table 局面 (詰み確認係のスレッドだけが使う写し)
     * @param budget 探索する最大局面数
     * @param priority 優先度 (大きいほど先に調べる。探索エンジンが読んだ回数など)
     * @param generation 送ったときの世代
     */
    record Job(Table table, int budget, int priority, int generation) { }

    /**
     * 調べた結果
     * @param mate true: 手番側に詰みがある。false: budget 局面まで読んで詰みが見つからなかった
     * @param budget 探索した最大局面数
     */
    record Result(boolean mate, int budget) { }

    /** 調べる局面 (優先度の高い順) */
    private final PriorityBlockingQueue<Job> jobs = new PriorityBlockingQueue<>(QUEUE_SIZE,
            (a, b) -> Integer.compare(b.priority(), a.priority()));

    /** 結果 (局面 → 結果)。探索エンジンのスレッドからも読むので synchronized にする */
    private final Map<Table, Result> results = Collections.synchronizedMap(
            new LinkedHashMap<>(1024, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Table, Result> eldest) {
                    return RESULT_SIZE < size();
                }
            });

    /** 今の世代。cancel() で増やす */
    private final AtomicInteger generation = new AtomicInteger();

    /** 調べている局面の世代 (調べていないときは -1) */
    private volatile int working = -1;

    /** 取り出して調べ終えた局面の数 (途中でやめた局面も数える。テストで、やめたかを確かめるため) */
    private final AtomicInteger solved = new AtomicInteger();

    /** 最後まで調べた局面の数 (詰みを見つけた局面と、局面数の上限まで読んで詰みが無かった局面。GUI への表示のため) */
    private final AtomicInteger checked = new AtomicInteger();

    /** 詰みを見つけた局面の数 (GUI への表示のため) */
    private final AtomicInteger found = new AtomicInteger();

    /** 詰み確認係のスレッド (start() で作る) */
    private Thread thread;

    /** 詰めの探索。世代が変わったら、すぐにやめる */
    private final PnDnSearch impl = new PnDnSearch() {
        @Override
        public boolean isEnd() {
            return (working != generation.get()) || Thread.currentThread().isInterrupted();
        }
    };

    /**
     * 詰み確認係のスレッドを立てる (デーモンスレッド。アプリが終わるときに止めなくてよい)
     * @param name スレッドの名前
     * @return this
     */
    synchronized MateProver start(String name) {
        if (thread == null) {
            thread = new Thread(this, name);
            thread.setDaemon(true);
            thread.start();
        }
        return this;
    }

    /** 詰み確認係のスレッドを止める (テストの後始末など) */
    synchronized void stop() {
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    /**
     * 調べる局面を渡す (探索エンジンのスレッドから呼ぶ)。
     * もう詰みが分かっている局面と、budget 以上の局面数で読んで詰みが無かった局面は渡さない
     * @param table 局面 (写しを取るので、渡した後に変えてもよい)
     * @param budget 探索する最大局面数
     * @param priority 優先度 (大きいほど先に調べる)
     * @return 渡したら true。もう分かっている、または溜まっている局面が多すぎて渡さなかったら false
     */
    boolean offer(Table table, int budget, int priority) {
        final Result known = results.get(table);
        if ((known != null) && (known.mate() || (budget <= known.budget()))) {
            return false;
        }
        if (QUEUE_SIZE <= jobs.size()) {
            return false;
        }
        return jobs.offer(new Job(table.clone(), budget, priority, generation.get()));
    }

    /**
     * 調べた結果を返す (探索エンジンのスレッドから呼ぶ)
     * @param table 局面
     * @return 結果 (まだ調べていなければ null)
     */
    Result result(Table table) {
        return results.get(table);
    }

    /**
     * 手番側に詰みがあると分かっているか
     * @param table 局面
     * @return 詰みがあると分かっていれば true
     */
    boolean isMate(Table table) {
        final Result r = results.get(table);
        return (r != null) && r.mate();
    }

    /** 調べている途中の局面はすぐにやめ、溜まっている局面を捨てる。結果は残す */
    void cancel() {
        generation.incrementAndGet();
        jobs.clear();
    }

    /** cancel() してから、結果も消す (ダメな手が変わったときなど、結果が使えなくなったとき) */
    void clear() {
        cancel();
        results.clear();
    }

    /** 今の世代
     * @return 世代
     */
    int generation() {
        return generation.get();
    }

    /** 溜まっている局面の数
     * @return 局面の数
     */
    int pending() {
        return jobs.size();
    }

    /** 次に調べる局面 (取り出さない。テストで順番を確かめるため)
     * @return 次に調べる局面 (無ければ null)
     */
    Job peek() {
        return jobs.peek();
    }

    /** 取り出して調べ終えた局面の数 (途中でやめた局面も数える)
     * @return 局面の数
     */
    int solved() {
        return solved.get();
    }

    /** 最後まで調べた局面の数 (途中でやめた局面は数えない)
     * @return 局面の数
     */
    int checked() {
        return checked.get();
    }

    /** 詰みを見つけた局面の数
     * @return 局面の数
     */
    int found() {
        return found.get();
    }

    /** スレッドの実装部。局面を 1 つずつ取り出して調べる。割り込まれたら終わる */
    @Override
    public void run() {
        while (!Thread.currentThread().isInterrupted()) {
            final Job job;
            try {
                job = jobs.take();
            } catch (InterruptedException e) {
                break;
            }
            try {
                prove(job);
            } catch (RuntimeException | OutOfMemoryError e) {
                // このスレッドが止まると、以後ずっと詰みを確認できなくなる。
                // この局面はあきらめ、溜まっている局面と結果も捨てて、次の局面から続ける
                clear();
            }
        }
    }

    /**
     * 1 つの局面を調べて、結果を表に入れる。
     * 途中で世代が変わったときは、詰みが無いとは言えないので、詰みが見つかった場合だけ入れる
     * (run() のほかに、テストからスレッドを立てずに呼ぶ)
     * @param job 調べる局面
     */
    void prove(Job job) {
        if (job.generation() != generation.get()) {
            return;  // 古い世代の局面
        }
        final Result known = results.get(job.table());
        if ((known != null) && (known.mate() || (job.budget() <= known.budget()))) {
            return;  // 同じ局面が 2 回送られた
        }
        working = job.generation();
        final PnDnInfo mate;
        try {
            mate = impl.createNow(job.table(), job.budget());
        } finally {
            working = -1;
        }
        final boolean found = (mate != null) && (mate.getPn(0) == 0);
        if (found) {
            results.put(job.table(), new Result(true, job.budget()));
            this.found.incrementAndGet();
            checked.incrementAndGet();
        } else if ((job.generation() == generation.get()) && !Thread.currentThread().isInterrupted()) {
            results.put(job.table(), new Result(false, job.budget()));
            checked.incrementAndGet();
        }
        solved.incrementAndGet();
    }
}
