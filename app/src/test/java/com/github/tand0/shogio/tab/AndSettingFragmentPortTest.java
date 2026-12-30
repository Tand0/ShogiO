package com.github.tand0.shogio.tab;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 将棋サーバの IP port の入力の検査のテスト
 */
public class AndSettingFragmentPortTest {

    /** 使える番号 (1 ～ 65534) はそのまま、空なら 4081 になること */
    @Test
    public void okTest() {
        assertEquals(1, AndSettingFragment.parsePort("1"));
        assertEquals(4081, AndSettingFragment.parsePort(" 4081 "));
        assertEquals(65534, AndSettingFragment.parsePort("65534"));
        assertEquals(4081, AndSettingFragment.parsePort(""));
        assertEquals(4081, AndSettingFragment.parsePort(" "));
    }

    /** 範囲外の番号や、int に入らない大きな数、数でない文字は -1 になること */
    @Test
    public void ngTest() {
        for (String text : new String[]{"0", "-1", "65535", "70000", "99999999999", "abc", "40 81"}) {
            assertEquals(text, -1, AndSettingFragment.parsePort(text));
        }
    }
}
