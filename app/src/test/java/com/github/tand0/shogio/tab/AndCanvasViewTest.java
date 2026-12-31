package com.github.tand0.shogio.tab;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** 局面情報の view (AndCanvasView) のテスト */
public class AndCanvasViewTest {

    /** 駒台は 2 列のどちらに触っても選べる。歩から飛車までの 7 段だけが対象 */
    @Test
    public void toHandXTest() {
        for (int y = -1; y < 9; y++) {
            // 先手の駒台は y が 2 (歩) から 8 (飛車)
            final boolean sente = (2 <= y);
            assertEquals("先手 y=" + y, sente ? -2 : -3, AndCanvasView.toHandX(-3, y));
            // 後手の駒台は y が 0 (歩) から 6 (飛車)。y が 8 は駒台ではないので、変えない
            final boolean gote = (0 <= y) && (y <= 6);
            assertEquals("後手 y=" + y, gote ? 10 : 9, AndCanvasView.toHandX(9, y));
        }
    }

    /** 盤の中、段の数字、駒台の外側の列は変えない */
    @Test
    public void toHandXKeepTest() {
        for (int y = -1; y < 9; y++) {
            for (int x = -2; x < 9; x++) {
                assertEquals(x, AndCanvasView.toHandX(x, y));
            }
            assertEquals(10, AndCanvasView.toHandX(10, y));
            assertEquals(-4, AndCanvasView.toHandX(-4, y));
        }
    }

    /** 盤のマスは x も y も 0 から 8。盤の外の余白や駒台は、マスとして扱わない */
    @Test
    public void isOnBoardTest() {
        for (int y = -2; y <= 20; y++) {
            for (int x = -60; x <= 12; x++) {
                final boolean on = (0 <= x) && (x <= 8) && (0 <= y) && (y <= 8);
                assertEquals("x=" + x + " y=" + y, on, AndCanvasView.isOnBoard(x, y));
            }
        }
        // 盤の右の余白 (x が -4、y が 7)。前は 7 段目の別のマスの駒を選んでいた
        assertFalse(AndCanvasView.isOnBoard(-4f, 7f));
        // 右の余白の一番上の段。前は範囲外の番号になって例外が出た
        assertFalse(AndCanvasView.isOnBoard(-4f, 0f));
        assertFalse("選んでいない", AndCanvasView.isOnBoard(-200f, -200f));
    }

    /** 盤の右のグラフ: 上の段は前後のボタン、その下は上から下に並んだ手 */
    @Test
    public void touchGraphRightTest() {
        // マスの大きさ 10、盤の幅 140、グラフは x が 140 から 180、手の数 90
        assertEquals("盤の中", -1, touch(139f, 50f, false, 5));
        assertEquals("前に戻る", 4, touch(141f, 5f, false, 5));
        assertEquals("次に進む", 6, touch(175f, 5f, false, 5));
        assertEquals("最初より前には戻らない", 0, touch(141f, 5f, false, 0));
        assertEquals("最後より先には進まない", 89, touch(175f, 5f, false, 89));
        assertEquals("最初の手", 0, touch(150f, 10f, false, 5));
        assertEquals("真ん中の手", 45, touch(150f, 55.5f, false, 5));
        assertEquals("最後の手", 89, touch(150f, 99.9f, false, 5));
    }

    /** 盤の下のグラフ: 上の段は前後のボタン、その下は左から右に並んだ手 */
    @Test
    public void touchGraphBelowTest() {
        // マスの大きさ 10、盤の高さ 100、グラフは y が 100 から 200、手の数 90
        assertEquals("盤の中", -1, touch(70f, 99f, true, 5));
        assertEquals("前に戻る", 4, touch(60f, 105f, true, 5));
        assertEquals("次に進む", 6, touch(80f, 105f, true, 5));
        assertEquals("最初より前には戻らない", 0, touch(60f, 105f, true, 0));
        assertEquals("最後より先には進まない", 89, touch(80f, 105f, true, 89));
        assertEquals("最初の手", 0, touch(0f, 150f, true, 5));
        assertEquals("真ん中の手", 45, touch(70.5f, 111f, true, 5));
        assertEquals("最後の手", 89, touch(139.9f, 199f, true, 5));
    }

    /** グラフに触る (マスの大きさ 10、手の数 90) */
    private static int touch(float x, float y, boolean below, int now) {
        return AndCanvasView.touchGraph(x, y, below ? 140f : 180f, below ? 200f : 100f, 10f, below, now, 90);
    }
}
