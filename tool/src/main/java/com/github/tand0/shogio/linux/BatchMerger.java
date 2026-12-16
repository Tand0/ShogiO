package com.github.tand0.shogio.linux;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 複数のスレッドからの推論の頼みごとを、1 回の呼び出しにまとめるクラス。
 * <p>
 * GPU は 1 回にまとめる局面が多いほど速い (RTX 4060 で 16 局面ずつは約 3,400 局面/秒、256 局面ずつは約 39,000 局面/秒)。
 * また、複数のスレッドから同時に呼ぶと GPU を取り合って遅くなる。
 * そこで、呼び出しは 1 度に 1 つだけにして、その間にたまった頼みごとを次の呼び出しでまとめて計算する。
 * </p>
 * <ol>
 * <li>頼みごとを待ち行列に入れる</li>
 * <li>誰も計算していなければ、自分が計算する役になる。待ち行列にある頼みごとを全部取り出して (上限まで)
 *     1 回で計算し、それぞれに結果を返す</li>
 * <li>誰かが計算中なら、自分の頼みごとが終わるか、計算する役が空くまで待つ</li>
 * </ol>
 * 専用のスレッドは作らない (頼んだスレッドのどれかが代表して計算する)。
 * <p>
 * 以前は「計算する権利」のロックを、結果を受け取るときにも取っていた。そのため、ほかのスレッドが計算してくれて
 * 結果が出ているのに、次の計算が終わるまで戻れず、次の頼みごとを出せなかった。待ち行列に頼みごとがたまらず、
 * 1 回の計算がほぼ 1 つの頼みごとだけになっていた (A004DBSearch で 11 スレッドでも 1 回平均 16 局面)。
 * 今は、計算中かどうかを busy で持ち、結果が出たスレッドはすぐに戻る。
 * </p>
 *
 * @param <T> 計算する 1 件 (局面)
 * @param <R> 1 件の結果
 */
public class BatchMerger<T, R> {
    /** 1 つのスレッドからの頼みごと
     * @param <T> 計算する 1 件
     * @param <R> 1 件の結果
     */
    private static final class Request<T, R> {
        /** 計算する件 */
        final List<T> items;
        /** 結果 (queue のロックを持って読み書きする) */
        List<R> results = null;
        /** 計算中の例外 (queue のロックを持って読み書きする) */
        RuntimeException error = null;
        /** 計算が終わったか (queue のロックを持って読み書きする) */
        boolean done = false;

        /** コンストラクタ
         * @param items 計算する件
         */
        Request(List<T> items) {
            this.items = items;
        }
    }

    /** まとめて計算する関数 (件のリストを受け取り、同じ順番の結果のリストを返す) */
    private final Function<List<T>, List<R>> function;
    /** 1 回の呼び出しでまとめる件数の目安 (これを超えたら次の呼び出しに回す。1 つの頼みごとは分けない) */
    private final int maxItems;
    /** 待ち行列 (このオブジェクトのロックで、busy・callCount・Request の結果も守る) */
    private final ArrayDeque<Request<T, R>> queue = new ArrayDeque<>();
    /** 計算中のスレッドがいるか */
    private boolean busy = false;
    /** 呼び出した回数 */
    private long callCount = 0;

    /** コンストラクタ
     * @param function まとめて計算する関数 (件のリストを受け取り、同じ順番・同じ件数の結果のリストを返す)
     * @param maxItems 1 回の呼び出しでまとめる件数の目安
     */
    public BatchMerger(Function<List<T>, List<R>> function, int maxItems) {
        this.function = function;
        this.maxItems = Math.max(1, maxItems);
    }

    /** 計算する (ほかのスレッドの頼みごとと一緒に計算されることがある)
     * @param items 計算する件
     * @return 結果 (items と同じ順番)
     * @throws RuntimeException 計算に失敗した場合 (一緒に計算した頼みごとも同じ例外になる)
     */
    public List<R> run(List<T> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        final Request<T, R> mine = new Request<>(items);
        boolean interrupted = false;
        try {
            synchronized (queue) {
                queue.add(mine);
            }
            for (;;) {
                final List<Request<T, R>> batch;
                synchronized (queue) {
                    // 自分の頼みごとが終わるか、計算する役が空くまで待つ
                    while (!mine.done && busy) {
                        try {
                            queue.wait();
                        } catch (InterruptedException e) {
                            interrupted = true;  // 結果を受け取るまでは待ち続け、最後に割り込みを戻す
                        }
                    }
                    if (mine.done) {
                        if (mine.error != null) {
                            throw mine.error;
                        }
                        return mine.results;
                    }
                    // 自分が計算する役になる
                    busy = true;
                    batch = takeBatch(mine);
                    callCount++;
                }
                callOnce(batch);  // ロックを持たずに計算する (その間にほかのスレッドが頼みごとを入れられる)
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 待ち行列から頼みごとを取り出す (queue のロックを持って呼ぶこと)
     * @param mine 自分の頼みごと (必ず含める)
     * @return 1 回で計算する頼みごと
     */
    private List<Request<T, R>> takeBatch(Request<T, R> mine) {
        final List<Request<T, R>> batch = new ArrayList<>();
        // 自分の頼みごとは必ず入れる (待ち行列の後ろにあっても先に取り出す)
        queue.remove(mine);
        batch.add(mine);
        int count = mine.items.size();
        while (!queue.isEmpty() && (count + queue.peek().items.size() <= maxItems)) {
            final Request<T, R> r = queue.poll();
            batch.add(r);
            count += r.items.size();
        }
        return batch;
    }

    /** 取り出した頼みごとを 1 回で計算し、結果を返して、計算する役を空ける
     * @param batch 1 回で計算する頼みごと
     */
    private void callOnce(List<Request<T, R>> batch) {
        List<R> results = null;
        RuntimeException error = null;
        try {
            int count = 0;
            for (Request<T, R> r : batch) {
                count += r.items.size();
            }
            final List<T> all = new ArrayList<>(count);
            for (Request<T, R> r : batch) {
                all.addAll(r.items);
            }
            results = function.apply(all);
            if (results.size() != all.size()) {
                throw new IllegalStateException("結果の数が違います: " + results.size() + " != " + all.size());
            }
        } catch (RuntimeException e) {
            error = e;
        } finally {
            synchronized (queue) {
                int pos = 0;
                for (Request<T, R> r : batch) {
                    if ((error == null) && (results != null)) {
                        r.results = results.subList(pos, pos + r.items.size());
                    } else {
                        r.error = (error != null) ? error : new IllegalStateException("計算が終わりませんでした");
                    }
                    pos += r.items.size();
                    r.done = true;
                }
                busy = false;
                queue.notifyAll();  // 結果が出たスレッドと、次に計算する役になれるスレッドを起こす
            }
        }
    }

    /** 呼び出した回数 (表示・テスト用)
     * @return 呼び出した回数
     */
    public long getCallCount() {
        synchronized (queue) {
            return callCount;
        }
    }
}
