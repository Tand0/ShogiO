package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** TeTable の Test */
public class TableInfoTest {

    /** display：LOS の場合は ------- が返る **/
    @Test
    public void displayLosTest() {
        Table table = new Table(null, 0);
        TableInfo tt = new TableInfo(table);
        //
        Assert.assertEquals(Table.WIN_STRING, tt.display(table));
    }

    /** display のテスト */
    @Test
    public void displayNormalTest() {
        Table table = new Table(null, 0);
        TableInfo tt = new TableInfo(table);
        //
        Assert.assertNotNull(tt.display(table));
    }

    /** equals：TeTable 同士で table が同じなら true */
    @Test
    public void equalsTeTableTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(null, 0);

        TableInfo a = new TableInfo(t1);
        TableInfo b = new TableInfo(t2);
        Assert.assertEquals(a, b);
    }

    /** equals：Table と比較しても table が同じなら true */
    @Test
    public void equalsTableTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(null, 0);

        TableInfo a = new TableInfo(t1);

        Assert.assertEquals(a.table, t2);
    }

    /** equals：異なる table なら false */
    @Test
    public void equalsDifferentTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(t1, Table.changeTeStringToInt("+7776FU"));
        //
        TableInfo a = new TableInfo(t1);
        TableInfo b = new TableInfo(t2);

        Assert.assertNotEquals(a, b);
    }

    /** equals：null は false */
    @Test
    public void equalsInvalidTest() {
        Table t1 = new Table(null, 0);
        TableInfo a = new TableInfo(t1);

        Assert.assertNotEquals(null, a);
    }

    /**
     * ハッシュのイコールがちゃんと動くか？
     */
    @Test
    public void hashEqualsTest() {
        Table table = new Table(null, 0);
        List<TableInfo> tableList1 = table.createChild();
        List<TableInfo> tableList2 = table.createChild();
        Map<TableInfo,PnDnInfo> factory = new HashMap<>();
        for (TableInfo addTable : tableList1) {
            PnDnInfo pnDn = new PnDnInfo(addTable.table, 1);
            factory.put(pnDn, pnDn);
        }
        for (TableInfo addTable : tableList2) {
            PnDnInfo pnDnTable = factory.get(addTable);
            Assert.assertNotNull(pnDnTable);
        }
    }
}
