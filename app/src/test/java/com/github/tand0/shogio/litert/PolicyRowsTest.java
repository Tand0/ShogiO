package com.github.tand0.shogio.litert;

import com.github.tand0.shogio.util.MoveLabel;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Policy のモデルの出力を局面ごとに分けることのテスト */
public class PolicyRowsTest {

    /** 局面ごとに分け、余った枠は捨てる。勝率と Policy のどちらが先でもよい */
    @Test
    public void splitTest() {
        final float[] policy = new float[MoveLabel.SIZE * 3];
        policy[5] = 1f;
        policy[MoveLabel.SIZE + 7] = 2f;
        policy[MoveLabel.SIZE * 2] = Float.NaN;  // 使わない枠
        final float[] value = {0.2f, 0.7f, Float.NaN};
        for (List<float[]> outputs : List.of(List.of(value, policy), List.of(policy, value))) {
            final PolicyRows.Row[] rows = new PolicyRows().split(outputs, 2, 3);
            assertEquals(2, rows.length);
            assertEquals(MoveLabel.SIZE, rows[0].policy().length);
            assertEquals(1f, rows[0].policy()[5], 0f);
            assertEquals(2f, rows[1].policy()[7], 0f);
            assertEquals(0.2f, rows[0].value(), 0f);
            assertEquals(0.7f, rows[1].value(), 0f);
        }
    }

    /** 失敗 (null、勝率か Policy が無い、NaN) は全部 null。続けて 3 回で使うのをやめ、成功すると数え直す */
    @Test
    public void brokenTest() {
        final PolicyRows policy = new PolicyRows();
        final float[] nan = new float[MoveLabel.SIZE * 2];
        nan[MoveLabel.SIZE + 1] = Float.NaN;
        final PolicyRows.Row[] none = new PolicyRows.Row[2];
        assertArrayEquals(none, policy.split(null, 2, 2));
        assertArrayEquals("Policy だけ", none, policy.split(List.of(new float[MoveLabel.SIZE * 2]), 2, 2));
        assertFalse(policy.isBroken());
        assertNotNull(policy.split(List.of(new float[1], new float[MoveLabel.SIZE]), 1, 1)[0]);
        assertArrayEquals(none, policy.split(List.of(new float[2], nan), 2, 2));
        assertArrayEquals("勝率が NaN", none,
                policy.split(List.of(new float[]{0.5f, Float.NaN}, new float[MoveLabel.SIZE * 2]), 2, 2));
        assertFalse(policy.isBroken());
        policy.split(null, 1, 1);
        assertTrue(policy.isBroken());
        policy.reset();
        assertFalse(policy.isBroken());
    }
}
