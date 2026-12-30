package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.DatabaseTable;

import org.junit.Assert;
import org.junit.Test;

/** A006DBWrite のテスト */
public class A006DBWriteProgressTest {

    /** 進行度は手数だけで決まり、対局の総手数には依存しない */
    @Test
    public void progressIgnoresGameLengthTest() {
        final long turn = 40;
        // 60 手で終わった対局と 200 手で終わった対局で、同じ手数の局面の教師信号が同じ
        float shortGame = DatabaseTable.getWinLosToRate(
                10, 1, turn, A006DBWrite.toProgressMax(60));
        float longGame = DatabaseTable.getWinLosToRate(
                10, 1, turn, A006DBWrite.toProgressMax(200));
        Assert.assertEquals(shortGame, longGame, 0f);
        //
        // 手数が進むほど平滑化が弱くなる (勝率が 0.5 から離れる)
        float early = DatabaseTable.getWinLosToRate(
                10, 1, 0, A006DBWrite.toProgressMax(100));
        float late = DatabaseTable.getWinLosToRate(
                10, 1, A006DBWrite.PROGRESS_FULL_TURN, A006DBWrite.toProgressMax(100));
        Assert.assertTrue(early + " < " + late, early < late);
    }

    /** 手数が分からない局面 (定跡・悪手 DB: turn=0, max=1) はこれまで通り終盤扱い */
    @Test
    public void unknownTurnKeepsEndGameTest() {
        Assert.assertEquals(1, A006DBWrite.toProgressMax(1));
        Assert.assertEquals(0, A006DBWrite.toProgressMax(0));
        Assert.assertEquals(A006DBWrite.PROGRESS_FULL_TURN, A006DBWrite.toProgressMax(2));
        Assert.assertEquals(
                DatabaseTable.getWinLosToRate(10, 1, 0, 1),
                DatabaseTable.getWinLosToRate(10, 1, 0, A006DBWrite.toProgressMax(1)), 0f);
    }

    /** 学習の重み */
    @Test
    public void sampleWeightTest() {
        Assert.assertEquals(1.0f, A006DBWrite.getSampleWeight(1, 0), 0f);
        Assert.assertEquals(1.0f, A006DBWrite.getSampleWeight(0, 1), 0f);
        float one = A006DBWrite.getSampleWeight(10, 1);
        float many = A006DBWrite.getSampleWeight(1000, 100);
        Assert.assertTrue(one < many);
        Assert.assertEquals(1.0f, many, 0f);
    }
}
