package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** PnDnTable の Test */
public class PnDnTableTest {

    /** equals() のテスト */
    @Test
    public void equalsTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(t1,Table.changeTeStringToInt("+7776FU"));
        AbstractTable addTable1A = new AbstractTable(t1);
        AbstractTable addTable1B = new AbstractTable(t1);
        AbstractTable addTable2 = new AbstractTable(t2);
        //
        Assert.assertEquals(addTable1A, addTable1B);
        Assert.assertNotEquals(addTable1A, addTable2);
        //
        PnDnTable p1a = new PnDnTable(addTable1A.table, 1);
        PnDnTable p1b = new PnDnTable(addTable1B.table, 1);
        PnDnTable p2 = new PnDnTable(addTable2.table, 1);
        //
        Assert.assertEquals(p1a, p1b);
        Assert.assertNotEquals(p1a, p2);
        //
        Assert.assertEquals(1, p1a.getPn(0));
        Assert.assertEquals(1, p1a.getDn(0));
        Assert.assertEquals(1, p1a.getPn(1));
        Assert.assertEquals(1, p1a.getDn(1));
        //
        p1a.setPn(0, 2);
        p1a.setDn(0, 3);
        //
        Assert.assertEquals(2, p1a.getPn(0));
        Assert.assertEquals(3, p1a.getDn(0));
        Assert.assertEquals(3, p1a.getPn(1));
        Assert.assertEquals(2, p1a.getDn(1));
        //
        p1a.setPn(1, 3);
        p1a.setDn(1, 2);
        //
        Assert.assertEquals(2, p1a.getPn(0));
        Assert.assertEquals(3, p1a.getDn(0));
        Assert.assertEquals(3, p1a.getPn(1));
        Assert.assertEquals(2, p1a.getDn(1));
        //
        String string = p1a.display(addTable1A.table);
        Assert.assertTrue(string.contains(":2"));
        Assert.assertTrue(string.contains(":3"));
    }

    /** isNotExpand() / setExpand() のテスト */
    @Test
    public void expandTest() {
        PnDnTable p = new PnDnTable(new Table(null, 0), 1);
        Assert.assertTrue(p.isNotExpand());
        p.setExpand();
        Assert.assertFalse(p.isNotExpand());
        Assert.assertTrue(p.expandFlag);
    }

    /** 指定した Pn, Dn の子局面リストを作る */
    private static java.util.List<PnDnTable> children(int or, int[] pn, int[] dn) {
        java.util.List<PnDnTable> list = new java.util.ArrayList<>();
        for (int i = 0; i < pn.length; i++) {
            PnDnTable p = new PnDnTable(new Table(null, 0), 1);
            p.setPn(or, pn[i]);
            p.setDn(or, dn[i]);
            list.add(p);
        }
        return list;
    }

    /** setPnMin() のテスト */
    @Test
    public void setPnMinTest() {
        for (int or = 0; or < 2; or++) {
            PnDnTable p = new PnDnTable(new Table(null, 0), 1);
            p.setPnMin(children(or, new int[]{3, 1, 2}, new int[]{9, 9, 9}), or);
            Assert.assertEquals(1, p.getPn(or));
            Assert.assertEquals(1, p.getDn(or)); // Dn は変わらない
            // 0 があれば 0 (途中で打ち切り)
            p.setPnMin(children(or, new int[]{3, 0, -1}, new int[]{9, 9, 9}), or);
            Assert.assertEquals(0, p.getPn(or));
            // 空なら MAX_VALUE
            p.setPnMin(new java.util.ArrayList<>(), or);
            Assert.assertEquals(Integer.MAX_VALUE, p.getPn(or));
        }
    }

    /** setDnSum() のテスト */
    @Test
    public void setDnSumTest() {
        for (int or = 0; or < 2; or++) {
            PnDnTable p = new PnDnTable(new Table(null, 0), 1);
            p.setDnSum(children(or, new int[]{9, 9, 9}, new int[]{1, 2, 3}), or);
            Assert.assertEquals(6, p.getDn(or));
            Assert.assertEquals(1, p.getPn(or)); // Pn は変わらない
            // MAX_VALUE があれば MAX_VALUE
            p.setDnSum(children(or, new int[]{9, 9, 9},
                    new int[]{1, Integer.MAX_VALUE, 3}), or);
            Assert.assertEquals(Integer.MAX_VALUE, p.getDn(or));
            // 空なら 0
            p.setDnSum(new java.util.ArrayList<>(), or);
            Assert.assertEquals(0, p.getDn(or));
        }
    }

    /** 高速化の前に記録した regressionTest() の値 */
    private static final String GOLDEN_PNDN =
            "34afa21b35b1046eb6e5943afed3d04c329ca8aa2b6855774f1d528eafd1f04b";

    /** 高速化の前後で、証明数・反証数の集計の結果が変わらないことを確かめる */
    @Test
    public void regressionTest() {
        final java.util.Random r = new java.util.Random(3);
        final Table t = new Table(null, 0);
        final String actual = RegressionHelper.digest(out -> {
            for (int n = 0; n < 2000; n++) {
                final java.util.List<PnDnTable> list = new java.util.ArrayList<>();
                final int size = r.nextInt(6);
                for (int i = 0; i < size; i++) {
                    final PnDnTable c = new PnDnTable(t, r.nextInt(5));
                    final int pick = r.nextInt(10);
                    c.setPn(r.nextInt(2), (pick == 0) ? Integer.MAX_VALUE : r.nextInt(1000));
                    c.setDn(r.nextInt(2), (pick == 1) ? Integer.MAX_VALUE : r.nextInt(1000));
                    list.add(c);
                }
                final int or = r.nextInt(2);
                final PnDnTable p = new PnDnTable(t, 1);
                p.setPnMin(list, or);
                p.setDnSum(list, or);
                for (int s = 0; s < 2; s++) {
                    out.writeInt(p.getPn(s));
                    out.writeInt(p.getDn(s));
                }
                out.writeBoolean(p.isNotExpand());
            }
        });
        Assert.assertEquals(GOLDEN_PNDN, actual);
    }
}
