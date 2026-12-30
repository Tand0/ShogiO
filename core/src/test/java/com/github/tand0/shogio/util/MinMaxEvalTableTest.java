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
    public void constructorTest() {
        MinMaxEvalTable t = new MinMaxEvalTable(sente, 0.25f, 7);
        Assert.assertSame(sente, t.table);
        Assert.assertEquals(0.25f, t.eval, 0f);
        Assert.assertEquals(7, t.nowLevel);
        Assert.assertEquals(7, t.nowLevel());
        Assert.assertNull(t.childCache);
    }

    /** display() のテスト */
    @Test
    public void displayTest() {
        MinMaxEvalTable t = new MinMaxEvalTable(gote, 0.5f, 7);
        String s = t.display(sente);
        Assert.assertTrue(s.startsWith(gote.display(sente)));
        Assert.assertTrue(s.contains("%"));
        Assert.assertTrue(s.endsWith(" te:7"));
    }

    /** equals() のテスト */
    @Test
    public void equalsTest() {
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
    public void compareToTest() {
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

    /** 高速化の前に記録した regressionTest() の値 */
    private static final String GOLDEN_MINMAX =
            "48660a9ba334b8de853dae8f318fae9e9c3497586f39e5e5cd02a9b8a8f7f4b8";

    /** 高速化の前後で、比較と並べ替えの結果が変わらないことを確かめる (同じ評価値・同じ局面も入れる) */
    @Test
    public void regressionTest() {
        final java.util.List<Table> tables = RegressionHelper.randomTables(10, 80);
        final java.util.Random r = new java.util.Random(7);
        final java.util.List<MinMaxEvalTable> list = new java.util.ArrayList<>();
        for (int i = 0; i < 600; i++) {
            final Table t = tables.get(r.nextInt(tables.size()));
            list.add(new MinMaxEvalTable(t, r.nextInt(6) / 5f, i));
        }
        final String actual = RegressionHelper.digest(out -> {
            for (int i = 0; i < list.size(); i++) {
                for (int j = 0; j < 40; j++) {
                    final MinMaxEvalTable a = list.get(i);
                    final MinMaxEvalTable b = list.get((i * 7 + j * 13) % list.size());
                    out.writeInt(a.compareTo(b));
                    out.writeBoolean(a.equals(b));
                    out.writeBoolean(a.equals(b.table));
                }
            }
        });
        Assert.assertEquals(GOLDEN_MINMAX, actual);
    }

    /** 手数が分からないとき (負の値) は、手数を表示しない */
    @Test
    public void displayLevelTest() {
        final String known = new MinMaxEvalTable(gote, 0.25f, 0).display(sente);
        final String unknown = new MinMaxEvalTable(gote, 0.25f, -1).display(sente);
        Assert.assertTrue(known, known.endsWith(" te:0"));
        Assert.assertEquals(known.substring(0, known.length() - " te:0".length()), unknown);
    }

    /** 置換表: 同じ深さで、窓に対して意味のある値だけ使える */
    @Test
    public void ttTest() {
        MinMaxEvalTable t = new MinMaxEvalTable(new Table(null, 0), 0.5f, 0);
        Assert.assertFalse("何も入れていない", t.canUseTt(0, 0f, 1f));
        //
        t.storeTt(3, 0.5f, 0.2f, 0.8f); // 窓の中: 正確な値
        Assert.assertTrue(t.canUseTt(3, 0.6f, 0.7f));
        Assert.assertEquals(0.5f, t.ttValue(), 0f);
        Assert.assertFalse("深さが違う", t.canUseTt(2, 0.2f, 0.8f));
        Assert.assertFalse("深さが違う", t.canUseTt(4, 0.2f, 0.8f));
        //
        t.storeTt(3, 0.8f, 0.2f, 0.8f); // β 以上: 下限
        Assert.assertTrue(t.canUseTt(3, 0.2f, 0.7f));
        Assert.assertFalse(t.canUseTt(3, 0.2f, 0.9f));
        //
        t.storeTt(3, 0.2f, 0.2f, 0.8f); // α 以下: 上限
        Assert.assertTrue(t.canUseTt(3, 0.3f, 0.8f));
        Assert.assertFalse(t.canUseTt(3, 0.1f, 0.8f));
    }
}
