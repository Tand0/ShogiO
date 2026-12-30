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
        Assert.assertEquals(6, A000All.startIndex(new String[]{"A007"}));
        Assert.assertEquals(7, A000All.startIndex(new String[]{"A008"}));
        Assert.assertEquals(8, A000All.startIndex(new String[]{"A009RunPolicy"}));
        Assert.assertEquals(3, A000All.startIndex(new String[]{"A004"}));
        Assert.assertEquals(4, A000All.startIndex(new String[]{"A005"}));
        Assert.assertEquals(5, A000All.startIndex(new String[]{"A006"}));
    }

    /** 各処理には、開始位置の名前を除いた引数を渡す */
    @Test
    public void stepArgsTest() {
        Assert.assertArrayEquals(new String[0], A000All.stepArgs(null));
        Assert.assertArrayEquals(new String[0], A000All.stepArgs(new String[0]));
        Assert.assertArrayEquals(new String[0], A000All.stepArgs(new String[]{"A004"}));
        Assert.assertArrayEquals(new String[]{"limit=10", "depth=2"},
                A000All.stepArgs(new String[]{"A004", "limit=10", "depth=2"}));
    }

    /** 無い名前はエラーにする (間違って最初からやり直さないため) */
    @Test(expected = IllegalArgumentException.class)
    public void unknownNameTest() {
        A000All.startIndex(new String[]{"A010"});
    }
}
