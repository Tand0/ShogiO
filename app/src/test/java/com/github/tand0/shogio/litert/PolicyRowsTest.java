package com.github.tand0.shogio.litert;

import com.github.tand0.shogio.util.MoveLabel;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Policy のモデルの出力を局面ごとに分けることのテスト */
public class PolicyRowsTest {

    /** 局面ごとに分け、余った枠は捨てる */
    @Test
    public void splitTest() {
        final float[] output = new float[MoveLabel.SIZE * 3];
        output[5] = 1f;
        output[MoveLabel.SIZE + 7] = 2f;
        output[MoveLabel.SIZE * 2] = Float.NaN;  // 使わない枠
        final float[][] rows = new PolicyRows().split(output, 2);
        assertEquals(2, rows.length);
        assertEquals(MoveLabel.SIZE, rows[0].length);
        assertEquals(1f, rows[0][5], 0f);
        assertEquals(2f, rows[1][7], 0f);
    }

    /** 失敗 (null、足りない、NaN) は全部 null。続けて 3 回で使うのをやめ、成功すると数え直す */
    @Test
    public void brokenTest() {
        final PolicyRows policy = new PolicyRows();
        final float[] nan = new float[MoveLabel.SIZE * 2];
        nan[MoveLabel.SIZE + 1] = Float.NaN;
        assertArrayEquals(new float[2][], policy.split(null, 2));
        assertArrayEquals(new float[2][], policy.split(new float[MoveLabel.SIZE], 2));
        assertFalse(policy.isBroken());
        policy.split(new float[MoveLabel.SIZE], 1);
        assertArrayEquals(new float[2][], policy.split(nan, 2));
        assertFalse(policy.isBroken());
        policy.split(null, 1);
        policy.split(null, 1);
        assertTrue(policy.isBroken());
        policy.reset();
        assertFalse(policy.isBroken());
    }
}
