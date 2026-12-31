package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.Table;

import org.junit.After;
import org.junit.Test;

/** 詰み確認係 (MateProver) のテスト */
public class MateProverTest {

    /** 先手の手番で、▲1二金打 の 1 手詰めがある局面 (EnginePnDnTest の詰みの形と同じ) */
    private static final String MATE = "sfen 7nk/7l1/7G1/9/p8/9/9/9/8K b G 1";

    /** 先手の手番で、王手はたくさんできるが、詰みは無い局面 (広い所に玉がいる) */
    private static final String WIDE = "sfen 4k4/9/9/9/9/9/9/9/4K4 b RBGSNLP 1";

    /** テストで立てた詰み確認係 */
    private MateProver prover;

    /** 後始末 */
    @After
    public void tearDown() {
        if (prover != null) {
            prover.stop();
        }
    }

    /** 詰みがある局面は、詰みありと分かる */
    @Test
    public void mateTest() {
        final MateProver p = new MateProver();
        final Table t = new Table(MATE);
        assertNull(p.result(t));
        assertFalse(p.isMate(t));
        p.prove(new MateProver.Job(t.clone(), 5_000, 1, p.generation()));
        assertTrue(p.isMate(t));
        assertEquals(new MateProver.Result(true, 5_000), p.result(t));
        assertEquals(1, p.solved());
        assertEquals(1, p.checked());
        assertEquals(1, p.found());
        // 詰みが分かった局面は、もう受け取らない
        assertFalse(p.offer(t, 100_000, 1));
    }

    /** 詰みが無い局面は、読んだ局面数と一緒に「詰み無し」と覚え、もっと多く読むときだけ受け取る */
    @Test
    public void noMateTest() {
        final MateProver p = new MateProver();
        final Table t = new Table(null, 0);  // 平手の初期局面: 王手が無いので詰みも無い
        p.prove(new MateProver.Job(t.clone(), 5_000, 1, p.generation()));
        assertEquals(new MateProver.Result(false, 5_000), p.result(t));
        assertFalse(p.isMate(t));
        assertEquals("詰みが無くても、最後まで調べたら数える", 1, p.checked());
        assertEquals(0, p.found());
        assertFalse("同じ局面数ではもう読んだ", p.offer(t, 5_000, 1));
        assertTrue("もっと多く読むなら受け取る", p.offer(t, 50_000, 1));
        assertEquals(1, p.pending());
    }

    /** 調べている途中で失敗しても (メモリ不足など)、スレッドは止まらず、次の局面を調べる */
    @Test
    public void failureTest() throws Exception {
        prover = new MateProver().start("mate_prover_test");
        final Table broken = new Table(MATE) {
            @Override
            public Table clone() {
                return this;  // 渡すときの写しも、この失敗する局面のままにする
            }

            @Override
            public <T extends com.github.tand0.shogio.util.TableInfo> java.util.List<T> createChild(
                    kotlin.jvm.functions.Function1<Table, T> creator, boolean onlyCheck) {
                throw new OutOfMemoryError("test");
            }
        };
        final int generation = prover.generation();
        assertTrue(prover.offer(broken, 5_000, 1));
        for (int i = 0; (i < 500) && (prover.generation() == generation); i++) {
            Thread.sleep(10);
        }
        assertEquals("失敗したら、溜まっている局面と結果を捨てる", generation + 1, prover.generation());
        assertTrue(prover.offer(new Table(MATE), 5_000, 1));
        assertTrue("スレッドが止まった", waitMate(prover, new Table(MATE)));
    }

    /** 渡した後に元の局面を変えても、調べる局面は変わらない (写しを取る) */
    @Test
    public void offerCopiesTableTest() throws Exception {
        prover = new MateProver().start("mate_prover_test");
        final Table t = new Table(MATE);
        assertTrue(prover.offer(t, 5_000, 1));
        t.setSide(1);  // 元の局面を壊す
        assertTrue("詰みが見つからない", waitMate(prover, new Table(MATE)));
    }

    /** GUI に知らせる文 */
    @Test
    public void mateMessageTest() {
        assertEquals("mate prover: checked=12 mate=1 (total checked=340 mate=5)",
                EngineExplorerPuct.mateMessage(12, 1, 340, 5));
    }

    /** 古い世代の局面は調べない */
    @Test
    public void oldGenerationTest() {
        final MateProver p = new MateProver();
        final Table t = new Table(MATE);
        final MateProver.Job job = new MateProver.Job(t.clone(), 5_000, 1, p.generation());
        p.cancel();
        p.prove(job);
        assertNull(p.result(t));
        assertEquals(0, p.solved());
    }

    /** cancel() で溜まっている局面を捨てる。clear() では結果も消す */
    @Test
    public void cancelAndClearTest() {
        final MateProver p = new MateProver();
        final Table mate = new Table(MATE);
        p.prove(new MateProver.Job(mate.clone(), 5_000, 1, p.generation()));
        assertTrue(p.offer(new Table(null, 0), 5_000, 1));
        assertEquals(1, p.pending());
        p.cancel();
        assertEquals(0, p.pending());
        assertTrue("cancel() では結果は残す", p.isMate(mate));
        p.clear();
        assertNull("clear() では結果も消す", p.result(mate));
    }

    /** 溜めておく局面の数を超えたら受け取らない */
    @Test
    public void queueSizeTest() {
        final MateProver p = new MateProver();
        final Table t = new Table(null, 0);
        for (int i = 0; i < MateProver.QUEUE_SIZE; i++) {
            assertTrue(p.offer(t, 5_000 + i, 1));
        }
        assertFalse(p.offer(t, 1_000_000, 1));
    }

    /** スレッドで調べ、調べている途中でも cancel() ですぐにやめる。途中でやめた局面は「詰み無し」にしない */
    @Test
    public void threadCancelTest() throws Exception {
        prover = new MateProver().start("mate_prover_test");
        final Table wide = new Table(WIDE);
        assertTrue(prover.offer(wide, Integer.MAX_VALUE, 1));
        Thread.sleep(300);
        assertEquals("まだ調べている", 0, prover.solved());
        final long start = System.currentTimeMillis();
        prover.cancel();
        while ((prover.solved() == 0) && (System.currentTimeMillis() - start < 5_000)) {
            Thread.sleep(10);
        }
        assertEquals("cancel() でやめない", 1, prover.solved());
        assertTrue("やめるのが遅い: " + (System.currentTimeMillis() - start) + " ms",
                System.currentTimeMillis() - start < 1_000);
        assertNull("途中でやめたので、詰みが無いとは言えない", prover.result(wide));
        assertEquals("途中でやめた局面は、調べた数に入れない", 0, prover.checked());
        //
        // やめた後も、次の局面を調べられる
        assertTrue(prover.offer(new Table(MATE), 5_000, 1));
        assertTrue("詰みが見つからない", waitMate(prover, new Table(MATE)));
    }

    /** 優先度の高い局面から調べる */
    @Test
    public void priorityTest() {
        final MateProver p = new MateProver();
        final Table low = new Table(null, 0);
        final Table high = new Table(MATE);
        assertTrue(p.offer(low, 5_000, 1));
        assertTrue(p.offer(high, 5_000, 100));
        assertTrue(p.offer(new Table(WIDE), 5_000, 50));
        final MateProver.Job next = p.peek();
        assertNotNull(next);
        assertEquals(high, next.table());
        assertEquals(100, next.priority());
    }

    /**
     * 詰みが分かるまで待つ (最大 10 秒)
     * @param p 詰み確認係
     * @param t 局面
     * @return 詰みが分かったら true
     * @throws InterruptedException 割り込まれた場合
     */
    private static boolean waitMate(MateProver p, Table t) throws InterruptedException {
        final long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end) {
            if (p.isMate(t)) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }
}
