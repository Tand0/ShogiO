package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

/** 千日手の判定と、探索、定跡、詰みのエンジンが千日手を避けることのテスト */
public class RepetitionTest {

    /** 飛車を往復させる手順 (王手ではない) */
    private static final String[] SHUFFLE = {"+2858HI", "-8252HI", "+5828HI", "-5282HI"};

    /** 先手が王手をかけ続ける手順 */
    private static final String[] CHECK = {"-5141OU", "+5949HI", "-4151OU", "+4959HI"};

    /** CHECK を始める局面 (後手番で、王手がかかっている) */
    private static final String CHECK_SFEN = "sfen 4k4/9/9/9/9/9/9/9/K3R4 w - 1";

    /** 手順を繰り返した対局を作る
     * @param root 始めの局面
     * @param cycle 繰り返す手順
     * @param moves 手数
     * @return 対局の始めからの局面
     */
    private static List<AbstractTable> play(Table root, String[] cycle, int moves) {
        final List<AbstractTable> list = new ArrayList<>(List.of(new AbstractTable(root)));
        for (int i = 0; i < moves; i++) {
            list.add(new AbstractTable(move(list.getLast().table, cycle[i % cycle.length])));
        }
        return list;
    }

    /** 1 手進める
     * @param table 局面
     * @param te 手
     * @return 指した後の局面
     */
    private static Table move(Table table, String te) {
        return new Table(table, Table.changeTeStringToInt(te));
    }

    /** 判定する
     * @param line 対局
     * @return 判定の結果
     */
    private static Repetition.Result judge(List<AbstractTable> line) {
        return Repetition.judge(Repetition.tables(line));
    }

    /** 4 回目で千日手になり、連続王手なら王手をかけた側の負けになること */
    @Test
    public void judgeTest() {
        final Table start = new Table(null, 0);
        assertEquals(Repetition.Result.NONE, judge(play(start, SHUFFLE, 11)));
        assertEquals(Repetition.Result.DRAW, judge(play(start, SHUFFLE, 12)));
        assertEquals(Repetition.Result.NONE, judge(play(new Table(CHECK_SFEN), CHECK, 11)));
        assertEquals(Repetition.Result.GOTE_WIN, judge(play(new Table(CHECK_SFEN), CHECK, 12)));
        // 途中に王手でない手があれば、引き分け
        final List<AbstractTable> line = play(new Table(CHECK_SFEN), CHECK, 8);
        for (String te : new String[] {"-5141OU", "+5958HI", "-4151OU", "+5859HI"}) {
            line.add(new AbstractTable(move(line.getLast().table, te)));
        }
        assertEquals(Repetition.Result.DRAW, judge(line));
    }

    /** 探索する
     * @param history 対局
     * @param liked 手番側にとても良いと評価する局面
     * @param other ほかの局面の評価値 (先手の勝率)
     * @return 選んだ手を指した後の局面
     */
    private static Table search(List<AbstractTable> history, Table liked, float other) {
        final float best = (history.getLast().table.getSide() == 0) ? 1f : 0f;
        final EngineExplorerPuct e = new EngineExplorerPuct(
                t -> t.equals(liked) ? (Float) best : (Float) other, new HashSet<>());
        e.maxTableFactory(3000);
        final EngineResponse res = EngineTestUtil.think(e,
                new EngineRequest(x -> { }, history.size(), history, false, 0));
        return res.newTable();
    }

    /** 有利なら千日手を避け、不利なら千日手を選ぶこと。連続王手の千日手は、有利に見えても選ばないこと */
    @Test
    public void searchTest() {
        final List<AbstractTable> draw = play(new Table(null, 0), SHUFFLE, 11);  // 後手番
        final Table drawn = move(draw.getLast().table, "-5282HI");
        assertNotEquals(drawn, search(draw, drawn, 0.3f));  // ほかの手は後手が有利
        assertEquals(drawn, search(draw, drawn, 0.8f));     // ほかの手は後手が不利
        // まだ 3 回目なら、評価値のとおりに選ぶ
        assertEquals(drawn, search(play(new Table(null, 0), SHUFFLE, 7), drawn, 0.3f));
        //
        final List<AbstractTable> check = play(new Table(CHECK_SFEN), CHECK, 11);  // 先手番
        final Table lost = move(check.getLast().table, "+4959HI");
        assertNotEquals(lost, search(check, lost, 0.1f));
        assertEquals(lost, search(play(new Table(CHECK_SFEN), CHECK, 7), lost, 0.1f));
    }

    /** 最大手数で引き分けになる手は、有利なら得と見ず、最後の手で詰ませられるなら詰ますこと */
    @Test
    public void maxMovesTest() {
        final AbstractTable root = new AbstractTable(new Table("sfen 4k4/9/4P4/9/9/9/9/9/4K4 b G 1"));
        final Table mated = move(root.table, "+0052KI");
        assertEquals(mated, limited(List.of(root), 1).newTable());
        //
        // 先手がとても良いと評価していても、最後の手なら引き分け
        final List<AbstractTable> start = List.of(new AbstractTable(new Table(null, 0)));
        assertEquals(0.5f, limited(start, 1).eval(), 1e-6f);
        assertEquals(0.5f, limited(start, 2).eval(), 0.1f);
        assertEquals(0.9f, limited(start, MaxMoves.NONE).eval(), 0.1f);
        assertEquals(0.9f, limited(play(start.getFirst().table, SHUFFLE, 2), 2).eval(), 0.1f);  // もう過ぎている
    }

    /** 最大手数を決めて探索する (どの局面も先手がとても良いと評価する)
     * @param history 対局
     * @param maxMoves 最大手数
     * @return 結果
     */
    private static EngineResponse limited(List<AbstractTable> history, int maxMoves) {
        final EngineExplorerPuct e = new EngineExplorerPuct(t -> 0.9f, new HashSet<>());
        e.maxTableFactory(3000);
        return EngineTestUtil.think(e,
                new EngineRequest(x -> { }, history.size(), history, false, 0, 0, maxMoves));
    }

    /** 千日手になる定跡の手と、連続王手の千日手になる詰みの手は選ばないこと */
    @Test
    public void bookAndMateTest() {
        final EngineDatabase book = new EngineDatabase(key -> new long[] {0, 1000}, new HashSet<>());
        final List<AbstractTable> three = play(new Table(null, 0), SHUFFLE, 7);
        final Table drawn = move(three.getLast().table, "-5282HI");
        final long[] key = new TableKey(drawn).getKey();
        final EngineDatabase only = new EngineDatabase(
                k -> Arrays.equals(k, key) ? new long[] {0, 1000} : null, new HashSet<>());
        assertEquals(drawn, EngineTestUtil.think(only, new EngineRequest(x -> { }, 1, three, false, 0)).newTable());
        final List<AbstractTable> four = play(new Table(null, 0), SHUFFLE, 11);
        assertNull(EngineTestUtil.think(only, new EngineRequest(x -> { }, 1, four, false, 0)).newTable());
        assertNotEquals(drawn, EngineTestUtil.think(book, new EngineRequest(x -> { }, 1, four, false, 0)).newTable());
        //
        final AbstractTable root = new AbstractTable(new Table("sfen 4k4/9/4P4/9/9/9/9/9/4K4 b G 1"));
        final EnginePnDn mate = new EnginePnDn();
        final Table mated = EngineTestUtil.think(mate,
                new EngineRequest(x -> { }, 1, List.of(root), false, 0)).newTable();
        final List<AbstractTable> history = new ArrayList<>(Collections.nCopies(3, new AbstractTable(mated)));
        history.add(root);
        assertNull(EngineTestUtil.think(mate, new EngineRequest(x -> { }, 1, history, false, 0)).newTable());
    }
}
