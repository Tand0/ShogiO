package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * StatusManager.getBadTable() の JUnit4 テスト
 */
public class StatusManagerBadTableTest {

    /** 棋譜の指し手 (先手, 後手, 先手, 後手, ...) */
    private static final String[] MOVES = {
            "+7776FU", "-3334FU", "+2726FU", "-8384FU", "+2625FU", "-8485FU"
    };

    /**
     * 初期局面から MOVES を指した棋譜に、先手視点の評価値を付ける
     * @param evals 各局面の評価値 (初期局面を含め MOVES.length + 1 個)
     * @return 評価値付き棋譜
     */
    private static List<AbstractTable> record(float... evals) {
        assertEquals(MOVES.length + 1, evals.length);
        List<AbstractTable> list = new ArrayList<>();
        Table t = EngineTestUtil.initTable();
        list.add(new MinMaxEvalTable(t, evals[0], 0));
        for (int i = 0; i < MOVES.length; i++) {
            t = new Table(t, Table.changeTeStringToInt(MOVES[i]));
            list.add(new MinMaxEvalTable(t, evals[i + 1], i + 1));
        }
        return list;
    }

    /** 先手負け: 先手の手で先手勝率が最も下がった手を選ぶ */
    @Test
    public void testSenteLoses() {
        //                                   初期  ▲    △    ▲    △    ▲    △
        List<AbstractTable> list = record(0.5f, 0.5f, 0.5f, 0.2f, 0.3f, 0.25f, 0.2f);
        AbstractTable bad = StatusManager.getBadTable(list, 0);
        assertSame(list.get(3), bad); // ▲2六歩 (0.5 → 0.2)
    }

    /** 後手負け: 後手の手で先手勝率が最も上がった手を選ぶ */
    @Test
    public void testGoteLoses() {
        List<AbstractTable> list = record(0.5f, 0.5f, 0.6f, 0.6f, 0.9f, 0.9f, 0.95f);
        AbstractTable bad = StatusManager.getBadTable(list, 1);
        assertSame(list.get(4), bad); // △8四歩 (0.6 → 0.9)
    }

    /** 勝った側の手で評価が大きく動いても選ばない */
    @Test
    public void testIgnoreWinnerMoves() {
        // 先手負け。後手の手 (index 2) で先手勝率が大きく下がるが、それは先手の悪手ではない
        List<AbstractTable> list = record(0.5f, 0.5f, 0.1f, 0.1f, 0.1f, 0.0f, 0.0f);
        AbstractTable bad = StatusManager.getBadTable(list, 0);
        assertSame(list.get(5), bad); // ▲2五歩 (0.1 → 0.0)
    }

    /** 低下量が閾値未満なら null */
    @Test
    public void testBelowThreshold() {
        float d = StatusManager.BAD_MOVE_THRESHOLD / 2;
        List<AbstractTable> list = record(0.5f, 0.5f - d, 0.5f - d, 0.5f - 2 * d,
                0.5f - 2 * d, 0.5f - 3 * d, 0.5f - 3 * d);
        assertNull(StatusManager.getBadTable(list, 0));
    }

    /** 同じ低下量なら終盤側を選ぶ */
    @Test
    public void testTiePrefersLater() {
        List<AbstractTable> list = record(0.75f, 0.5f, 0.5f, 0.25f, 0.25f, 0.0f, 0.0f);
        assertSame(list.get(5), StatusManager.getBadTable(list, 0));
    }

    /** 評価値の欠落で1手で繋がっていない組は比較しない */
    @Test
    public void testSkipNonAdjacent() {
        List<AbstractTable> list = record(0.5f, 0.5f, 0.5f, 0.0f, 0.375f, 0.25f, 0.25f);
        AbstractTable expected = list.get(5);
        list.remove(2); // △3四歩後 が欠落
        list.remove(1); // ▲7六歩後 が欠落 → 初期局面の次が ▲2六歩後 になる
        // 初期局面 → ▲2六歩後 (0.5 → 0.0) は1手で繋がらないので採用されない
        assertSame(expected, StatusManager.getBadTable(list, 0)); // ▲2五歩 (0.375 → 0.25)
    }

    /** MinMaxEvalTable 以外や空リストは null */
    @Test
    public void testEmptyOrOtherType() {
        assertNull(StatusManager.getBadTable(new ArrayList<>(), 0));
        List<AbstractTable> list = new ArrayList<>();
        Table t = EngineTestUtil.initTable();
        list.add(new AbstractTable(t));
        list.add(new AbstractTable(new Table(t, Table.changeTeStringToInt(MOVES[0]))));
        assertNull(StatusManager.getBadTable(list, 0));
    }
}
