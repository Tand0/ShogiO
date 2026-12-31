package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * StatusManager の CSA プロトコル処理のテスト (将棋サーバには接続しない)
 */
public class StatusManagerProtocolTest {

    /** テスト対象 */
    private StatusManager manager;

    /** StatusManager の private なフィールドを読む (本体にテスト用の取得メソッドを置かないため)
     * @param name フィールド名
     * @param <T> フィールドの型
     * @return フィールドの値
     */
    @SuppressWarnings("unchecked")
    private <T> T field(String name) {
        try {
            final Field f = StatusManager.class.getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(manager);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @return 自分が使った時間 (Time_Unit 単位) */
    private long usedTime() {
        return field("sumTime");
    }

    /** @return 自分が指した手の数 */
    private int myMoveCount() {
        return field("myMoveCount");
    }

    /** @return 時間の単位 (ミリ秒) */
    private long timeUnitMs() {
        return field("timeUnitMs");
    }

    /** @return 開始局面からの局面のリスト */
    private List<TableInfo> allTableList() {
        return field("allTableList");
    }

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
        assertEquals(12, usedTime());
        assertEquals(2, myMoveCount());
        assertEquals(5, allTableList().size());
    }

    /** Max_Moves を受け取る。届かない対局では、前の対局の値を残さず 320 手とみなす */
    @Test
    public void maxMovesTest() throws Exception {
        receive("BEGIN Game_Summary", "Max_Moves:256");
        assertEquals(256, (int) field("maxMoves"));
        summary("+", "1sec");
        assertEquals(320, (int) field("maxMoves"));
    }

    /** 後手でも同じ */
    @Test
    public void usedTimeGoteTest() throws Exception {
        summary("-", "1sec");
        receive("START:test", "+2726FU,T5", "-8384FU,T30", "+2625FU,T7");
        assertEquals(30, usedTime());
        assertEquals(1, myMoveCount());
    }

    /** 次の対局では、前の対局の値が残らない */
    @Test
    public void resetTest() throws Exception {
        summary("+", "1sec");
        receive("START:test", "+2726FU,T5");
        assertEquals(5, usedTime());
        receive("#RESIGN", "#WIN");  // 1 局目が終わる
        summary("-", "1min");
        assertEquals(0, usedTime());
        assertEquals(0, myMoveCount());
        assertEquals(60_000L, timeUnitMs());
    }

    /** 指し手に付ける評価値: 先手が良ければ正。定跡やランダムの手には付けない */
    @Test
    public void evalCommentTest() {
        assertEquals(",'* 659", comment(EngineExplorerPuct.class, 0.75f));
        assertEquals(",'* -100000", comment(EngineExplorerPuct.class, EngineExplorerMinMax.MIN_VALUE));
        assertEquals(",'* 0", comment(EngineExplorerMinMax.class, 0.5f));
        assertEquals(",'* 659", comment(EngineExplorerMinMax.class, 0.75f));
        assertEquals(",'* -659", comment(EngineExplorerMinMax.class, 0.25f));
        assertEquals(",'* 100000", comment(EngineExplorerMinMax.class, EngineExplorerMinMax.MAX_VALUE));
        assertEquals(",'* -100000", comment(EngineExplorerMinMax.class, EngineExplorerMinMax.MIN_VALUE));
        assertEquals(",'* 5526", comment(EngineExplorerMinMax.class, 1.0f));  // 勝率 1 でも無限大にしない
        assertEquals(",'* 100000", comment(EnginePnDn.class, 1.0f));
        assertEquals(",'* -100000", comment(EnginePnDn.class, 0.0f));
        assertEquals("", comment(EnginePnDn.class, 0.5f));
        assertEquals("", comment(EngineDatabase.class, 0.7f));
        assertEquals("", comment(EngineRandom.class, 0.5f));
    }

    /** @return 評価値のコメント
     * @param cls 応答したエンジン
     * @param eval 先手の勝率
     */
    private static String comment(Class<?> cls, float eval) {
        return StatusManager.evalComment(new EngineResponse(1, null, null, cls, null, eval));
    }

    /** 手動で探索し終えたときに GUI に知らせる文: 指した手が分かる */
    @Test
    public void manualResultMessageTest() {
        final Table start = new Table(null, 0);
        final Table next = start.createChild().stream().map(t -> t.table)
                .filter(t -> Table.changeTeIntToString(start.getNewTe(t))
                        .equals("+7776FU"))
                .findFirst().orElseThrow();
        final String message = StatusManager.manualResultMessage("minmax",
                new EngineResponse(-1, start, next, EngineExplorerMinMax.class, null, 0.5f));
        assertTrue(message, message.startsWith("manual engine=minmax te="));
        assertTrue(message, message.endsWith("/+7776FU eval=0.500"));
        // 指す手が無いときも落ちない
        final String los = StatusManager.manualResultMessage("minmax",
                new EngineResponse(-1, null, null, EngineExplorerMinMax.class, null, 0f));
        assertTrue(los, los.startsWith("manual engine=minmax te="));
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
        List<?> tables = allTableList();
        assertEquals(3, tables.size());
        Table expected = new Table(new Table(new Table(null, 0),
                Table.changeTeStringToInt("+7776FU")), Table.changeTeStringToInt("-3334FU"));
        assertEquals(expected, allTableList().getLast().table);
        // 自分 (後手) が使った時間だけを数える
        assertEquals(7, usedTime());
        assertEquals(1, myMoveCount());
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
        assertEquals(1, allTableList().size());
        assertEquals(new Table(null, 0), allTableList().getFirst().table);
    }

    /** 接続を止めると、送り残したメッセージを捨てる (次の接続で送らない) */
    @Test
    public void stopSocketClearsQueueTest() {
        manager.sendQueue.add(ByteBuffer.wrap("%TORYO\n".getBytes()));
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

    /** 評価値のコメントは、CSA 拡張モードか、常に付ける設定 (PC 版) のときだけ付ける */
    @Test
    public void evalCommentModeTest() {
        assertFalse(manager.isEvalComment());
        manager.connectData(connect(false));
        assertFalse(manager.isEvalComment());
        manager.connectData(connect(true));
        assertTrue(manager.isEvalComment());
        manager.connectData(connect(false));
        manager.evalCommentAlways(true);
        assertTrue(manager.isEvalComment());
    }

    /** @return 接続の要求
     * @param extension CSA 拡張モード
     */
    private static MessageConnectRequest connect(boolean extension) {
        return new MessageConnectRequest("127.0.0.1", 1, "a", "b", false, extension,
                "g", "*", false, 1, 1, 1, 1);
    }

    /** 1 手の消費時間と両者の累計をログに出し、棋譜を CSA 形式で残す (アプリの読み込みで読める) */
    @Test
    public void gameRecordTest() throws Exception {
        manager.sendGameRecord(false);
        assertTrue(gui.contains("no game record"));
        summary("+", "1sec");
        receive("START:test", "+2726FU,T5", "-8384FU,T30", "+2625FU,T7");
        assertTrue(gui.contains("time: -8384FU 30s (total black 5s, white 30s)"));
        assertTrue(gui.contains("time: +2625FU 7s (total black 12s, white 30s)"));
        // 対局の途中でも取り出せる
        manager.sendGameRecord(false);
        assertTrue(record(false).csa().endsWith("+2625FU\nT7\n'used +:12 -:30\n%CHUDAN\n"));
        //
        receive("%TORYO,T4", "#RESIGN", "#WIN");
        final String csa = record(true).csa();  // 終わったら自動で 1 回だけ送る
        assertTrue(csa, csa.startsWith("V2.2\nN+a\nN-b\n$EVENT:test\n$START_TIME:"));
        assertTrue(csa, csa.contains("'Total_Time:600\n'Increment:10\nPI\n+\n+2726FU\nT5\n-8384FU\nT30\n"));
        assertTrue(csa, csa.endsWith("'#RESIGN\n'#WIN\n'used +:12 -:34\n%TORYO\nT4\n"));
        assertTrue(record(true).fileName().matches("\\d{8}_\\d{6}\\.csa"));
        final TableDefine.KifuLoadResult loaded = TableDefine.loadKifu("a.csa", "uri",
                () -> new ByteArrayInputStream(csa.getBytes(StandardCharsets.UTF_8)));
        assertTrue(loaded.message(), loaded.isOk());
        assertEquals(4, loaded.tables().size());
    }

    /** 途中局面からの対局も、開始局面とそれまでの指し手を棋譜に残す。反則は負けた側に付ける */
    @Test
    public void gameRecordPositionTest() throws Exception {
        receive("BEGIN Game_Summary", "Your_Turn:-", "BEGIN Position", "PI", "+", "+7776FU,T3",
                "END Position", "END Game_Summary", "START:test",
                "-3334FU,T2", "+2726FU,T1", "%HIKIWAKE,T9", "#ILLEGAL_MOVE", "#LOSE");
        final String csa = record(true).csa();
        assertTrue(csa, csa.contains("\nPI\n+\n+7776FU\nT3\n-3334FU\nT2\n+2726FU\nT1\n"));
        assertTrue(csa, csa.endsWith("'used +:4 -:11\n'%HIKIWAKE\n%-ILLEGAL_ACTION\nT9\n"));
    }

    /** GUI に送られた棋譜 (1 つだけのはず)
     * @param auto 自動で送ったものか
     * @return 棋譜
     */
    private GameRecordResponse record(boolean auto) {
        final List<GameRecordResponse> list = gui.stream()
                .filter(GameRecordResponse.class::isInstance).map(GameRecordResponse.class::cast)
                .filter(r -> r.auto() == auto).toList();
        assertEquals(1, list.size());
        return list.getFirst();
    }

    /** REJECT を受け取ったら、対局を終える */
    @Test
    public void rejectTest() throws Exception {
        summary("+", "1sec");
        receive("REJECT:test by b");
        assertTrue(gui.contains("Game rejected"));
    }

    /** 持ち時間などの値が読めなくても、例外を出さないこと */
    @Test
    public void parseTimeTest() throws Exception {
        assertEquals(900, StatusManager.parseTime(" 900 "));
        assertEquals(5, StatusManager.parseTime("5.9"));
        assertEquals(StatusManager.TIME_VALUE_MAX, StatusManager.parseTime("99999999999"));
        assertEquals(StatusManager.TIME_VALUE_MAX, StatusManager.parseTime("9".repeat(30)));
        for (String x : new String[]{"", "abc", "-5", "."}) {
            assertEquals(x, 0, StatusManager.parseTime(x));
        }
        assertEquals(1000L, StatusManager.parseTimeUnit("9".repeat(30) + "sec"));
        receive("BEGIN Game_Summary", "Total_Time:", "Byoyomi:x", "Delay:-1", "Increment:1.5");
        assertEquals(0L, (long) field("totalTime"));
        assertEquals(1L, (long) field("incrementTime"));
    }

    /** 対局の前に頼まれた評価の結果は、対局が始まった後に届いたら表示しないこと */
    @Test
    public void lateDisplayTest() throws Exception {
        final Table table = new Table(null, 0);
        final EngineResponse late = new EngineResponse(
                1, table, null, EngineEval.class, List.of(new TableInfo(table)), 0.5f);
        manager.switchObject(late);
        assertEquals(1, gui.stream().filter(MessageDisplayResponse.class::isInstance).count());
        summary("-", "1sec");
        assertTrue(gui.contains(new GameStateResponse(true)));
        gui.clear();
        manager.switchObject(late);
        assertTrue(gui.stream().noneMatch(MessageDisplayResponse.class::isInstance));
    }
}
