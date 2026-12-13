package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Test;

/**
 * A000All の開始位置の指定のテスト
 */
public class A000AllTest {
    /** 引数が無ければ最初 (A001) から */
    @Test
    public void startFromFirstTest() {
        Assert.assertEquals(0, A000All.startIndex(null));
        Assert.assertEquals(0, A000All.startIndex(new String[0]));
        Assert.assertEquals(0, A000All.startIndex(new String[]{" "}));
    }

    /** 短い名前でも、クラス名でも、大文字小文字が違っても指定できる */
    @Test
    public void startFromNameTest() {
        Assert.assertEquals(2, A000All.startIndex(new String[]{"A003"}));
        Assert.assertEquals(2, A000All.startIndex(new String[]{"A003DBDivide"}));
        Assert.assertEquals(2, A000All.startIndex(new String[]{"a003"}));
        Assert.assertEquals(5, A000All.startIndex(new String[]{"A006"}));
    }

    /** 無い名前はエラーにする (間違って最初からやり直さないため) */
    @Test(expected = IllegalArgumentException.class)
    public void unknownNameTest() {
        A000All.startIndex(new String[]{"A009"});
    }
}
