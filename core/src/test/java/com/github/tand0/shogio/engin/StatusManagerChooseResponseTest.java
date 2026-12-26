package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** StatusManager.chooseResponse() のテスト (時間切れのときに、今の局面の手だけを送る) */
public class StatusManagerChooseResponseTest {
    /** 自分 (先手) が指す前の局面 */
    private final Table before = EngineTestUtil.initTable();

    /** 相手 (後手) の手番の局面 */
    private final Table opponentTurn = move(before, "+7776FU");

    /** 今の局面 (先手の手番) */
    private final Table now = move(opponentTurn, "-3334FU");

    /** 優先度の高いエンジン */
    private final Engine first = new EngineManual();

    /** 優先度の低いエンジン */
    private final Engine second = new EngineManual();

    /** 指す
     * @param t 局面
     * @param te 指し手
     * @return 指した後の局面
     */
    private static Table move(Table t, String te) {
        return new Table(t, Table.changeTeStringToInt(te));
    }

    /** 応答を作る
     * @param turn 手数
     * @param old 指す前の局面
     * @param te 指し手
     * @return 応答
     */
    private static EngineResponse response(int turn, Table old, String te) {
        return new EngineResponse(turn, old, move(old, te), EngineExplorerPuct.class, null, 0.5f);
    }

    /** 手を選ぶ
     * @return 選んだ応答
     */
    private EngineResponse choose() {
        return StatusManager.chooseResponse(
                List.of(new EngineStatus(first, true), new EngineStatus(second, false)), new AbstractTable(now), 3);
    }

    /** 今の局面で指せる手か確かめる
     * @param res 応答
     */
    private void assertLegal(EngineResponse res) {
        assertEquals(now, res.oldTable());
        assertTrue(now.createChild().stream().anyMatch(x -> x.table.equals(res.newTable())));
    }

    /** 先読みの途中の結果 (相手の手) は送らない */
    @Test
    public void ignorePonderResultTest() {
        first.setNow(response(2, opponentTurn, "-3334FU"));
        second.setNow(response(3, now, "+2726FU"));
        assertSame(second.getNow(), choose());
    }

    /** 前の手番の応答や、応答が無いエンジンしか無ければ、投了せずに今の局面の合法手を指す */
    @Test
    public void fallbackTest() {
        first.setNow(response(1, before, "+7776FU"));
        second.setNow(null);
        assertLegal(choose());
        first.setNow(response(2, opponentTurn, "-3334FU"));
        second.fail(null);
        assertLegal(choose());
    }

    /** 今の局面の応答が複数あれば、優先度の高いエンジンの手を選ぶ */
    @Test
    public void priorityTest() {
        first.setNow(response(3, now, "+2726FU"));
        second.setNow(response(3, now, "+6766FU"));
        assertSame(first.getNow(), choose());
    }
}
