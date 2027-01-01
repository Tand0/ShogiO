package com.github.tand0.shogio.linux;

import org.junit.Test;

import static org.junit.Assert.*;

/** {@link TabletSpeed} のテスト */
public class TabletSpeedTest {
    /** 局面の数から、タブレットでかかる時間を決める */
    @Test
    public void millisTest() {
        assertEquals(0, TabletSpeed.millis(0, 0), 0);
        assertEquals(14, TabletSpeed.millis(1, 0), 0);
        assertEquals(14, TabletSpeed.millis(8, 0), 0);
        assertEquals(43, TabletSpeed.millis(9, 0), 0);
        assertEquals(43, TabletSpeed.millis(64, 0), 0);
        assertEquals(57, TabletSpeed.millis(65, 0), 0);
        assertEquals(43 + 4.5, TabletSpeed.millis(64, 1), 0);
        assertEquals(14 + 14, TabletSpeed.millis(0, 15), 0);
    }

    /** 推論が速くても、決めた時間がたつまで待つ */
    @Test
    public void runTest() {
        final long start = System.nanoTime();
        assertEquals("答え", new TabletSpeed().run(64, 0, () -> "答え"));
        assertTrue(System.nanoTime() - start >= 42_000_000L);
    }
}
