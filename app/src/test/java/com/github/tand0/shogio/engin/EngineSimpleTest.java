package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 探索を伴わないエンジン
 * (EngineRandom, EngineEval, EngineRecordEval, EngineDatabase, EngineBadMove, EngineDbMove)
 * とメッセージ類のテスト
 */
public class EngineSimpleTest {

    /** キー→(win,los) を返すデータベースのモック */
    private static class MapDatabase implements MainDatabase {
        final Map<String, long[]> map = new HashMap<>();

        void put(Table table, long win, long los) {
            map.put(Arrays.toString(new TableKey(table).getKey()), new long[]{win, los});
        }

        @Override
        public long[] getData(long[] key) {
            return map.get(Arrays.toString(key));
        }
    }

    // ------------------------------------------------------------------ EngineRandom

    @Test
    public void testRandomInit() {
        Table init = EngineTestUtil.initTable();
        List<AbstractTable> children = init.createChild();
        EngineRandom e = new EngineRandom();
        for (int i = 0; i < 20; i++) {
            EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(init, 0, false));
            assertSame(init, res.oldTable());
            assertNotNull(res.newTable());
            assertTrue("合法手から選ばれる", children.contains(new AbstractTable(res.newTable())));
            assertNull(res.displayList());
            assertNotEquals(TableDefine.LOS, res.te());
        }
    }

    @Test
    public void testRandomDisplay() {
        Table init = EngineTestUtil.initTable();
        EngineResponse res = EngineTestUtil.think(new EngineRandom(), EngineTestUtil.request(init, 0, true));
        assertNotNull(res.displayList());
        assertEquals("先頭は現局面 + 30 手", 31, res.displayList().size());
        assertEquals(init, res.displayList().getFirst().table);
    }

    @Test
    public void testRandomNoMove() throws Exception {
        // 詰んでいる局面: 合法手がないので投了
        Table t = EngineTestUtil.loadCsa("mate", "001詰み_歩ひも.csa");
        assertTrue(t.createChild().isEmpty());
        EngineResponse res = EngineTestUtil.think(new EngineRandom(), EngineTestUtil.request(t, 0, false));
        assertNull(res.newTable());
        assertEquals(TableDefine.LOS, res.te());
    }

    // ------------------------------------------------------------------ EngineEval

    @Test
    public void testEvalSenteChoosesMax() {
        Table init = EngineTestUtil.initTable();
        EngineResponse res = EngineTestUtil.think(
                new EngineEval(EngineTestUtil.HASH_TENSO, new HashSet<>()),
                EngineTestUtil.request(init, 0, true));
        float max = -1;
        for (AbstractTable c : init.createChild()) {
            max = Math.max(max, EngineTestUtil.HASH_TENSO.runCompiledModel(c.table));
        }
        assertEquals("先手は評価値最大の手を選ぶ", max, res.eval(), 0f);
        assertEquals(max, EngineTestUtil.HASH_TENSO.runCompiledModel(res.newTable()), 0f);
        // 表示リストは先頭が現局面、以降は評価順
        assertEquals(31, res.displayList().size());
        assertEquals(init, res.displayList().getFirst().table);
        for (int i = 2; i < res.displayList().size(); i++) {
            float a = ((MinMaxEvalTable) res.displayList().get(i - 1)).eval;
            float b = ((MinMaxEvalTable) res.displayList().get(i)).eval;
            assertTrue("降順", a >= b);
        }
    }

    @Test
    public void testEvalGoteChoosesMin() {
        Table t = EngineTestUtil.play("+7776FU");
        EngineResponse res = EngineTestUtil.think(
                new EngineEval(EngineTestUtil.HASH_TENSO, new HashSet<>()),
                EngineTestUtil.request(t, 1, false));
        float min = 2;
        for (AbstractTable c : t.createChild()) {
            min = Math.min(min, EngineTestUtil.HASH_TENSO.runCompiledModel(c.table));
        }
        assertEquals("後手は評価値最小の手を選ぶ", min, res.eval(), 0f);
        assertNull(res.displayList());
    }

    @Test
    public void testEvalBadSet() {
        Table init = EngineTestUtil.initTable();
        // まず最善手を求め、それを悪手に登録すると別の手を選ぶ
        Table best = EngineTestUtil.think(
                new EngineEval(EngineTestUtil.HASH_TENSO, new HashSet<>()),
                EngineTestUtil.request(init, 0, false)).newTable();
        Set<AbstractTable> bad = new HashSet<>();
        bad.add(new AbstractTable(best));
        EngineResponse res = EngineTestUtil.think(
                new EngineEval(EngineTestUtil.HASH_TENSO, bad),
                EngineTestUtil.request(init, 0, true));
        assertNotEquals(best, res.newTable());
        assertEquals("悪手は表示リストからも除かれる", 30, res.displayList().size());
    }

    @Test
    public void testEvalBadSetNotEvaluated() {
        Table init = EngineTestUtil.initTable();
        Table best = EngineTestUtil.think(
                new EngineEval(EngineTestUtil.HASH_TENSO, new HashSet<>()),
                EngineTestUtil.request(init, 0, false)).newTable();
        Set<AbstractTable> bad = new HashSet<>();
        bad.add(new AbstractTable(best));
        // 推論した局面を記録する
        List<Table> evaluated = new ArrayList<>();
        EngineResponse res = EngineTestUtil.think(
                new EngineEval(table -> {
                    evaluated.add(table.clone());
                    return EngineTestUtil.HASH_TENSO.runCompiledModel(table);
                }, bad),
                EngineTestUtil.request(init, 0, false));
        assertNotEquals(best, res.newTable());
        assertEquals("悪手以外の 29 手だけ推論する", 29, evaluated.size());
        assertFalse("悪手は推論しない", evaluated.contains(best));
    }

    @Test
    public void testEvalModelMissing() {
        // モデルが無い (評価値が null) 場合でも例外にならず、手を返さない
        Table init = EngineTestUtil.initTable();
        EngineResponse res = EngineTestUtil.think(
                new EngineEval(table -> null, new HashSet<>()),
                EngineTestUtil.request(init, 0, true));
        assertNotNull(res);
        assertEquals(TableDefine.LOS, res.te());
    }

    @Test
    public void testExplorerModelMissing() {
        // モデルが無い (評価値が null) 場合でも例外にならない
        EngineExplorerMinMax e = new EngineExplorerMinMax(table -> null, new HashSet<>());
        e.maxLevel(2);
        EngineResponse res = EngineTestUtil.think(e,
                EngineTestUtil.request(EngineTestUtil.initTable(), 0, false));
        assertNotNull(res);
    }

    // ------------------------------------------------------------------ EngineRecordEval

    @Test
    public void testRecordEval() {
        EngineRecordEval e = new EngineRecordEval(EngineTestUtil.HASH_TENSO);
        // null / 空リストでは何もしない
        e.createNow(null);
        assertNull(e.getNow());
        e.createNow(new EngineRequest(EngineTestUtil.NOP_LISTENER, 0, new ArrayList<>(), true, 0));
        assertNull(e.getNow());
        //
        List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(EngineTestUtil.initTable()));
        list.add(new AbstractTable(EngineTestUtil.play("+7776FU")));
        list.add(new AbstractTable(EngineTestUtil.play("+7776FU", "-3334FU")));
        e.createNow(new EngineRequest(EngineTestUtil.NOP_LISTENER, 2, list, true, 0));
        EngineResponse res = e.getNow();
        assertEquals(3, res.displayList().size());
        for (int i = 0; i < 3; i++) {
            MinMaxEvalTable m = (MinMaxEvalTable) res.displayList().get(i);
            assertEquals(list.get(i).table, m.table);
            assertEquals(EngineTestUtil.HASH_TENSO.runCompiledModel(m.table), m.eval, 0f);
        }
        assertSame(list.getLast().table, res.oldTable());
        //
        // 評価が null (初期化前) の局面は飛ばす
        e = new EngineRecordEval(table -> null);
        e.createNow(new EngineRequest(EngineTestUtil.NOP_LISTENER, 2, list, true, 0));
        assertTrue(e.getNow().displayList().isEmpty());
        //
        // 非表示モード
        e.createNow(new EngineRequest(EngineTestUtil.NOP_LISTENER, 2, list, false, 0));
        assertNull(e.getNow().displayList());
    }

    // ------------------------------------------------------------------ EngineDatabase

    @Test
    public void testDatabase() {
        Table init = EngineTestUtil.initTable();
        Table a = EngineTestUtil.play("+7776FU");
        Table b = EngineTestUtil.play("+2726FU");
        MapDatabase db = new MapDatabase();
        db.put(a, 10, 30);
        db.put(b, 20, 5);
        //
        EngineResponse res = EngineTestUtil.think(new EngineDatabase(db, new HashSet<>()),
                EngineTestUtil.request(init, 0, true));
        assertEquals("先手は win が多い手", b, res.newTable());
        assertEquals(20f / 25f, res.eval(), 1e-6f);
        // 表示: 先頭が現局面、以降は対局数の多い順
        assertEquals(3, res.displayList().size());
        assertEquals(init, res.displayList().getFirst().table);
        assertEquals(a, res.displayList().get(1).table);
        assertEquals(b, res.displayList().get(2).table);
        //
        // 悪手に登録すると選ばれない
        Set<AbstractTable> bad = new HashSet<>();
        bad.add(new AbstractTable(b));
        res = EngineTestUtil.think(new EngineDatabase(db, bad), EngineTestUtil.request(init, 0, false));
        assertEquals(a, res.newTable());
        assertNull(res.displayList());
        //
        // DB に何もなければ指し手なし
        res = EngineTestUtil.think(new EngineDatabase(k -> null, new HashSet<>()),
                EngineTestUtil.request(init, 0, false));
        assertNull(res.newTable());
        assertEquals(0.5f, res.eval(), 0f);
    }

    @Test
    public void testDatabaseGote() {
        Table t = EngineTestUtil.play("+7776FU");
        Table a = EngineTestUtil.play("+7776FU", "-3334FU");
        Table b = EngineTestUtil.play("+7776FU", "-8384FU");
        MapDatabase db = new MapDatabase();
        db.put(a, 10, 30);
        db.put(b, 20, 5);
        EngineResponse res = EngineTestUtil.think(new EngineDatabase(db, new HashSet<>()),
                EngineTestUtil.request(t, 1, false));
        assertEquals("後手は los が多い手", a, res.newTable());
    }

    // ------------------------------------------------------------------ EngineBadMove

    @Test
    public void testBadMove() {
        Table init = EngineTestUtil.initTable();
        EngineResponse res = EngineTestUtil.think(new EngineBadMove(k -> null),
                EngineTestUtil.request(init, 0, true));
        assertSame(init, res.oldTable());
        assertNull(res.newTable());
        assertNotNull(res.displayList());
        assertEquals(init, res.displayList().getFirst().table);
        for (int i = 1; i < res.displayList().size(); i++) {
            assertTrue(res.displayList().get(i) instanceof DatabaseTable);
        }
        //
        res = EngineTestUtil.think(new EngineBadMove(k -> null), EngineTestUtil.request(init, 0, false));
        assertNull(res.displayList());
    }

    // ------------------------------------------------------------------ EngineDbMove

    @Test
    public void testDbMoveNoData() {
        // DB が取れない場合は fail() の結果のまま
        EngineDbMove e = new EngineDbMove(k -> null);
        EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(EngineTestUtil.initTable(), 0, true));
        assertNull(res.oldTable());
        assertTrue(res.displayList().isEmpty());
    }

    @Test
    public void testDbMoveAllData() {
        // 全ての子に DB 値がある
        Table init = EngineTestUtil.initTable();
        EngineDbMove e = new EngineDbMove(k -> new long[]{1, 1});
        EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(init, 0, true));
        assertEquals(init, res.oldTable());
        assertNull(res.newTable());
        assertEquals(init, res.displayList().getFirst().table);
        assertTrue(res.displayList().size() > 1);
    }

    // ------------------------------------------------------------------ メッセージ類

    @Test
    public void testResponseTe() {
        Table init = EngineTestUtil.initTable();
        Table next = EngineTestUtil.play("+7776FU");
        assertEquals(TableDefine.LOS, new EngineResponse(0, null, next, null, null, 0.5f).te());
        assertEquals(TableDefine.LOS, new EngineResponse(0, init, null, null, null, 0.5f).te());
        assertEquals(TableDefine.WIN, new EngineResponse(0, init, init.clone(), null, null, 0.5f).te());
        assertEquals("+7776FU", Table.changeTeIntToString(
                new EngineResponse(0, init, next, null, null, 0.5f).te()));
    }

    @Test
    public void testEngineStatus() {
        Engine engine = new EngineManual();
        EngineStatus s = new EngineStatus(engine, true);
        assertSame(engine, s.engine);
        assertTrue(s.decide);
        assertFalse(s.getEngineResponse());
        s.setEngineResponse(true);
        assertTrue(s.getEngineResponse());
    }

    @Test
    public void testGuiMessage() {
        assertEquals(new GUIMessage("a"), new GUIMessage("a"));
        assertNotEquals(new GUIMessage("a"), new GUIMessage("b"));
        assertNotEquals(new GUIMessage("a"), "a");
        assertEquals(new GUIMessage("a").hashCode(), new GUIMessage("a").hashCode());
    }

    @Test
    public void testRecords() {
        MessageConnectRequest m = new MessageConnectRequest(
                "127.0.0.1", 4081, "u", "p", true, false, "g", "+", true, 1, 2, 3, 4);
        assertEquals("127.0.0.1", m.ip());
        assertEquals(4081, m.port());
        assertEquals(4, m.minSon());
        MessageDisplayResponse d = new MessageDisplayResponse(new ArrayList<>());
        assertTrue(d.teTableList().isEmpty());
        MessageManualRequest r = new MessageManualRequest(null, "id");
        assertEquals("id", r.id());
        assertEquals(3, ST.values().length);
        assertEquals(ST.FIGHT, ST.valueOf("FIGHT"));
    }
}
