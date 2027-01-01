package com.github.tand0.shogio.linux;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * PC の推論を、大会で使う Pixel Tablet (Tensor G2) と同じ時間がかかるように待たせる。
 * PC の GPU は速いので、そのまま対局させると、タブレットで指したときの強さを比べられない。
 * 対局で比べるときだけ使う (Java のシステムプロパティ {@value #PROPERTY} が true のとき)
 */
final class TabletSpeed {
    /** タブレットの速さに合わせるときに true にする Java のシステムプロパティ */
    static final String PROPERTY = "shogio.tablet.speed";

    /** Policy 付きのモデルで 8 局面を推論する時間 (ミリ秒。2027 年 1 月に測った中央値) */
    private static final double SMALL_MS = 14.0;

    /** Policy 付きのモデルで 64 局面を推論する時間 (ミリ秒) */
    private static final double LARGE_MS = 43.0;

    /** 勝率だけを 1 局面ずつ推論する時間 (ミリ秒) */
    private static final double SINGLE_MS = 4.5;

    /** 小さいモデルの局面数 */
    private static final int SMALL = 8;

    /** 大きいモデルの局面数 */
    private static final int LARGE = 64;

    /** タブレットでかかるはずの時間の合計 (ナノ秒) */
    private final AtomicLong want = new AtomicLong();

    /** PC が間に合わずに遅れた時間の合計 (ナノ秒) */
    private final AtomicLong late = new AtomicLong();

    /** コンストラクタ。プログラムが終わるときに、遅れの割合を出す */
    TabletSpeed() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println(this)));
    }

    /** タブレットで推論にかかる時間
     * @param policy Policy も求める局面の数
     * @param value 勝率だけを求める局面の数
     * @return 時間 (ミリ秒)
     */
    static double millis(int policy, int value) {
        return policyMillis(policy) + value / SMALL * SMALL_MS + Math.min(SMALL_MS, value % SMALL * SINGLE_MS);
    }

    /** Policy も求める局面の推論にかかる時間
     * @param rows 局面の数
     * @return 時間 (ミリ秒)
     */
    private static double policyMillis(int rows) {
        final int rest = rows % LARGE;
        final double restMs = (rest == 0) ? 0 : (rest <= SMALL) ? SMALL_MS : LARGE_MS;
        return rows / LARGE * LARGE_MS + restMs;
    }

    /** 推論して、タブレットと同じ時間がたつまで待つ。タブレットの GPU は 1 つなので、1 回ずつ行う
     * @param policy Policy も求める局面の数
     * @param value 勝率だけを求める局面の数
     * @param infer 推論
     * @param <T> 推論の結果の型
     * @return 推論の結果
     */
    synchronized <T> T run(int policy, int value, Supplier<T> infer) {
        final long start = System.nanoTime();
        final T result = infer.get();
        final long ns = (long) (millis(policy, value) * TimeUnit.MILLISECONDS.toNanos(1));
        final long end = start + ns;
        want.addAndGet(ns);
        late.addAndGet(Math.max(0, System.nanoTime() - end));
        for (long rest = end - System.nanoTime(); 0 < rest; rest = end - System.nanoTime()) {
            LockSupport.parkNanos(rest);
            if (Thread.currentThread().isInterrupted()) {
                break;  // 止められたので、待たずに返す
            }
        }
        return result;
    }

    /** 遅れの割合を出す (大きいと、タブレットの速さに合わせられていない)
     * @return 表示する文字列
     */
    @Override
    public String toString() {
        return "タブレットの速さ: 推論=" + TimeUnit.NANOSECONDS.toMillis(want.get())
                + "ms 遅れ=" + TimeUnit.NANOSECONDS.toMillis(late.get()) + "ms";
    }
}
