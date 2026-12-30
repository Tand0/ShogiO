package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.EndTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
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
        press(id, -1);
        press(id, 31);
    }

    /** 何手目かを渡してボタンを押し、表示される手にその手数が付くことを確かめる
     * @param id ボタンの ID の名前
     * @param turn 次に指す手が何手目か
     * @throws Exception 例外
     */
    private void press(String id, int turn) throws Exception {
        manager.send(new MessageManualRequest(new OldNewTable(null, new Table(null, 0)), id, turn));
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
        for (var x : list.subList(1, list.size())) {
            assertEquals(id, turn, ((MinMaxEvalTable) x).nowLevel());
        }
    }

    /** ボタンを押して、表示される一覧を受け取る
     * @param id ボタンの ID の名前
     * @param table 盤の局面
     * @return 一覧
     * @throws Exception 例外
     */
    private List<? extends AbstractTable> show(String id, Table table) throws Exception {
        manager.send(new MessageManualRequest(new OldNewTable(null, table), id));
        while (true) {
            final Object x = gui.poll(30, TimeUnit.SECONDS);
            assertNotNull("応答が無い: " + id, x);
            if (x instanceof MessageDisplayResponse res) {
                return res.teTableList();
            }
        }
    }

    /** 詰みの局面では、前に調べた局面の結果ではなく、詰みの行だけが出ること
     * @throws Exception 例外
     */
    @Test
    public void matedAfterOtherPositionTest() throws Exception {
        final Table mated = EngineTestUtil.loadCsa("mate", "001詰み_歩ひも.csa");
        for (String id : List.of("engine_eval", "engine_explorer", "engine_explorer_puct", "engine_random",
                "engine_mate", "engine_db_move", "engine_database", "engine_turn")) {
            assertTrue(id, !show(id, new Table(null, 0)).isEmpty());
            final var list = show(id, mated);
            assertEquals(id, 1, list.size());
            assertEquals(id, mated, list.getFirst().table);
            assertEquals(id, (mated.getSide() == 0) ? "詰み（先手の負け）" : "詰み（後手の負け）",
                    list.getFirst().display(mated));
            assertEquals(id, (mated.getSide() == 0) ? 0f : 1f, ((MinMaxEvalTable) list.getFirst()).eval, 0f);
        }
    }

    /** 詰みが無いなど、結果が無いときは、前の結果ではなく、調べた局面だけが出ること
     * @throws Exception 例外
     */
    @Test
    public void noResultTest() throws Exception {
        final Table next = EngineTestUtil.play("+7776FU");
        show("engine_db_move", new Table(null, 0));
        final var list = show("engine_db_move", next);  // 定跡に無い局面
        assertEquals(1, list.size());
        assertEquals(next, list.getFirst().table);
    }

    /** まだ指せる手がある局面は、終わった局面にならないこと。相手の玉を取れる局面は、手番の側の勝ちになること */
    @Test
    public void endTableTest() {
        assertNull(EndTable.of(new Table(null, 0)));
        // 王手を受けずに別の手を指した局面 (次に玉を取れる)
        final Table table = EngineTestUtil.play("+7776FU", "-5142OU", "+8833UM", "-9394FU");
        final EndTable end = EndTable.of(table);
        assertNotNull(end);
        assertEquals("終局（先手の勝ち）", end.display(null));
        assertEquals(1f, end.eval, 0f);
    }

    /** それぞれのボタンで、別のエンジンが動くこと
     * @throws Exception 例外
     */
    @Test
    public void bothButtonsTest() throws Exception {
        press("engine_explorer");
        assertEquals(EngineExplorerMinMax.class, manager.explorerMinMax().getNow().cls());
        press("engine_explorer_puct");
        press("engine_eval");
        assertEquals(EngineExplorerPuct.class, manager.explorer().getNow().cls());
    }
}
