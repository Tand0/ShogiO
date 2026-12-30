package com.github.tand0.shogio;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** MemoryWatcher (メモリ不足を知らせる時期) のテスト */
public class MemoryWatcherTest {

    /** 足りなくなったらすぐに知らせ、続いている間は間を空けて知らせること。戻ってからまた足りなくなったら、すぐに知らせること */
    @Test
    public void checkTest() {
        final MemoryWatcher w = new MemoryWatcher();
        assertFalse(w.check(false, 0));
        assertTrue(w.check(true, 2_000));
        assertFalse(w.check(true, 4_000));
        assertFalse(w.check(true, 2_000 + MemoryWatcher.REPEAT_MS - 1));
        assertTrue(w.check(true, 2_000 + MemoryWatcher.REPEAT_MS));
        assertFalse(w.check(false, 40_000));
        assertTrue(w.check(true, 42_000));
    }
}
