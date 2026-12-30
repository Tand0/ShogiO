package com.github.tand0.shogio.litert;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** まとめて推論するモデルが失敗したときに、1 局面ずつ計算し直すことのテスト */
public class BatchFallbackTest {

    /** 1 局面ずつ計算した位置 */
    private final List<Integer> singles = new ArrayList<>();

    /** 1 局面ずつのモデル (位置 / 10 を返す) */
    private final BatchFallback.Inference single = (start, count) -> {
        assertEquals(1, count);
        singles.add(start);
        return new float[] {start / 10f};
    };

    /** 成功したら、そのまま使う (余った枠は捨てる) */
    @Test
    public void successTest() {
        final BatchFallback fallback = new BatchFallback();
        final float[] output = fallback.run((s, c) -> new float[] {0.8f, 0.9f, Float.NaN}, single, 4, 2);
        assertArrayEquals(new float[] {0.8f, 0.9f}, output, 0f);
        assertTrue(singles.isEmpty());
        assertFalse(fallback.failed());
    }

    /** null、例外、足りない結果、NaN のどれでも、失敗した局面だけを計算し直す */
    @Test
    public void failureTest() {
        final List<BatchFallback.Inference> broken = List.of(
                (s, c) -> null,
                (s, c) -> {
                    throw new IllegalStateException("GPU");
                },
                (s, c) -> new float[1]);
        for (BatchFallback.Inference batch : broken) {
            singles.clear();
            final BatchFallback fallback = new BatchFallback();
            assertArrayEquals(new float[] {0.4f, 0.5f}, fallback.run(batch, single, 4, 2), 0f);
            assertEquals(List.of(4, 5), singles);
            assertTrue(fallback.failed());
        }
        singles.clear();
        assertArrayEquals(new float[] {0.8f, 0.5f},
                new BatchFallback().run((s, c) -> new float[] {0.8f, Float.NaN}, single, 4, 2), 0f);
        assertEquals(List.of(5), singles);
    }

    /** 続けて失敗したときだけ、使うのをやめる。両方で失敗した局面は NaN */
    @Test
    public void brokenTest() {
        final BatchFallback fallback = new BatchFallback();
        for (int i = 0; i < BatchFallback.FAILURE_LIMIT * 2; i++) {  // 1 回おきの失敗では、やめない
            fallback.run((i % 2 == 0) ? (s, c) -> null : (s, c) -> new float[c], single, 0, 2);
            assertFalse(fallback.isBroken());
        }
        fallback.reset();
        for (int i = 0; i < BatchFallback.FAILURE_LIMIT; i++) {
            assertFalse(fallback.isBroken());
            assertTrue(Float.isNaN(fallback.run((s, c) -> null, (s, c) -> null, 0, 1)[0]));
        }
        assertTrue(fallback.isBroken());
        fallback.reset();
        assertFalse(fallback.isBroken());
    }
}
