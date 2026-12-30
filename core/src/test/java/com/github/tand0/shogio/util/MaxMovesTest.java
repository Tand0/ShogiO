package com.github.tand0.shogio.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** MaxMoves (最大手数) のテスト */
public class MaxMovesTest {

    /** 読めなければ 320 手とみなす */
    @Test
    public void parseTest() {
        assertEquals(256, MaxMoves.parse(" 256"));
        for (String value : new String[] {null, "", "abc", "0", "-1", "99999999999"}) {
            assertEquals(320, MaxMoves.parse(value));
        }
    }

    /** 手数の見込みは、短い対局でだけ最大手数に合わせて減る */
    @Test
    public void expectedTest() {
        assertEquals(160, MaxMoves.myMoves(320));
        assertEquals(128, MaxMoves.myMoves(256));
        assertEquals(45, MaxMoves.expectedMyMoves(256));
        assertEquals(45, MaxMoves.expectedMyMoves(320));
        assertEquals(30, MaxMoves.expectedMyMoves(60));
        assertEquals(120, MaxMoves.fullProgress(256));
        assertEquals(120, MaxMoves.fullProgress(320));
        assertEquals(100, MaxMoves.fullProgress(100));
    }
}
