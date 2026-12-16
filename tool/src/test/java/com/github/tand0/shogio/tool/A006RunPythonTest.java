package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/**
 * A006RunPython の、学習率を WSL に渡す環境変数のテスト
 */
public class A006RunPythonTest {
    /** 学習率を入れ、WSLENV に名前を足す (前からある名前は残し、同じ名前は 2 回足さない) */
    @Test
    public void setLearningRateTest() {
        Map<String, String> env = new HashMap<>();
        A006RunPython.setLearningRate(env, "1e-4");
        Assert.assertEquals("1e-4", env.get(A006RunPython.LEARNING_RATE_ENV));
        Assert.assertEquals(A006RunPython.LEARNING_RATE_ENV, env.get("WSLENV"));
        //
        env.put("WSLENV", "USERPROFILE/p");
        A006RunPython.setLearningRate(env, "3e-4");
        Assert.assertEquals("USERPROFILE/p:" + A006RunPython.LEARNING_RATE_ENV, env.get("WSLENV"));
        A006RunPython.setLearningRate(env, "3e-4");
        Assert.assertEquals("USERPROFILE/p:" + A006RunPython.LEARNING_RATE_ENV, env.get("WSLENV"));
    }
}
