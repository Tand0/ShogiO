package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** BadMoveResult の Test */
public class BadMoveResultTest {
    /** 全件テストする */
    @Test
    public void testFields() {
        List<AbstractTable> addTableList = new ArrayList<>();
        long win = 10L;
        long los= 5L;
        BadMoveResult b = new BadMoveResult(addTableList, win, los);
        //
        Assert.assertEquals(addTableList, b.tableList());
        Assert.assertEquals(win, b.win());
        Assert.assertEquals(los, b.los());
    }
}
