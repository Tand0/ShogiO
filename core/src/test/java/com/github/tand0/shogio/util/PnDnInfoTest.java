package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** PnDnInfo の Test */
public class PnDnInfoTest {

    /** equals() のテスト */
    @Test
    public void equalsTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(t1,Table.changeTeStringToInt("+7776FU"));
        TableInfo addTable1A = new TableInfo(t1);
        TableInfo addTable1B = new TableInfo(t1);
        TableInfo addTable2 = new TableInfo(t2);
        //
        Assert.assertEquals(addTable1A, addTable1B);
        Assert.assertNotEquals(addTable1A, addTable2);
        //
        PnDnInfo p1a = new PnDnInfo(addTable1A.table, 1);
        PnDnInfo p1b = new PnDnInfo(addTable1B.table, 1);
        PnDnInfo p2 = new PnDnInfo(addTable2.table, 1);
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
        PnDnInfo p = new PnDnInfo(new Table(null, 0), 1);
        Assert.assertTrue(p.isNotExpand());
        p.setExpand();
        Assert.assertFalse(p.isNotExpand());
        Assert.assertTrue(p.expandFlag);
    }

    /** 指定した Pn, Dn の子局面を作る */
    private static PnDnInfo[] children(int or, int[] pn, int[] dn) {
        final PnDnInfo[] list = new PnDnInfo[pn.length];
        for (int i = 0; i < pn.length; i++) {
            list[i] = new PnDnInfo(new Table(null, 0), 1);
            list[i].setPn(or, pn[i]);
            list[i].setDn(or, dn[i]);
        }
        return list;
    }

    /** setPnDn() のテスト (Pn は最小値、Dn は合計値) */
    @Test
    public void setPnDnTest() {
        final int max = Integer.MAX_VALUE;
        for (int or = 0; or < 2; or++) {
            PnDnInfo p = new PnDnInfo(new Table(null, 0), 1);
            p.setPnDn(children(or, new int[]{3, 1, 2}, new int[]{1, 2, 3}), or);
            Assert.assertEquals(1, p.getPn(or));
            Assert.assertEquals(6, p.getDn(or));
            // 詰み (Pn が 0) の子局面があれば、Pn は 0、Dn は MAX_VALUE
            p.setPnDn(children(or, new int[]{3, 0, 2}, new int[]{1, max, 3}), or);
            Assert.assertEquals(0, p.getPn(or));
            Assert.assertEquals(max, p.getDn(or));
            // 決着済み (Dn が 0) の子局面は、結果に影響しない
            p.setPnDn(children(or, new int[]{max, 4, max}, new int[]{0, 5, 0}), or);
            Assert.assertEquals(4, p.getPn(or));
            Assert.assertEquals(5, p.getDn(or));
            // 空なら Pn は MAX_VALUE、Dn は 0
            p.setPnDn(new PnDnInfo[0], or);
            Assert.assertEquals(max, p.getPn(or));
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
                final java.util.List<PnDnInfo> list = new java.util.ArrayList<>();
                final int size = r.nextInt(6);
                for (int i = 0; i < size; i++) {
                    final PnDnInfo c = new PnDnInfo(t, r.nextInt(5));
                    final int pick = r.nextInt(10);
                    c.setPn(r.nextInt(2), (pick == 0) ? Integer.MAX_VALUE : r.nextInt(1000));
                    c.setDn(r.nextInt(2), (pick == 1) ? Integer.MAX_VALUE : r.nextInt(1000));
                    list.add(c);
                }
                final int or = r.nextInt(2);
                final PnDnInfo p = new PnDnInfo(t, 1);
                p.setPnDn(list.toArray(new PnDnInfo[0]), or);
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
