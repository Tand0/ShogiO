package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.PnDnInfo;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableTestHelper;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** PnDnSearch の部品のテスト */
public class PnDnSearchTest {

    /** 中断しない実装 */
    private PnDnSearch impl;

    @Before
    public void setUp() {
        impl = new PnDnSearch() {
            @Override
            public boolean isEnd() {
                return false;
            }
        };
    }

    /** 子局面: OR ノードでは王手だけを作り、一度作ったら PnDnInfo に残して使い回す */
    @Test
    public void createChildListTest() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "test_01_tume.csa");
        PnDnInfo root = new PnDnInfo(t, 1);
        List<PnDnInfo> list = impl.createChildList(0, root);
        assertTrue("王手は存在する", !list.isEmpty());
        for (PnDnInfo p : list) {
            // OR ノードの子は全て王手
            assertTrue(TableTestHelper.checkSelfMate(p.table, p.table.getSide(),
                    new com.github.tand0.shogio.util.AllBitboard(p.table)));
        }
        assertNull(root.getChildCache(0));
        assertSame("1 回目は先頭の子局面を返す", list.getFirst(), impl.calculateNode(0, root));
        PnDnInfo[] cache = root.getChildCache(0);
        assertEquals(list, List.of(cache));
        impl.calculateNode(0, root);
        assertSame("2 回目は作り直さない", cache, root.getChildCache(0));
        assertNull("or が違えば使わない", root.getChildCache(1));
    }

    /** 子局面が全部決着済み (不詰み) なら、親も不詰みにする */
    @Test
    public void allChildrenDecidedTest() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "test_01_tume.csa");
        PnDnInfo root = new PnDnInfo(t, 1);
        impl.calculateNode(0, root);
        for (PnDnInfo p : root.getChildCache(0)) {
            p.setPn(0, Integer.MAX_VALUE);
            p.setDn(0, 0);
        }
        assertNull(impl.calculateNode(0, root));
        assertEquals("子局面が全部不詰みなら、不詰み", 0, root.getDn(0));
        assertEquals(Integer.MAX_VALUE, root.getPn(0));
    }

    /** 既に勝っている局面 (相手玉に王手が掛かっている) では WIN の子が1つだけ返る */
    @Test
    public void createChildWinTest() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "0手詰め先手+.csa");
        PnDnInfo root = new PnDnInfo(t, 1);
        List<PnDnInfo> list = impl.createChildList(0, root);
        assertEquals(1, list.size());
        assertEquals(t, list.getFirst().table);
        assertEquals("親の pn は 0 (詰み)", 0, root.getPn(0));
        assertEquals(Integer.MAX_VALUE, root.getDn(0));
        assertEquals(TableDefine.WIN, t.getNewTe(list.getFirst().table));
    }

    @Test
    public void createNowClearsStateTest() throws Exception {
        Table t = EngineTestUtil.loadCsa("mate_engine", "test_02_tume.csa");
        PnDnInfo a = impl.createNow(t);
        PnDnInfo b = impl.createNow(t);
        assertNotNull(a);
        assertNotNull(b);
        assertEquals("何度呼んでも同じ結果", a.table, b.table);
    }

    /** 実戦 (2026-12-16、Main 対 Lesserkai) で誤って詰みと判定した局面の手順 (42 手目まで) */
    private static final String GAME_42 = "+2726FU -8384FU +2625FU -8485FU +7776FU -4132KI +8877KA -3334FU"
            + " +7988GI -2277UM +8877GI -3122GI +1716FU -2233GI +1615FU -5142OU +6978KI -7172GI"
            + " +3948GI -4231OU +4746FU -3122OU +3736FU -6364FU +2937KE -4344FU +4645FU -0054KA"
            + " +4544FU -5436KA +0058KA -3663KA +4847GI -6152KI +2524FU -2324FU +5968OU -2223OU"
            + " +0025FU -2425FU +3725KE -3322GI";

    /** 実戦で続いた王手 (43〜50 手目) */
    private static final String GAME_43_50 = "+2513NK -2313OU +1514FU -1312OU +1413TO -2113KE +1913NY -1213OU";

    /**
     * 調べ途中の受けを集計から落とすと、「他の受けは全部詰み」のときに詰みと誤判定する。
     * 実戦では ▲1三桂成 から王手を続けたが、玉に逃げられた (最後は ▲1四歩打 に △同玉)。
     * どの局面も詰まないので、null を返す。
     */
    @Test
    public void noFalseMateFromGameTest() {
        String[] line = GAME_43_50.split(" ");
        for (int n = 0; n <= line.length; n += 2) {
            List<String> moves = new ArrayList<>(List.of(GAME_42.split(" ")));
            moves.addAll(List.of(line).subList(0, n));
            Table t = EngineTestUtil.play(moves.toArray(new String[0]));
            assertNull("42+" + n + " 手目の局面は詰まない", impl.createNow(t));
        }
    }
}
