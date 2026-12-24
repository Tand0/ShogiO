package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.TableDefine;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** Engine (基底クラス) のテスト */
public class EngineTest {

    /** createNow() が呼ばれた時の状態を記録するテスト用エンジン */
    private static class RecordEngine extends Engine {
        /** createNow 時点の isInterruptOrTimeout() */
        final BlockingQueue<Boolean> interrupt = new ArrayBlockingQueue<>(10);

        @Override
        public String getEngineId() {
            return "record";
        }

        @Override
        public void createNow(EngineRequest r) {
            interrupt.add(isInterruptOrTimeout());
            setNow(new EngineResponse(r.turn(), null, null, RecordEngine.class, null, 0.25f));
        }
    }

    @Test
    public void failNullTest() {
        Engine e = new RecordEngine();
        e.fail(null);
        EngineResponse res = e.getNow();
        assertNotNull(res);
        assertEquals(-1, res.turn());
        assertNull(res.displayList());
        assertEquals(0.5f, res.eval(), 0f);
        assertEquals(TableDefine.LOS, res.te());
    }

    @Test
    public void failDisplayTest() {
        Engine e = new RecordEngine();
        e.fail(EngineTestUtil.request(EngineTestUtil.initTable(), 7, true));
        assertEquals(7, e.getNow().turn());
        assertNotNull(e.getNow().displayList());
        assertTrue(e.getNow().displayList().isEmpty());
        //
        e.fail(EngineTestUtil.request(EngineTestUtil.initTable(), 8, false));
        assertEquals(8, e.getNow().turn());
        assertNull(e.getNow().displayList());
    }

    @Test
    public void setGetNowTest() {
        Engine e = new RecordEngine();
        assertNull(e.getNow());
        EngineResponse res = new EngineResponse(1, null, null, Engine.class, null, 0.5f);
        e.setNow(res);
        assertSame(res, e.getNow());
    }

    @Test
    public void queueTest() throws InterruptedException {
        Engine e = new RecordEngine();
        assertTrue(e.queueIsEmpty());
        assertFalse(e.isInterruptOrTimeout());
        e.send(new EngineStop());
        assertFalse(e.queueIsEmpty());
        assertTrue("キューに要求があれば割り込み", e.isInterruptOrTimeout());
    }

    /** スレッドとして動かし、要求→応答、時間指定、停止を確認する */
    @Test
    public void runThreadTest() throws InterruptedException {
        RecordEngine e = new RecordEngine();
        BlockingQueue<Object> result = new ArrayBlockingQueue<>(10);
        Thread th = new Thread(e);
        th.setDaemon(true);
        th.start();
        try {
            // 時間指定なし
            List<AbstractTable> list = new ArrayList<>();
            list.add(new AbstractTable(EngineTestUtil.initTable()));
            e.send(new EngineRequest(result::put, 3, list, false, 0));
            Object o = result.poll(10, TimeUnit.SECONDS);
            assertTrue(o instanceof EngineResponse);
            assertEquals(3, ((EngineResponse) o).turn());
            assertEquals(Boolean.FALSE, e.interrupt.poll(10, TimeUnit.SECONDS));
            //
            // 時間切れ（過去の時刻）なら isInterruptOrTimeout() は true
            e.send(new EngineRequest(result::put, 4, list, false, System.currentTimeMillis() - 1000));
            assertNotNull(result.poll(10, TimeUnit.SECONDS));
            assertEquals(Boolean.TRUE, e.interrupt.poll(10, TimeUnit.SECONDS));
            //
            // 時間内（未来の時刻）なら isInterruptOrTimeout() は false
            e.send(new EngineRequest(result::put, 5, list, false, System.currentTimeMillis() + 60_000));
            assertNotNull(result.poll(10, TimeUnit.SECONDS));
            assertEquals(Boolean.FALSE, e.interrupt.poll(10, TimeUnit.SECONDS));
            //
            // 停止信号で応答が消える
            e.send(new EngineStop());
            long limit = System.currentTimeMillis() + 10_000;
            while ((e.getNow() != null) && (System.currentTimeMillis() < limit)) {
                Thread.sleep(10);
            }
            assertNull(e.getNow());
        } finally {
            th.interrupt();
            th.join(10_000);
        }
        assertFalse("interrupt でスレッドが終了する", th.isAlive());
    }

    @Test
    public void engineIdTest() {
        assertEquals("engine_manual", new EngineManual().getEngineId());
        assertEquals("engine_random", new EngineRandom().getEngineId());
        assertEquals("engine_mate", new EnginePnDn().getEngineId());
        assertEquals("engine_turn", new EngineRecordEval(EngineTestUtil.HASH_TENSO).getEngineId());
        assertEquals("engine_eval", new EngineEval(EngineTestUtil.HASH_TENSO, new java.util.HashSet<>()).getEngineId());
        assertEquals("engine_explorer",
                new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new java.util.HashSet<>()).getEngineId());
        assertEquals("engine_explorer_puct",
                new EngineExplorerPuct(EngineTestUtil.HASH_TENSO, new java.util.HashSet<>()).getEngineId());
        assertEquals("engine_database", new EngineDatabase(k -> null, new java.util.HashSet<>()).getEngineId());
        assertEquals("engine_db_move", new EngineDbMove(k -> null).getEngineId());
    }

    @Test
    public void manualDoesNothingTest() {
        EngineManual e = new EngineManual();
        EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(EngineTestUtil.initTable(), 0, false));
        assertNotNull(res);
        assertEquals(TableDefine.LOS, res.te());
    }
}
