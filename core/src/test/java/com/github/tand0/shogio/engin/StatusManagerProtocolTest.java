package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.Table;

import org.junit.Before;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * StatusManager の CSA プロトコル処理のテスト (将棋サーバには接続しない)
 */
public class StatusManagerProtocolTest {

    /** テスト対象 */
    private StatusManager manager;

    /** GUI に送られたもの */
    private final List<Object> gui = new ArrayList<>();

    /** 準備 */
    @Before
    public void setUp() {
        manager = new StatusManager();
        manager.forGUI(gui::add);
    }

    /** 将棋サーバからの行をまとめて処理する
     * @param lines 将棋サーバからの行
     * @throws Exception 例外
     */
    private void receive(String... lines) throws Exception {
        for (String line : lines) {
            manager.invokeMessageData(line);
        }
    }

    /** 平手の Game_Summary を送る
     * @param yourTurn Your_Turn の値 (+ か -)
     * @param timeUnit Time_Unit の値
     * @throws Exception 例外
     */
    private void summary(String yourTurn, String timeUnit) throws Exception {
        receive("BEGIN Game_Summary",
                "Protocol_Version:1.2",
                "Game_ID:test",
                "Name+:a",
                "Name-:b",
                "Your_Turn:" + yourTurn,
                "To_Move:+",
                "BEGIN Time",
                "Time_Unit:" + timeUnit,
                "Total_Time:600",
                "Increment:10",
                "END Time",
                "END Game_Summary");
    }

    /** 自分が使った時間だけを数える (相手が使った時間は数えない) */
    @Test
    public void usedTimeTest() throws Exception {
        summary("+", "1sec");
        receive("START:test",
                "+2726FU,T5",    // 自分
                "-8384FU,T30",   // 相手
                "+2625FU,T7",    // 自分
                "-8485FU,T40");  // 相手
        assertEquals(12, manager.usedTime());
        assertEquals(2, manager.myMoveCount());
        assertEquals(5, manager.allTableList().size());
    }

    /** 後手でも同じ */
    @Test
    public void usedTimeGoteTest() throws Exception {
        summary("-", "1sec");
        receive("START:test", "+2726FU,T5", "-8384FU,T30", "+2625FU,T7");
        assertEquals(30, manager.usedTime());
        assertEquals(1, manager.myMoveCount());
    }

    /** 次の対局では、前の対局の値が残らない */
    @Test
    public void resetTest() throws Exception {
        summary("+", "1sec");
        receive("START:test", "+2726FU,T5");
        assertEquals(5, manager.usedTime());
        receive("#RESIGN", "#WIN");  // 1 局目が終わる
        summary("-", "1min");
        assertEquals(0, manager.usedTime());
        assertEquals(0, manager.myMoveCount());
        assertEquals(60_000L, manager.timeUnitMs());
    }

    /** Time_Unit の読み取り */
    @Test
    public void timeUnitTest() {
        assertEquals(1000L, StatusManager.parseTimeUnit("1sec"));
        assertEquals(1L, StatusManager.parseTimeUnit("1msec"));
        assertEquals(60_000L, StatusManager.parseTimeUnit("1min"));
        assertEquals(1000L, StatusManager.parseTimeUnit("unknown"));
    }

    /** 終局のメッセージ */
    @Test
    public void gameEndTest() {
        assertTrue(StatusManager.isGameEnd("#WIN"));
        assertTrue(StatusManager.isGameEnd("#LOSE"));
        assertTrue(StatusManager.isGameEnd("#DRAW"));
        assertTrue(StatusManager.isGameEnd("#CHUDAN"));
        assertTrue(StatusManager.isGameEnd("#CENSORED"));
        // 終局の理由の後には #WIN / #LOSE / #DRAW が来るので、これだけでは終わらない
        assertFalse(StatusManager.isGameEnd("#RESIGN"));
        assertFalse(StatusManager.isGameEnd("#TIME_UP"));
        assertFalse(StatusManager.isGameEnd("#SENNICHITE"));
    }

    /** 途中局面から始まる対局 (BEGIN Position の中の局面と指し手を読む) */
    @Test
    public void positionTest() throws Exception {
        receive("BEGIN Game_Summary",
                "Your_Turn:-",
                "BEGIN Time",
                "Time_Unit:1sec",
                "Total_Time:600",
                "END Time",
                "BEGIN Position",
                "P1-KY-KE-GI-KI-OU-KI-GI-KE-KY",
                "P2 * -HI *  *  *  *  * -KA * ",
                "P3-FU-FU-FU-FU-FU-FU-FU-FU-FU",
                "P4 *  *  *  *  *  *  *  *  * ",
                "P5 *  *  *  *  *  *  *  *  * ",
                "P6 *  *  *  *  *  *  *  *  * ",
                "P7+FU+FU+FU+FU+FU+FU+FU+FU+FU",
                "P8 * +KA *  *  *  *  * +HI * ",
                "P9+KY+KE+GI+KI+OU+KI+GI+KE+KY",
                "P+",
                "P-",
                "+",
                "+7776FU,T3",
                "-3334FU,T7",
                "END Position",
                "END Game_Summary");
        List<?> tables = manager.allTableList();
        assertEquals(3, tables.size());
        Table expected = new Table(new Table(new Table(null, 0),
                Table.changeTeStringToInt("+7776FU")), Table.changeTeStringToInt("-3334FU"));
        assertEquals(expected, manager.allTableList().getLast().table);
        // 自分 (後手) が使った時間だけを数える
        assertEquals(7, manager.usedTime());
        assertEquals(1, manager.myMoveCount());
    }

    /** PI (平手) の局面 */
    @Test
    public void positionPiTest() throws Exception {
        receive("BEGIN Game_Summary",
                "Your_Turn:+",
                "BEGIN Position",
                "PI",
                "+",
                "END Position",
                "END Game_Summary");
        assertEquals(1, manager.allTableList().size());
        assertEquals(new Table(null, 0), manager.allTableList().getFirst().table);
    }

    /** 接続を止めると、送り残したメッセージを捨てる (次の接続で送らない) */
    @Test
    public void stopSocketClearsQueueTest() {
        manager.sendQueue.add(ByteBuffer.wrap("%TORYO\r\n".getBytes()));
        manager.receiveBuffer.append("+7776");
        manager.stopSocket();
        assertTrue(manager.sendQueue.isEmpty());
        assertEquals(0, manager.receiveBuffer.length());
    }

    /** 終了処理が済んだあと (今の接続と違う接続) の切断の通知は何もしないこと。
     * 終局の通知 (#LOSE など) で閉じたあとに届く切断の通知や、連続実行で次の接続をしたあとに届く
     * 前の接続の切断の通知で、今の接続を閉じないため
     * @throws Exception 例外
     */
    @Test
    public void socketClosedOfOldChannelTest() throws Exception {
        // 前の接続の SelectionKey の代わりに、別のチャネルのキーを使う
        java.nio.channels.Pipe pipe = java.nio.channels.Pipe.open();
        try (java.nio.channels.Selector selector = java.nio.channels.Selector.open();
             java.nio.channels.Pipe.SourceChannel source = pipe.source();
             java.nio.channels.Pipe.SinkChannel ignored = pipe.sink()) {
            source.configureBlocking(false);
            java.nio.channels.SelectionKey old = source.register(selector, java.nio.channels.SelectionKey.OP_READ);
            manager.invokeSocketClosed(new StatusManager.SocketClosed(old));
        }
        assertFalse(gui.contains("socket closed by server"));
        assertTrue(gui.stream().noneMatch("close invokeMessageConnect()"::equals));
    }

    /** REJECT を受け取ったら、対局を終える */
    @Test
    public void rejectTest() throws Exception {
        summary("+", "1sec");
        receive("REJECT:test by b");
        assertTrue(gui.contains("Game rejected"));
    }
}
