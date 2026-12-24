package com.github.tand0.shogio.linux;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.Test;

/** BatchMerger のテスト */
public class BatchMergerTest {

    /** 1 件ずつ 2 倍にする関数 (呼ばれた回数と、1 回で受け取った件数を記録する) */
    private static final class Doubler implements Function<List<Integer>, List<Integer>> {
        /** 呼ばれた回数 */
        final AtomicInteger calls = new AtomicInteger();
        /** 1 回で受け取った件数の最大 */
        final AtomicInteger maxSize = new AtomicInteger();
        /** 同時に呼ばれている数 */
        final AtomicInteger running = new AtomicInteger();
        /** 同時に呼ばれた数の最大 */
        final AtomicInteger maxRunning = new AtomicInteger();
        /** 1 回の計算にかける時間 (ミリ秒) */
        final long sleepMillis;

        Doubler(long sleepMillis) {
            this.sleepMillis = sleepMillis;
        }

        @Override
        public List<Integer> apply(List<Integer> items) {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            calls.incrementAndGet();
            maxSize.accumulateAndGet(items.size(), Math::max);
            try {
                if (0 < sleepMillis) {
                    Thread.sleep(sleepMillis);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                running.decrementAndGet();
            }
            List<Integer> out = new ArrayList<>(items.size());
            for (Integer i : items) {
                out.add((i == null) ? null : i * 2);
            }
            return out;
        }
    }

    /** 1 つのスレッドなら、そのまま計算して同じ順番で返す */
    @Test
    public void singleThreadTest() {
        Doubler f = new Doubler(0);
        BatchMerger<Integer, Integer> m = new BatchMerger<>(f, 100);
        assertEquals(List.of(2, 4, 6), m.run(List.of(1, 2, 3)));
        assertEquals(1, f.calls.get());
        assertEquals(1, m.getCallCount());
    }

    /** 空のリストは関数を呼ばずに空を返す */
    @Test
    public void emptyTest() {
        Doubler f = new Doubler(0);
        BatchMerger<Integer, Integer> m = new BatchMerger<>(f, 100);
        assertTrue(m.run(List.of()).isEmpty());
        assertEquals(0, f.calls.get());
    }

    /** 結果の null もそのまま返す (推論に失敗した局面) */
    @Test
    public void nullResultTest() {
        BatchMerger<Integer, Integer> m = new BatchMerger<>(new Doubler(0), 100);
        List<Integer> in = new ArrayList<>(List.of(1, 2));
        in.add(1, null);
        List<Integer> out = m.run(in);
        assertEquals(3, out.size());
        assertEquals(Integer.valueOf(2), out.get(0));
        assertEquals(null, out.get(1));
        assertEquals(Integer.valueOf(4), out.get(2));
    }

    /** 多くのスレッドから呼ぶと、まとめて計算されて呼び出しの回数が減り、
     * それぞれのスレッドには自分の結果だけが返る。関数が同時に呼ばれることはない
     * @throws Exception テストの失敗
     */
    @Test
    public void mergeManyThreadsTest() throws Exception {
        final int threads = 8;
        final int perThread = 50;
        Doubler f = new Doubler(2);
        BatchMerger<Integer, Integer> m = new BatchMerger<>(f, 1000);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int base = t * 1000;
            futures.add(pool.submit(() -> {
                start.await();
                for (int n = 0; n < perThread; n++) {
                    List<Integer> in = List.of(base + n, base + n + 500);
                    List<Integer> out = m.run(in);
                    assertEquals(List.of((base + n) * 2, (base + n + 500) * 2), out);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> fu : futures) {
            fu.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals("関数が同時に呼ばれた", 1, f.maxRunning.get());
        assertTrue("まとめられていない calls=" + f.calls.get(), f.calls.get() < threads * perThread);
        assertTrue("まとめられていない maxSize=" + f.maxSize.get(), 2 < f.maxSize.get());
        assertEquals(f.calls.get(), m.getCallCount());
    }

    /** まとめる件数の目安を超えない (1 つの頼みごとは分けないので、それより大きい頼みごとは 1 つで計算する)
     * @throws Exception テストの失敗
     */
    @Test
    public void maxItemsTest() throws Exception {
        Doubler f = new Doubler(2);
        BatchMerger<Integer, Integer> m = new BatchMerger<>(f, 10);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            futures.add(pool.submit(() -> {
                for (int n = 0; n < 20; n++) {
                    assertEquals(List.of(2, 4, 6, 8), m.run(List.of(1, 2, 3, 4)));
                }
                return null;
            }));
        }
        for (Future<?> fu : futures) {
            fu.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertTrue("目安を超えた maxSize=" + f.maxSize.get(), f.maxSize.get() <= 10);
        // 目安より大きい頼みごと
        assertEquals(Collections.nCopies(30, 2), m.run(Collections.nCopies(30, 1)));
    }

    /** 計算に失敗した場合は、呼んだスレッドに例外が返る */
    @Test
    public void errorTest() {
        RuntimeException boom = new IllegalStateException("boom");
        BatchMerger<Integer, Integer> m = new BatchMerger<>(items -> {
            throw boom;
        }, 100);
        try {
            m.run(List.of(1));
            fail("例外にならない");
        } catch (IllegalStateException e) {
            assertSame(boom, e);
        }
    }

    /** 結果の数が違う場合は例外にする */
    @Test(expected = IllegalStateException.class)
    public void wrongSizeTest() {
        BatchMerger<Integer, Integer> m = new BatchMerger<>(items -> List.of(1), 100);
        m.run(List.of(1, 2));
    }

    /**
     * 計算に時間がかかる間に頼まれた分は、次の 1 回にまとまる。
     * 以前は結果を受け取るのにも計算のロックを取っていたので、結果が出たスレッドが次の頼みごとを出せず、
     * 10 スレッドから頼んでも 1 回にほぼ 1 件しかまとまらなかった
     */
    @Test
    public void mergeWhileBusyTest() throws Exception {
        final int threads = 10;
        final int perThread = 50;
        final java.util.concurrent.atomic.AtomicLong items = new java.util.concurrent.atomic.AtomicLong();
        final BatchMerger<Integer, Integer> merger = new BatchMerger<>(list -> {
            items.addAndGet(list.size());
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new java.util.ArrayList<>(list);
        }, 1024);
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            final int base = t * 1000;
            pool.execute(() -> {
                for (int i = 0; i < perThread; i++) {
                    org.junit.Assert.assertEquals(java.util.List.of(base + i), merger.run(java.util.List.of(base + i)));
                }
            });
        }
        pool.shutdown();
        org.junit.Assert.assertTrue(pool.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES));
        org.junit.Assert.assertEquals(threads * perThread, items.get());
        // まとまっていれば約 perThread 回。まとまらなければ threads * perThread 回近くになる
        org.junit.Assert.assertTrue("calls=" + merger.getCallCount(),
                merger.getCallCount() <= threads * perThread / 3);
    }
}
