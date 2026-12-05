package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** MinMaxEvalTable のテスト */
public class MinMaxEvalTableTest {
    /** 初期局面 (先手番) */
    private final Table sente = new Table(null, 0);
    /** 1手指した局面 (後手番) */
    private final Table gote = new Table(sente, Table.changeTeStringToInt("+7776FU"));
    /** 2手指した局面 (先手番) */
    private final Table sente2 = new Table(gote, Table.changeTeStringToInt("-3334FU"));

    /** コンストラクタと nowLevel() のテスト */
    @Test
    public void testConstructor() {
        MinMaxEvalTable t = new MinMaxEvalTable(sente, 0.25f, 7);
        Assert.assertSame(sente, t.table);
        Assert.assertEquals(0.25f, t.eval, 0f);
        Assert.assertEquals(7, t.nowLevel);
        Assert.assertEquals(7, t.nowLevel());
        Assert.assertNull(t.childCache);
    }

    /** display() のテスト */
    @Test
    public void testDisplay() {
        MinMaxEvalTable t = new MinMaxEvalTable(gote, 0.5f, 7);
        String s = t.display(sente);
        Assert.assertTrue(s.startsWith(gote.display(sente)));
        Assert.assertTrue(s.contains("%"));
        Assert.assertTrue(s.endsWith(" te:7"));
    }

    /** equals() のテスト */
    @Test
    public void testEquals() {
        MinMaxEvalTable a = new MinMaxEvalTable(sente, 0.25f, 0);
        Assert.assertEquals(a, a);
        // 局面が同じなら評価値が違っても同じ
        Assert.assertEquals(a, new MinMaxEvalTable(sente, 0.75f, 1));
        // 局面が違っても評価値が同じなら同じ
        Assert.assertEquals(a, new MinMaxEvalTable(gote, 0.25f, 1));
        // 局面も評価値も違えば異なる
        Assert.assertNotEquals(a, new MinMaxEvalTable(gote, 0.75f, 1));
        // MinMaxEvalTable 以外
        Assert.assertNotEquals(a, new AbstractTable(gote));
        Assert.assertNotEquals(a, "x");
        Assert.assertNotEquals(null, a);
    }

    /** compareTo() のテスト */
    @Test
    public void testCompareTo() {
        MinMaxEvalTable low = new MinMaxEvalTable(sente, 0.25f, 0);
        MinMaxEvalTable high = new MinMaxEvalTable(gote, 0.75f, 1);
        // 同じなら 0
        Assert.assertEquals(0, low.compareTo(low));
        Assert.assertEquals(0, low.compareTo(new MinMaxEvalTable(sente2, 0.25f, 2)));
        // 先手番: 相手の評価値が高いと -1、低いと 1
        Assert.assertEquals(-1, low.compareTo(high));
        Assert.assertEquals(1, new MinMaxEvalTable(sente2, 0.75f, 2)
                .compareTo(new MinMaxEvalTable(gote, 0.25f, 1)));
        // 後手番: 相手の評価値が高いと 1、低いと -1
        Assert.assertEquals(-1, high.compareTo(low));
        Assert.assertEquals(1, new MinMaxEvalTable(gote, 0.25f, 1)
                .compareTo(new MinMaxEvalTable(sente2, 0.75f, 2)));
    }
}
