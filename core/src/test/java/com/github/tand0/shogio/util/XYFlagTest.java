package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** XYFlag の Test */
public class XYFlagTest {

    /** コンストラクタ：x, y が正しく保持される */
    @Test
    public void testConstructor() {
        XYFlag xy = new XYFlag(3, -2);

        Assert.assertEquals(3, xy.x());
        Assert.assertEquals(-2, xy.y(0));   // 手番0ならそのまま
        Assert.assertEquals(2, xy.y(1));    // 手番1なら反転
    }

    /** x(): x がそのまま返る */
    @Test
    public void testX() {
        XYFlag xy = new XYFlag(5, 1);
        Assert.assertEquals(5, xy.x());
    }

    /** y(side): 手番0はそのまま、手番1は反転 */
    @Test
    public void testY() {
        XYFlag xy = new XYFlag(0, 4);

        Assert.assertEquals(4, xy.y(0));   // 先手
        Assert.assertEquals(-4, xy.y(1));  // 後手
    }
}
