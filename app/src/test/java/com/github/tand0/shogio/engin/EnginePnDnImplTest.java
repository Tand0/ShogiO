package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.PnDnTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** EnginePnDnImpl の部品のテスト */
public class EnginePnDnImplTest {

    /** 中断しない実装 */
    private EnginePnDnImpl impl;

    @Before
    public void setUp() {
        impl = new EnginePnDnImpl() {
            @Override
            public boolean isEnd() {
                return false;
            }
        };
    }

    private static PnDnTable pnDn(Table t, int pn0, int pn1) {
        PnDnTable p = new PnDnTable(t, 1);
        p.setPn(0, pn0);
        p.setPn(1, pn1);
        return p;
    }

    @Test
    public void testRemoveIf() {
        List<PnDnTable> list = new ArrayList<>();
        Table init = EngineTestUtil.initTable();
        PnDnTable a = pnDn(init, 1, 0);  // or=0 の dn==0
        PnDnTable b = pnDn(EngineTestUtil.play("+7776FU"), 1, 2);
        PnDnTable c = pnDn(EngineTestUtil.play("+2726FU"), 1, 0);  // or=0 の dn==0
        PnDnTable d = pnDn(EngineTestUtil.play("+1716FU"), 1, 3);
        list.add(a);
        list.add(b);
        list.add(c);
        list.add(d);
        impl.removeIf(0, list);
        assertEquals(List.of(b, d), list);
        //
        impl.removeIf(1, list); // or=1 の dn は pn[0] == 1 なので残る
        assertEquals(2, list.size());
        //
        List<PnDnTable> empty = new ArrayList<>();
        impl.removeIf(0, empty);
        assertTrue(empty.isEmpty());
    }

    @Test
    public void testGetMinPnList() {
        assertNull(impl.getMinPnList(0, new ArrayList<>()));
        //
        List<PnDnTable> list = new ArrayList<>();
        PnDnTable a = pnDn(EngineTestUtil.play("+7776FU"), 5, 1);
        PnDnTable b = pnDn(EngineTestUtil.play("+2726FU"), 2, 1);
        PnDnTable c = pnDn(EngineTestUtil.play("+1716FU"), 3, 1);
        list.add(a);
        list.add(b);
        list.add(c);
        assertSame("最小の pn", b, impl.getMinPnList(0, list));
        // 最小のpnを見つけたら同じ検索はしないので消す
        assertEquals(List.of(a, c), list);
        //
        // pn==0 を見つけたらそこで打ち切ってその要素を消す
        list = new ArrayList<>(List.of(a, pnDn(EngineTestUtil.initTable(), 0, 1), c));
        PnDnTable zero = list.get(1);
        assertSame(zero, impl.getMinPnList(0, list));
        assertEquals(List.of(a, c), list);
    }

    /** 子局面キャッシュ: 同じインスタンスを返しつつ、リストは毎回新しい */
    @Test
    public void testCreateChildCached() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "test_01_tume.csa");
        PnDnTable root = new PnDnTable(t, 1);
        List<PnDnTable> first = impl.createChildCached(0, root);
        assertTrue("王手は存在する", !first.isEmpty());
        for (PnDnTable p : first) {
            // OR ノードの子は全て王手
            assertTrue(p.table.checkSelfMate(p.table.getSide(),
                    new com.github.tand0.shogio.util.AllBitboard(p.table)));
        }
        List<PnDnTable> second = impl.createChildCached(0, root);
        assertNotSame(first, second);
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertSame(first.get(i), second.get(i));
        }
        // 返したリストを書き換えてもキャッシュは壊れない
        second.clear();
        assertEquals(first.size(), impl.createChildCached(0, root).size());
        // or が違えば作り直す
        assertNotNull(impl.createChildCached(1, root));
        assertNull(root.getChildCache(0));
        assertNotNull(root.getChildCache(1));
    }

    /** 既に勝っている局面 (相手玉に王手が掛かっている) では WIN の子が1つだけ返る */
    @Test
    public void testCreateChildWin() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "0手詰め先手+.csa");
        PnDnTable root = new PnDnTable(t, 1);
        List<PnDnTable> list = impl.createChildCached(0, root);
        assertEquals(1, list.size());
        assertEquals(t, list.getFirst().table);
        assertEquals("親の pn は 0 (詰み)", 0, root.getPn(0));
        assertEquals(Integer.MAX_VALUE, root.getDn(0));
        assertEquals(TableDefine.WIN, t.getNewTe(list.getFirst().table));
    }

    @Test
    public void testCreateNowClearsState() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "test_02_tume.csa");
        PnDnTable a = impl.createNow(t);
        PnDnTable b = impl.createNow(t);
        assertNotNull(a);
        assertNotNull(b);
        assertEquals("何度呼んでも同じ結果", a.table, b.table);
    }
}
