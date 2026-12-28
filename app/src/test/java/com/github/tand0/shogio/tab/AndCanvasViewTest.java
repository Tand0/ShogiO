package com.github.tand0.shogio.tab;

import static org.junit.Assert.assertEquals;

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
            // 後手の駒台は y が 0 (歩) から 6 (飛車)。y が 8 は表示モードの切り替えなので、変えない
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
}
