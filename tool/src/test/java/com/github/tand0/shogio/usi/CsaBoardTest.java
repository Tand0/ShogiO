package com.github.tand0.shogio.usi;

import com.github.tand0.shogio.util.Table;

import org.junit.Assert;
import org.junit.Test;

/**
 * CsaBoard (CSA と USI の指し手の変換、SFEN) のテスト
 */
public class CsaBoardTest {
    /** 前に Main (先手) と Lesserkai (後手) が指した対局 (86 手。成り、駒取り、打つ手を含む) */
    private static final String[] GAME = {
            "+2726FU", "-8384FU", "+2625FU", "-8485FU", "+7776FU", "-4132KI", "+8877KA", "-3334FU",
            "+7988GI", "-2277UM", "+8877GI", "-3122GI", "+1716FU", "-2233GI", "+1615FU", "-5142OU",
            "+6978KI", "-7172GI", "+3948GI", "-4231OU", "+4746FU", "-3122OU", "+3736FU", "-6364FU",
            "+2937KE", "-4344FU", "+4645FU", "-0054KA", "+4544FU", "-5436KA", "+0058KA", "-3663KA",
            "+4847GI", "-6152KI", "+2524FU", "-2324FU", "+5968OU", "-2223OU", "+0025FU", "-2425FU",
            "+3725KE", "-3322GI", "+2513NK", "-2313OU", "+1514FU", "-1312OU", "+1413TO", "-2113KE",
            "+1913NY", "-1213OU", "+0014FU", "-1314OU", "+4746GI", "-1415OU", "+0016FU", "-1516OU",
            "+5825KA", "-1617OU", "+0029KE", "-1728OU", "+2534KA", "-0047HI", "+4938KI", "-2838OU",
            "+3456KA", "-0028FU", "+4443TO", "-3243KI", "+0012FU", "-2829TO", "+1211TO", "-2211GI",
            "+0083KY", "-7283GI", "+5647KA", "-3847OU", "+0049HI", "-0048FU", "+4948HI", "-4748OU",
            "+0019FU", "-0069KI", "+6869OU", "-0049HI", "+6968OU", "-4959RY"
    };

    /** bestmove を CSA の行にする (指し手、投了、勝ち宣言、引き分け宣言) */
    @Test
    public void bestMoveTest() {
        CsaBoard b = CsaBoard.hirate();
        Assert.assertEquals("+7776FU", CsaUsiBridge.bestMoveToCsa("bestmove 7g7f ponder 3c3d", b));
        Assert.assertEquals("%TORYO", CsaUsiBridge.bestMoveToCsa("bestmove resign", b));
        Assert.assertEquals("%KACHI", CsaUsiBridge.bestMoveToCsa("bestmove win", b));
        Assert.assertEquals("%HIKIWAKE", CsaUsiBridge.bestMoveToCsa("bestmove draw", b));
    }

    /** 平手の SFEN */
    @Test
    public void hirateSfenTest() {
        Assert.assertEquals("lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1",
                CsaBoard.hirate().toSfen());
    }

    /** 指し手の変換: 普通の手、成る手、打つ手、成っている駒を動かす手 */
    @Test
    public void moveTest() {
        CsaBoard b = CsaBoard.hirate();
        Assert.assertEquals("7g7f", b.toUsiMove("+7776FU"));
        Assert.assertEquals("+7776FU", b.toCsaMove("7g7f"));
        b.apply("+7776FU");
        b.apply("-3334FU");
        Assert.assertEquals("8h2b+", b.toUsiMove("+8822UM"));
        Assert.assertEquals("+8822UM", b.toCsaMove("8h2b+"));
        b.apply("+8822UM");
        Assert.assertEquals("3a2b", b.toUsiMove("-3122GI"));
        Assert.assertEquals("-3122GI", b.toCsaMove("3a2b"));
        b.apply("-3122GI");
        Assert.assertEquals("lnsgkg1nl/1r5s1/pppppp1pp/6p2/9/2P6/PP1PPPPPP/7R1/LNSGKGSNL b Bb 1", b.toSfen());
        Assert.assertEquals("B*4e", b.toUsiMove("+0045KA"));
        Assert.assertEquals("+0045KA", b.toCsaMove("B*4e"));
        b.apply("+0045KA");
        Assert.assertEquals("lnsgkg1nl/1r5s1/pppppp1pp/6p2/5B3/2P6/PP1PPPPPP/7R1/LNSGKGSNL w b 1", b.toSfen());
    }

    /** 対局を最後まで: CSA → USI → CSA で元に戻り、最後の局面は core で指した局面と同じ */
    @Test
    public void replayGameTest() {
        Assert.assertEquals(86, GAME.length);
        CsaBoard b = CsaBoard.hirate();
        Table t = new Table(null, 0);
        for (String move : GAME) {
            String usi = b.toUsiMove(move);
            Assert.assertEquals(move, b.toCsaMove(usi));
            b.apply(move);
            t = new Table(t, Table.changeTeStringToInt(move));
        }
        Table fromSfen = new Table("sfen " + b.toSfen());
        Assert.assertTrue(b.toSfen(), fromSfen.equalsTableOnly(t));
        Assert.assertEquals(t.getSide(), fromSfen.getSide());
    }

    /** Game_Summary の局面の行 (段、持ち駒、手番、それまでの指し手) */
    @Test
    public void readPositionTest() {
        CsaBoard b = new CsaBoard();
        for (String line : new String[] {
                "P1-KY-KE-GI-KI-OU-KI-GI-KE-KY", "P2 * -HI *  *  *  *  * -KA * ",
                "P3-FU-FU-FU-FU-FU-FU-FU-FU-FU", "P4 *  *  *  *  *  *  *  *  * ",
                "P5 *  *  *  *  *  *  *  *  * ", "P6 *  *  *  *  *  *  *  *  * ",
                "P7+FU+FU+FU+FU+FU+FU+FU+FU+FU", "P8 * +KA *  *  *  *  * +HI * ",
                "P9+KY+KE+GI+KI+OU+KI+GI+KE+KY", "P+", "P-", "+", "+2726FU,T12"}) {
            b.readPositionLine(line);
        }
        Assert.assertEquals("lnsgkgsnl/1r5b1/ppppppppp/9/9/7P1/PPPPPPP1P/1B5R1/LNSGKGSNL w - 1", b.toSfen());
        //
        CsaBoard pi = new CsaBoard();
        pi.readPositionLine("PI82HI22KA");  // 二枚落ち (後手の飛車と角を落とす)
        pi.readPositionLine("P-00FU");
        pi.readPositionLine("-");
        Assert.assertEquals("lnsgkgsnl/9/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL w p 1", pi.toSfen());
    }

    /** 指し手の行かの判定 */
    @Test
    public void isMoveLineTest() {
        Assert.assertTrue(CsaBoard.isMoveLine("+7776FU"));
        Assert.assertTrue(CsaBoard.isMoveLine("-3334FU,T12"));
        Assert.assertFalse(CsaBoard.isMoveLine("%TORYO"));
        Assert.assertFalse(CsaBoard.isMoveLine("#WIN"));
        Assert.assertFalse(CsaBoard.isMoveLine("+"));
    }

    /** 分からない USI の指し手はエラー */
    @Test(expected = IllegalArgumentException.class)
    public void badUsiMoveTest() {
        CsaBoard.hirate().toCsaMove("5e5d");  // 駒が無い
    }
}
