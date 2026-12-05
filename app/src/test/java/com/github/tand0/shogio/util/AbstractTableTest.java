package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** TeTable の Test */
public class AbstractTableTest {

    /** display：LOS の場合は ------- が返る **/
    @Test
    public void testDisplayLos() {
        Table table = new Table(null, 0);
        AbstractTable tt = new AbstractTable(table);
        //
        Assert.assertEquals(Table.WIN_STRING, tt.display(table));
    }

    /** display のテスト */
    @Test
    public void testDisplayNormal() {
        Table table = new Table(null, 0);
        AbstractTable tt = new AbstractTable(table);
        //
        Assert.assertNotNull(tt.display(table));
    }

    /** equals：TeTable 同士で table が同じなら true */
    @Test
    public void testEqualsTeTable() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(null, 0);

        AbstractTable a = new AbstractTable(t1);
        AbstractTable b = new AbstractTable(t2);
        Assert.assertEquals(a, b);
    }

    /** equals：Table と比較しても table が同じなら true */
    @Test
    public void testEqualsTable() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(null, 0);

        AbstractTable a = new AbstractTable(t1);

        Assert.assertEquals(a.table, t2);
    }

    /** equals：異なる table なら false */
    @Test
    public void testEqualsDifferent() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(t1, Table.changeTeStringToInt("+7776FU"));
        //
        AbstractTable a = new AbstractTable(t1);
        AbstractTable b = new AbstractTable(t2);

        Assert.assertNotEquals(a, b);
    }

    /** equals：null は false */
    @Test
    public void testEqualsInvalid() {
        Table t1 = new Table(null, 0);
        AbstractTable a = new AbstractTable(t1);

        Assert.assertNotEquals(null, a);
    }

    /**
     * ハッシュのイコールがちゃんと動くか？
     */
    @Test
    public void testHashEquals() {
        Table table = new Table(null, 0);
        List<AbstractTable> tableList1 = table.createChild();
        List<AbstractTable> tableList2 = table.createChild();
        Map<AbstractTable,PnDnTable> factory = new HashMap<>();
        for (AbstractTable addTable : tableList1) {
            PnDnTable pnDn = new PnDnTable(addTable.table, 1);
            factory.put(pnDn, pnDn);
        }
        for (AbstractTable addTable : tableList2) {
            PnDnTable pnDnTable = factory.get(addTable);
            Assert.assertNotNull(pnDnTable);
        }
    }
}
