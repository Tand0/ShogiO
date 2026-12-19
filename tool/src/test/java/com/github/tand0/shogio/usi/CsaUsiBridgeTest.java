package com.github.tand0.shogio.usi;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** CsaUsiBridge の評価値の変換のテスト */
public class CsaUsiBridgeTest {

    /** USI の評価値 (エンジンから見た値) を、先手から見た値にする */
    @Test
    public void parseScoreTest() {
        assertEquals(Integer.valueOf(123), CsaUsiBridge.parseScore("info depth 5 score cp 123 nodes 10 pv 7g7f", true));
        assertEquals(Integer.valueOf(-123), CsaUsiBridge.parseScore("info depth 5 score cp 123 pv 3c3d", false));
        assertEquals(Integer.valueOf(45), CsaUsiBridge.parseScore("info score cp -45", false));
        assertEquals(Integer.valueOf(100_000), CsaUsiBridge.parseScore("info score mate 3 pv 7g7f", true));
        assertEquals(Integer.valueOf(100_000), CsaUsiBridge.parseScore("info score mate -3 pv 3c3d", false));
        assertEquals(Integer.valueOf(-100_000), CsaUsiBridge.parseScore("info score mate -", true));
        assertEquals(Integer.valueOf(7), CsaUsiBridge.parseScore("info multipv 1 score cp 7 pv 7g7f", true));
        assertNull(CsaUsiBridge.parseScore("info multipv 2 score cp 5 pv 2g2f", true));
        assertNull(CsaUsiBridge.parseScore("info depth 5 nodes 10", true));
        assertNull(CsaUsiBridge.parseScore("info string score cp 5", true));
        assertNull(CsaUsiBridge.parseScore("id name score cp 5", true));
    }

    /** 評価値は指し手にだけ付ける */
    @Test
    public void addScoreTest() {
        assertEquals("+7776FU,'* 123", CsaUsiBridge.addScore("+7776FU", 123));
        assertEquals("-3334FU,'* -45", CsaUsiBridge.addScore("-3334FU", -45));
        assertEquals("+7776FU", CsaUsiBridge.addScore("+7776FU", null));
        assertEquals("%TORYO", CsaUsiBridge.addScore("%TORYO", -3000));
    }
}
