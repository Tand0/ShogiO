package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * 相手の手番の間に読む (先読み、ponder) のテスト
 */
public class EnginePonderTest {

    /** テストで立てたスレッド (終わったら止める) */
    private final List<Thread> threads = new ArrayList<>();

    /** スレッドを止める */
    @After
    public void tearDown() {
        for (Thread t : threads) {
            t.interrupt();
        }
    }

    /** テスト用のエンジンを作る
     * @param tenso 評価値のモック
     * @return エンジン
     */
    private static EngineExplorerMinMax engine(TensoInterface tenso) {
        EngineExplorerMinMax e = new EngineExplorerMinMax(tenso, new HashSet<>());
        e.maxTableFactory(100000);
        e.maxLevel(3);
        e.maxSon(5);
        e.maxNoChange(10);
        return e;
    }

    /** 相手の手番の局面 (初期局面から 1 手指した後、後手の手番) */
    private static Table ponderRoot() {
        return EngineTestUtil.play("+7776FU");
    }

    /** 先読みの要求を作る
     * @param root 相手の手番の局面
     * @return 先読みの要求
     */
    private static EnginePonder ponderRequest(Table root) {
        List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(root));
        return new EnginePonder(list, 2);
    }

    /** 推論した局面の数を数えるモック */
    private static final class CountingTenso implements TensoInterface {
        /** 元のモック */
        private final TensoInterface base;
        /** 推論した局面の数 */
        private long count = 0;

        /** コンストラクタ
         * @param base 元のモック
         */
        CountingTenso(TensoInterface base) {
            this.base = base;
        }

        @Override
        public Float runCompiledModel(Table table) {
            count++;
            return base.runCompiledModel(table);
        }

        @Override
        public Float[] runCompiledModelBatch(List<Table> tables) {
            count += tables.size();
            return base.runCompiledModelBatch(tables);
        }
    }

    /** 1 回読んで、推論した局面の数と応答を返す */
    private record Result(long inference, EngineResponse response) {
    }

    /** 局面を 1 回読む
     * @param e エンジン
     * @param counter e が使っている、推論を数えるモック
     * @param table 自分の手番の局面
     * @return 推論した局面の数と応答
     */
    private static Result think(EngineExplorerMinMax e, CountingTenso counter, Table table) {
        long before = counter.count;
        EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(table, 3, false));
        return new Result(counter.count - before, res);
    }

    /**
     * 先読みした手を相手が指したら、推論はほとんど要らない。
     * 先読みしても、選ぶ手と評価値は変わらない
     */
    @Test
    public void predictedReplyTest() {
        CountingTenso ponderedCounter = new CountingTenso(EngineTestUtil.HASH_TENSO);
        EngineExplorerMinMax pondered = engine(ponderedCounter);
        pondered.ponder(ponderRequest(ponderRoot()));
        assertTrue(0 < ponderedCounter.count);  // 先読みで推論した
        Table reply = pondered.likelyReplies(ponderRoot(), 1).getFirst();
        Result withPonder = think(pondered, ponderedCounter, reply);
        //
        CountingTenso plainCounter = new CountingTenso(EngineTestUtil.HASH_TENSO);
        EngineExplorerMinMax plain = engine(plainCounter);  // 先読みしていない
        Result without = think(plain, plainCounter, reply);
        //
        System.out.println("predicted: ponder=" + withPonder.inference() + " plain=" + without.inference());
        assertTrue(0 < without.inference());
        assertTrue(withPonder.inference() * 10 < without.inference());
        assertEquals(without.response().newTable(), withPonder.response().newTable());
        assertEquals(without.response().eval(), withPonder.response().eval(), 0f);
    }

    /** 先読みで選ばなかった手を相手が指しても、相手の手番の局面を読んだ分は使える */
    @Test
    public void otherReplyTest() {
        CountingTenso ponderedCounter = new CountingTenso(EngineTestUtil.HASH_TENSO);
        EngineExplorerMinMax pondered = engine(ponderedCounter);
        pondered.ponder(ponderRequest(ponderRoot()));
        Table reply = EngineTestUtil.play("+7776FU", "-3334FU");
        Result withPonder = think(pondered, ponderedCounter, reply);
        //
        CountingTenso plainCounter = new CountingTenso(EngineTestUtil.HASH_TENSO);
        EngineExplorerMinMax plain = engine(plainCounter);  // 先読みしていない
        Result without = think(plain, plainCounter, reply);
        //
        System.out.println("other: ponder=" + withPonder.inference() + " plain=" + without.inference());
        assertTrue(withPonder.inference() < without.inference());
        assertEquals(without.response().newTable(), withPonder.response().newTable());
    }

    /** 推論が遅いモック (先読みが長く続くようにする) */
    private static final TensoInterface SLOW_TENSO = table -> {
        try {
            Thread.sleep(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return EngineTestUtil.HASH_TENSO.runCompiledModel(table);
    };

    /** エンジンのスレッドを立てる
     * @param e エンジン
     */
    private void start(Engine e) {
        Thread t = new Thread(e, "ponder-test");
        t.setDaemon(true);
        threads.add(t);
        t.start();
    }

    /** 先読み中に思考の要求が来たら、先読みをやめてすぐに指す */
    @Test(timeout = 30_000)
    public void interruptByRequestTest() throws Exception {
        EngineExplorerMinMax e = engine(SLOW_TENSO);
        e.maxLevel(8);  // 先読みが終わらないくらい深くする
        start(e);
        e.send(ponderRequest(ponderRoot()));
        Thread.sleep(300);  // 先読みを始めさせる
        //
        BlockingQueue<Object> results = new LinkedBlockingQueue<>();
        Table reply = EngineTestUtil.play("+7776FU", "-3334FU");
        List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(reply));
        long start = System.currentTimeMillis();
        e.send(new EngineRequest(results::put, 3, list, false, start + 1000));
        Object res = results.poll(10, TimeUnit.SECONDS);
        assertNotNull("先読みをやめずに応答が来ない", res);
        if (!(res instanceof EngineResponse response)) {
            fail("応答の型が違う: " + res.getClass().getName());
            return;
        }
        assertNotNull(response.newTable());
        System.out.println("response time=" + (System.currentTimeMillis() - start) + " ms");
    }

    /** ほかのスレッドから先読みをやめさせて、同じエンジンを使える (マニュアルエンジンの呼び出し) */
    @Test(timeout = 30_000)
    public void cancelPonderTest() throws Exception {
        EngineExplorerMinMax e = engine(SLOW_TENSO);
        e.maxLevel(8);
        start(e);
        e.send(ponderRequest(ponderRoot()));
        Thread.sleep(300);
        // createNowExclusive() は、先読みをやめさせて、やめ終わるのを待ってから読む (結果は getNow() で取る)
        List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(EngineTestUtil.play("+7776FU", "-3334FU")));
        long start = System.currentTimeMillis();
        e.createNowExclusive(new EngineRequest(r -> { }, 3, list, false, start + 1000));
        assertNotNull("先読みをやめずに結果が出ない", e.getNow());
        assertTrue("先読みが 10 秒以内にやめ終わらない", System.currentTimeMillis() - start < 10_000);
        System.out.println("cancel wait=" + (System.currentTimeMillis() - start) + " ms");
    }

    /** 先読みしていないときに createNowExclusive() を呼んでも、次の先読みが飛ばされないこと */
    @Test(timeout = 30_000)
    public void ponderAfterExclusiveTest() throws Exception {
        final RecordingEngine e = new RecordingEngine();
        start(e);
        e.createNowExclusive(new EngineRequest(r -> { }, 1,
                List.of(new AbstractTable(ponderRoot())), false, 0));
        e.send(ponderRequest(ponderRoot()));
        assertNotNull("先読みが飛ばされた", e.ponders.poll(5, TimeUnit.SECONDS));
    }

    /** 先読みを記録するだけのエンジン */
    private static class RecordingEngine extends Engine {
        /** 受け取った先読みの要求 */
        final BlockingQueue<EnginePonder> ponders = new LinkedBlockingQueue<>();

        @Override
        public String getEngineId() {
            return "recording";
        }

        @Override
        public void createNow(EngineRequest r) {
            // 何もしない
        }

        @Override
        protected void ponder(EnginePonder p) {
            ponders.add(p);
        }
    }

    /** 自分の手が将棋サーバから返ってきたら、先読みを要求する */
    @Test(timeout = 30_000)
    public void statusManagerStartsPonderTest() throws Exception {
        StatusManager manager = new StatusManager();
        manager.forGUI(x -> { });
        RecordingEngine rec = new RecordingEngine();
        manager.addEngineStatusList(rec, true);
        for (String line : new String[] {
                "BEGIN Game_Summary", "Your_Turn:+", "BEGIN Time", "Time_Unit:1sec",
                "Total_Time:600", "END Time", "END Game_Summary",
                "START:test",
                "+2726FU,T1"}) {  // 自分 (先手) の手が返ってきた
            manager.invokeMessageData(line);
        }
        EnginePonder p = rec.ponders.poll(10, TimeUnit.SECONDS);
        assertNotNull(p);
        assertEquals(EngineTestUtil.play("+2726FU"), p.addTableList().getLast().table);
        assertEquals(2, p.turn());
        //
        // 相手の手が来たら思考を要求する (先読みは要求しない)
        manager.invokeMessageData("-8384FU,T1");
        assertNull(rec.ponders.poll(300, TimeUnit.MILLISECONDS));
        rec.send(new EngineStop());
    }
}
