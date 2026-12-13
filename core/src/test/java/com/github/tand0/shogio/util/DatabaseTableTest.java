package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** DatabaseTable のテスト */
public class DatabaseTableTest {
    /** 反転のテスト */
    @Test
    public void flippingTest() {
        Table table = new Table(null, 0);
        DatabaseTable eT = new DatabaseTable(table, 2, 1);
        //
        // 上下反転すると先手有利になるはずである
        Assert.assertEquals(eT, eT.flippingVertical().flippingVertical());
        DatabaseTable flipping = eT.flippingVertical();
        float flippingEval = DatabaseTable.getWinLosToRate(flipping.win, flipping.los);
        float etEval = DatabaseTable.getWinLosToRate(eT.win, eT.los);
        Assert.assertTrue(flippingEval <= etEval);
        Assert.assertEquals(flipping.win , eT.los);
        Assert.assertEquals(flipping.los , eT.win);
        //
        // 左右反転しても勝利は変わらない
        Assert.assertEquals(eT, eT.flippingHorizontal().flippingHorizontal());
        flipping = eT.flippingHorizontal();
        flippingEval = DatabaseTable.getWinLosToRate(flipping.win, flipping.los);
        etEval = DatabaseTable.getWinLosToRate(eT.win, eT.los);
        Assert.assertEquals(flippingEval, etEval, 0.0f);
        Assert.assertEquals(flipping.win , eT.win);
        Assert.assertEquals(flipping.los , eT.los);
    }
    /** compareTo() のテスト */
    @Test
    public void testCompareTo() {
        int late1Win = 1;
        int late1Los = 9;
        int late2Win = 2;
        int late2Los = 8;
        Table table1 = new Table(null, 0);
        Table table2 = new Table(table1,Table.changeTeStringToInt("+7776FU"));
        table2 = new Table(table2,Table.changeTeStringToInt("-3334FU"));
        //
        DatabaseTable eT11 = new DatabaseTable(table1, late1Win, late1Los);
        DatabaseTable eT12 = new DatabaseTable(table1, late2Win, late2Los);
        DatabaseTable eT21 = new DatabaseTable(table2, late1Win, late1Los);
        DatabaseTable eT22 = new DatabaseTable(table2, late2Win, late2Los);
        Assert.assertEquals(eT11, eT12); // 同じ値
        Assert.assertEquals(eT21, eT22); // 同じ値
        Assert.assertEquals(0  , eT11.compareTo(eT12)); // 同じ値
        Assert.assertEquals(0  , eT21.compareTo(eT22)); // 同じ値
        Assert.assertEquals(-1 , eT11.compareTo(eT22));
        Assert.assertEquals(1  , eT22.compareTo(eT11));
    }

    /** 表示テスト */
    @Test
    public void testDisplay() {
        Table table1 = new Table(null, 0);
        AbstractTable evalTable =
                new DatabaseTable(table1, 1, 9);
        String string = evalTable.display(table1);
        Assert.assertNotNull(string);
        Assert.assertEquals("=======  12.26% w:1 l:9", string);
    }

    /** getWinLosToRate(win, los, turn) のテスト */
    @Test
    public void testGetWinLosToRateWithTurn() {
        // データが無ければ 0.5
        Assert.assertEquals(0.5f, DatabaseTable.getWinLosToRate(0, 0, 10), 0f);
        // 片方だけなら 0.0 / 1.0
        Assert.assertEquals(0.0f, DatabaseTable.getWinLosToRate(0, 3, 10), 0f);
        Assert.assertEquals(1.0f, DatabaseTable.getWinLosToRate(3, 0, 10), 0f);
        // 総手数 100 として計算する
        for (long turn : new long[]{0, 50, 99, 200}) {
            Assert.assertEquals(DatabaseTable.getWinLosToRate(2, 1, turn, 100),
                    DatabaseTable.getWinLosToRate(2, 1, turn), 0f);
        }
        // 終盤ほど平滑化が弱まり、実測の勝率に近づく
        float early = DatabaseTable.getWinLosToRate(9, 1, 0);
        float late = DatabaseTable.getWinLosToRate(9, 1, 99);
        Assert.assertTrue(early < late);
        Assert.assertTrue(late < 0.9f);
    }

    /** 事前の勝率を指定すると、対局数が少ないほどその値に近づく */
    @Test
    public void priorTest() {
        // 1 局だけ (先手勝ち: win=10, los=1) の序盤の局面
        final float neutral = DatabaseTable.getWinLosToRate(10, 1, 0, 100);
        final float sameAsNeutral = DatabaseTable.getWinLosToRate(10, 1, 0, 100, 0.5);
        Assert.assertEquals(neutral, sameAsNeutral, 1e-6f);
        // 先手が負けた対局でも、先手の駒得が大きければ 0.5 より上に寄る
        final float lost = DatabaseTable.getWinLosToRate(1, 10, 0, 100, 0.5);
        final float lostWithMaterial = DatabaseTable.getWinLosToRate(1, 10, 0, 100, 0.9);
        Assert.assertTrue(lost < lostWithMaterial);
        // 対局数が多いと、事前の勝率の影響は小さい
        final float many = DatabaseTable.getWinLosToRate(1000, 10000, 0, 100, 0.9);
        final float manyNeutral = DatabaseTable.getWinLosToRate(1000, 10000, 0, 100, 0.5);
        Assert.assertEquals(manyNeutral, many, 0.001f);
    }
}
