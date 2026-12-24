package com.github.tand0.shogio.tool;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.*;

/** SearchBias の JUnit4 テスト */
public class SearchBiasTest {
    /** 進行度の総手数 */
    private static final long MAX = A005DBWrite.PROGRESS_FULL_TURN;

    /** 補正した探索値の重み付き平均が、勝敗から作った勝率の平均と同じになる */
    @Test
    public void meanMatchesTest() {
        final int n = 5000;
        final SearchBias bias = new SearchBias();
        final Random random = new Random(1);
        final float[] search = new float[n];
        final float[] weight = new float[n];
        double result = 0;
        double sum = 0;
        for (int i = 0; i < n; i++) {
            final float r = 0.1f + 0.8f * random.nextFloat();
            search[i] = r + 0.05f;  // 探索値だけ高い
            weight[i] = 0.1f + 0.9f * random.nextFloat();
            bias.add(r, search[i], weight[i], 5, MAX);
            result += weight[i] * r;
            sum += weight[i];
        }
        double corrected = 0;
        for (int i = 0; i < n; i++) {
            corrected += weight[i] * bias.correct(search[i], 5, MAX);
        }
        assertTrue(0 < bias.shift(SearchBias.bin(5, MAX)));
        assertEquals(result / sum, corrected / sum, 1e-4);
    }

    /** 区間ごとに違う補正量を使い、局面が足りない区間は全体の補正量を使う */
    @Test
    public void binsTest() {
        final SearchBias bias = new SearchBias();
        for (int i = 0; i < SearchBias.MIN_COUNT; i++) {
            bias.add(0.5f, 0.6f, 1.0f, 0, MAX);     // 序盤: 高すぎる
            bias.add(0.5f, 0.5f, 1.0f, MAX, MAX);   // 終盤: 偏りなし
        }
        assertEquals(0.5f, bias.correct(0.6f, 0, MAX), 1e-4f);
        assertEquals(0.5f, bias.correct(0.5f, MAX, MAX), 1e-6f);
        final float middle = bias.correct(0.6f, MAX / 2, MAX);  // 局面が無い区間
        assertTrue("middle=" + middle, (0.5f < middle) && (middle < 0.6f));
    }

    /** 0.0 と 1.0 は動かず、順番も変わらない */
    @Test
    public void keepEndsAndOrderTest() {
        final SearchBias bias = new SearchBias();
        for (int i = 0; i < SearchBias.MIN_COUNT; i++) {
            bias.add(0.0f, 0.9f, 1.0f, 0, MAX);     // 補正量は上限で止まる
        }
        assertEquals(SearchBias.MAX_SHIFT, bias.shift(0), 0.0);
        assertEquals(0.0f, bias.correct(0.0f, 0, MAX), 0f);
        assertEquals(1.0f, bias.correct(1.0f, 0, MAX), 0f);
        float last = -1f;
        for (int i = 0; i <= 100; i++) {
            final float now = bias.correct(i / 100f, 0, MAX);
            assertTrue(last < now);
            last = now;
        }
    }

    /** 局面が少ないときと、clear() の後は補正しない */
    @Test
    public void noCorrectionTest() {
        final SearchBias bias = new SearchBias();
        bias.add(0.2f, 0.8f, 1.0f, 0, MAX);
        assertEquals(0.8f, bias.correct(0.8f, 0, MAX), 1e-6f);
        for (int i = 0; i < SearchBias.MIN_COUNT; i++) {
            bias.add(0.2f, 0.8f, 1.0f, 0, MAX);
        }
        assertTrue(bias.correct(0.8f, 0, MAX) < 0.8f);
        bias.clear();
        assertEquals(0.8f, bias.correct(0.8f, 0, MAX), 1e-6f);
    }

    /** 進行度の区間 */
    @Test
    public void binTest() {
        assertEquals(0, SearchBias.bin(0, MAX));
        assertEquals(SearchBias.BINS - 1, SearchBias.bin(MAX * 2, MAX));
        assertEquals(SearchBias.BINS - 1, SearchBias.bin(0, A005DBWrite.toProgressMax(1)));  // 手数が分からない局面
    }
}
