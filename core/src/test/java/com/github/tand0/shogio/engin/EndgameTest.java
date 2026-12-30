package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 終盤の判定 (Endgame) のテスト。
 * <p>
 * しきい値は、やねうら王との対局 8 局 (2026-12-22、ShogiO の 0 勝 8 敗) の全局面で決めた。
 * 終局まで 30 手以内の局面の 82% を終盤とし、終局まで 50 手以上ある局面で終盤とするのは 1% だった
 * (玉の周りの利き 2～4 マス、持ち駒 2～4 枚などを組み合わせて比べ、取りこぼしと空振りの釣り合いが一番良いもの)。
 * </p>
 */
public class EndgameTest {

    /** しきい値の判断を、利きのあるマスの数 (0 ～ 8) と持ち駒の数の全部の組で確かめる */
    @Test
    public void isDangerousAllTest() {
        for (int danger = 0; danger <= 8; danger++) {
            for (int hand = 0; hand <= 20; hand++) {
                final boolean expected = (3 <= danger) || (3 <= hand) || ((1 <= danger) && (2 <= hand));
                assertEquals("danger=" + danger + " hand=" + hand, expected, Endgame.isDangerous(danger, hand));
            }
        }
    }

    /**
     * CSA の盤面から局面を作る (sfen と違い、盤に無い駒は誰の持ち駒にもならない)
     * @param rows 1 段目から 9 段目
     * @param hands 持ち駒の行 (例: "P+00KI00GI")。無ければ空
     * @return 先手の手番の局面
     * @throws IOException 例外
     */
    private static Table csa(String[] rows, String... hands) throws IOException {
        final StringBuilder sb = new StringBuilder("V2.2\n");
        for (int i = 0; i < 9; i++) {
            sb.append('P').append(i + 1).append(rows[i]).append('\n');
        }
        for (String h : hands) {
            sb.append(h).append('\n');
        }
        sb.append("+\n");
        final List<DatabaseTable> list = new ArrayList<>();
        try (InputStream in = new ByteArrayInputStream(sb.toString().getBytes(StandardCharsets.UTF_8))) {
            assertTrue(TableDefine.runFile("endgame.csa", in, list, false, 0));
        }
        return list.getLast().table;
    }

    /** 空の段 */
    private static final String E = " *  *  *  *  *  *  *  *  * ";

    /**
     * 後手玉 5一、先手玉 5九 と、5三 に置く駒だけの盤
     * @param at53 5三 に置く駒 (例: "+TO")。無ければ " * "
     * @return 1 段目から 9 段目
     */
    private static String[] board(String at53) {
        return new String[] {
                " *  *  *  * -OU *  *  *  * ", E, " *  *  *  * " + at53 + " *  *  *  * ",
                E, E, E, E, E, " *  *  *  * +OU *  *  *  * "};
    }

    /** 平手の初期局面は終盤ではない */
    @Test
    public void openingTest() {
        final Table t = new Table(null, 0);
        assertFalse(Endgame.isEndgame(t));
        assertEquals(0, Endgame.kingDanger(t, 0));
        assertEquals(0, Endgame.kingDanger(t, 1));
        assertEquals(0, Endgame.handPieces(t, 0));
    }

    /** 角を交換した序盤 (持ち駒の角が 1 枚ずつ) は、まだ終盤ではない */
    @Test
    public void bishopExchangeTest() {
        final Table t = EngineTestUtil.play("+7776FU", "-3334FU", "+8822UM", "-3122GI");
        assertEquals(1, Endgame.handPieces(t, 0));
        assertEquals(1, Endgame.handPieces(t, 1));
        assertFalse(Endgame.isEndgame(t));
    }

    /** しきい値: 玉の周りの利き、相手の持ち駒 (歩以外)、その組み合わせのどれかで危ない */
    @Test
    public void thresholdTest() {
        assertFalse(Endgame.isDangerous(0, 0));
        assertFalse(Endgame.isDangerous(Endgame.DANGER_SQUARES - 1, 0));
        assertTrue(Endgame.isDangerous(Endgame.DANGER_SQUARES, 0));
        assertFalse(Endgame.isDangerous(0, Endgame.ENEMY_HAND - 1));
        assertTrue(Endgame.isDangerous(0, Endgame.ENEMY_HAND));
        assertFalse("利き 1 マス、持ち駒 1 枚", Endgame.isDangerous(1, Endgame.ENEMY_HAND_WITH_DANGER - 1));
        assertTrue("利き 1 マス、持ち駒 2 枚", Endgame.isDangerous(1, Endgame.ENEMY_HAND_WITH_DANGER));
    }

    /** 持ち駒の歩は数えない (盤に無い駒は後手の持ち駒になるので、先手の持ち駒だけを見る) */
    @Test
    public void handPiecesTest() throws IOException {
        assertEquals(0, Endgame.handPieces(csa(board(" * "), "P+00FU00FU00FU00FU00FU"), 0));
        assertEquals(3, Endgame.handPieces(csa(board(" * "), "P+00KI00GI00KE00FU"), 0));
        assertTrue("先手の持ち駒が 3 枚なら、後手玉が危ない", Endgame.isEndgame(csa(board(" * "), "P+00KI00GI00KE")));
    }

    /** 玉の周りの利きを数える */
    @Test
    public void kingDangerTest() throws IOException {
        assertEquals(0, Endgame.kingDanger(csa(board(" * ")), 1));
        // 先手の歩 5三 は 5二 にだけ利く
        assertEquals(1, Endgame.kingDanger(csa(board("+FU")), 1));
        // 先手の と金 5三 は、後手玉 5一 の周りの 4二・5二・6二 に利く
        assertEquals(3, Endgame.kingDanger(csa(board("+TO")), 1));
    }

    /** 盤の端の玉は、盤の外を数えない */
    @Test
    public void cornerTest() throws IOException {
        // 後手玉 1一 の周りは 3 マスだけ。先手の龍 1三 は 1二・2二 に利く (2一 には利かない)
        final Table t = csa(new String[] {
                " *  *  *  *  *  *  *  * -OU", E, " *  *  *  *  *  *  *  * +RY",
                E, E, E, E, E, " *  *  *  * +OU *  *  *  * "});
        assertEquals(2, Endgame.kingDanger(t, 1));
    }

    /** 詰将棋の局面 (詰み確認係のテストで使う局面) は終盤 */
    @Test
    public void tsumeTest() throws Exception {
        assertTrue(Endgame.isEndgame(EngineTestUtil.loadCsa("mate_engine", "test_07_tume.csa")));
    }
}
