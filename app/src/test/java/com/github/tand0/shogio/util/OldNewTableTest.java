package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** OldNewTable のテスト */
public class OldNewTableTest {
    /** コンストラクタとアクセサのテスト */
    @Test
    public void testConstructor() {
        Table oldTable = new Table(null, 0);
        Table newTable = new Table(oldTable, Table.changeTeStringToInt("+7776FU"));
        OldNewTable t = new OldNewTable(oldTable, newTable);
        Assert.assertSame(oldTable, t.oldTable());
        Assert.assertSame(newTable, t.newTable());
        Assert.assertEquals(t, new OldNewTable(oldTable, newTable));
        Assert.assertEquals(t.hashCode(), new OldNewTable(oldTable, newTable).hashCode());
        Assert.assertNotEquals(t, new OldNewTable(newTable, oldTable));
        //
        OldNewTable empty = new OldNewTable(null, null);
        Assert.assertNull(empty.oldTable());
        Assert.assertNull(empty.newTable());
    }
}
