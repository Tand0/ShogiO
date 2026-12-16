package com.github.tand0.shogio.usi;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

/**
 * GameSummary と UsiClock のテスト
 */
public class GameSummaryTest {
    /** shogi-server が送る Game_Summary (後手、持ち時間 1500 秒、秒読み 0) */
    @Test
    public void parseTest() {
        GameSummary s = GameSummary.parse(List.of(
                "Protocol_Version:1.2", "Protocol_Mode:Server", "Format:Shogi 1.0",
                "Name+:tand0shogio", "Name-:Lesserkai", "Your_Turn:-", "Rematch_On_Draw:NO",
                "To_Move:+", "Max_Moves:256",
                "BEGIN Time", "Time_Unit:1sec", "Total_Time:1500", "Byoyomi:0", "Increment:0",
                "Least_Time_Per_Move:0", "END Time",
                "BEGIN Position",
                "P1-KY-KE-GI-KI-OU-KI-GI-KE-KY", "P2 * -HI *  *  *  *  * -KA * ",
                "P3-FU-FU-FU-FU-FU-FU-FU-FU-FU", "P4 *  *  *  *  *  *  *  *  * ",
                "P5 *  *  *  *  *  *  *  *  * ", "P6 *  *  *  *  *  *  *  *  * ",
                "P7+FU+FU+FU+FU+FU+FU+FU+FU+FU", "P8 * +KA *  *  *  *  * +HI * ",
                "P9+KY+KE+GI+KI+OU+KI+GI+KE+KY", "P+", "P-", "+",
                "END Position"));
        Assert.assertFalse(s.isSente());
        Assert.assertEquals(1000, s.timeUnitMs());
        Assert.assertEquals(CsaBoard.hirate().toSfen(), s.board().toSfen());
        UsiClock c = s.newClock();
        Assert.assertEquals(1_500_000, c.remain(true));
        Assert.assertEquals("go btime 1500000 wtime 1499000 byoyomi 0", c.goCommand(false, 1000));
    }

    /** Time_Unit */
    @Test
    public void timeUnitTest() {
        Assert.assertEquals(1000, GameSummary.parseTimeUnit("1sec"));
        Assert.assertEquals(60_000, GameSummary.parseTimeUnit("1min"));
        Assert.assertEquals(100, GameSummary.parseTimeUnit("100msec"));
        Assert.assertEquals(100, GameSummary.parseTimeUnit("0.1sec"));
    }

    /** 使った時間を引き、加算があれば足す。秒読みと加算は go コマンドの形が違う */
    @Test
    public void clockTest() {
        UsiClock c = new UsiClock(10_000, 5_000, 0);
        c.spend(true, 3_000);
        c.spend(false, 12_000);  // 持ち時間を使い切って秒読みに入った
        Assert.assertEquals(7_000, c.remain(true));
        Assert.assertEquals(0, c.remain(false));
        Assert.assertEquals("go btime 6000 wtime 0 byoyomi 4000", c.goCommand(true, 1000));
        //
        UsiClock f = new UsiClock(60_000, 0, 10_000);
        f.spend(true, 5_000);
        Assert.assertEquals(65_000, f.remain(true));
        Assert.assertEquals("go btime 65000 wtime 59000 binc 9000 winc 9000", f.goCommand(false, 1000));
    }

    /** 引数の解析 */
    @Test
    public void bridgeArgsTest() {
        CsaUsiBridge b = new CsaUsiBridge();
        b.parseArgs(new String[] {"port=4000", "option.USI_Hash=512", "option.UseBook=false"});
        Assert.assertEquals(List.of("name USI_Ponder value false", "name USI_Hash value 512",
                "name UseBook value false"), b.usiOptions());
    }

    /** 知らない引数はエラー */
    @Test(expected = IllegalArgumentException.class)
    public void bridgeBadArgTest() {
        new CsaUsiBridge().parseArgs(new String[] {"foo=1"});
    }
}
