package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 「評価 (MinMax)」と「評価 (MCTS)」のボタンのテスト */
public class StatusManagerExplorerButtonTest {

    /** 状態管理 */
    private StatusManager manager;

    /** 状態管理のスレッド */
    private Thread thread;

    /** GUI に送られたもの */
    private final BlockingQueue<Object> gui = new LinkedBlockingQueue<>();

    /** 準備
     * @throws Exception 例外
     */
    @Before
    public void setUp() throws Exception {
        manager = new StatusManager();
        manager.forGUI(gui::add);
        manager.setDatabase(k -> null);
        manager.setTFLiteManager(EngineTestUtil.MATERIAL_TENSO);
        thread = new Thread(manager);
        thread.start();
        // エンジンのスレッドはテストの後も残るので、探索木を小さくしてメモリを使いすぎないようにする
        manager.send(new MessageRequest() {
            @Override
            public void run(StatusManager m) {
                m.explorer().maxTableFactory(2000);
                m.explorerMinMax().maxTableFactory(2000);
            }
        });
    }

    /** 後始末 */
    @After
    public void tearDown() {
        thread.interrupt();
    }

    /** ボタンを押して、評価値の付いた手が表示されることを確かめる
     * @param id ボタンの ID の名前
     * @throws Exception 例外
     */
    private void press(String id) throws Exception {
        manager.send(new MessageManualRequest(new OldNewTable(null, new Table(null, 0)), id));
        // 先に、何を指したかの文が届く
        final Object message = gui.poll(30, TimeUnit.SECONDS);
        assertNotNull("指した手の文が無い: " + id, message);
        assertTrue(id + ": " + message, String.valueOf(message).startsWith("manual engine=" + id + " te="));
        final Object result = gui.poll(30, TimeUnit.SECONDS);
        assertNotNull("応答が無い: " + id, result);
        assertTrue(id + ": " + result, result instanceof MessageDisplayResponse);
        final var list = ((MessageDisplayResponse) result).teTableList();
        assertTrue("手が無い: " + id, 2 <= list.size());
        assertTrue("評価値が無い: " + id, list.getLast() instanceof MinMaxEvalTable);
    }

    /** それぞれのボタンで、別のエンジンが動くこと
     * @throws Exception 例外
     */
    @Test
    public void bothButtonsTest() throws Exception {
        press("engine_explorer");
        assertEquals(EngineExplorerMinMax.class, manager.explorerMinMax().getNow().cls());
        press("engine_explorer_puct");
        assertEquals(EngineExplorerPuct.class, manager.explorer().getNow().cls());
    }
}
