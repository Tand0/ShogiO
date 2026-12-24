package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** DatabaseTable のテスト */
public class DatabaseTableTest {
    /** compareTo() のテスト */
    @Test
    public void compareToTest() {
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
    public void displayTest() {
        Table table1 = new Table(null, 0);
        AbstractTable evalTable =
                new DatabaseTable(table1, 1, 9);
        String string = evalTable.display(table1);
        Assert.assertNotNull(string);
        Assert.assertEquals("=======  12.26% w:1 l:9", string);
    }

    /** getWinLosToRate(win, los, turn) のテスト */
    @Test
    public void getWinLosToRateWithTurnTest() {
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

    /** 高速化の前に記録した regressionTest() の値 */
    private static final String GOLDEN_DATABASE =
            "e0bdcbd4bd0fc92448ae0c26bb742cb8882cb41e35336e6d5ad760dc639e7ee2";

    /** 高速化の前後で、勝率・比較の結果が変わらないことを確かめる (同じ勝率・同じ局面も入れる) */
    @Test
    public void regressionTest() {
        final java.util.List<Table> tables = RegressionHelper.randomTables(10, 80);
        final java.util.Random r = new java.util.Random(11);
        final java.util.List<DatabaseTable> list = new java.util.ArrayList<>();
        for (int i = 0; i < 600; i++) {
            final Table t = tables.get(r.nextInt(tables.size()));
            list.add(new DatabaseTable(t, r.nextInt(4) * 10L, r.nextInt(4) * 10L));
        }
        final String actual = RegressionHelper.digest(out -> {
            for (int i = 0; i < list.size(); i++) {
                final DatabaseTable a = list.get(i);
                out.writeFloat(DatabaseTable.getWinLosToRate(a.win, a.los));
                out.writeFloat(DatabaseTable.getWinLosToRate(a.win, a.los, i % 100));
                out.writeFloat(DatabaseTable.getWinLosToRate(a.win, a.los, i % 100, 1 + (i % 7)));
                for (int j = 0; j < 40; j++) {
                    final DatabaseTable b = list.get((i * 7 + j * 13) % list.size());
                    out.writeInt(a.compareTo(b));
                    out.writeBoolean(a.equals(b));
                }
                RegressionHelper.writeLongs(out, a.table.flippingHorizontal().createUndo());
                // 上下反転すると先手と後手が入れ替わるので、勝ち数と負け数も入れ替わる
                RegressionHelper.writeLongs(out, a.table.flippingVertical().createUndo());
                out.writeLong(a.los);
                out.writeLong(a.win);
            }
        });
        Assert.assertEquals(GOLDEN_DATABASE, actual);
    }
}
