package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

/** 相手の手を人が入力する対局 (HandGame、HandStart、HandMoves、HandServer) のテスト */
public class HandGameTest {
    /** テスト用の時計 (ミリ秒) */
    private long now = 1_000_000L;

    /** 対局を作って始める
     * @param aiSide AI の手番
     * @param start 始める局面
     * @return 対局
     */
    private HandGame game(int aiSide, HandStart start) {
        final HandGame game = new HandGame(
                new HandGame.Config(aiSide, new String[]{"a", "b"}, 600, 5, start), () -> now);
        game.summary();
        game.ready();
        return game;
    }

    /** 歩・角・飛の不成も入力できる。最奥段の歩の不成と、敵陣に関係しない手には付けない */
    @Test
    public void legalTest() {
        final Table table = new Table("sfen 4k4/PP7/9/9/9/9/7r1/1b7/4K4 w - 1");
        final Set<String> moves = HandMoves.legal(table);
        assertTrue(moves.contains("-2729HI"));
        assertTrue(moves.contains("-2729RY"));
        assertTrue(moves.contains("-8879KA"));
        assertTrue(moves.contains("-8879UM"));
        assertEquals("△２九飛不成(27)", HandMoves.describe(table, "-2729HI"));
        assertEquals("△２九飛成(27)", HandMoves.describe(table, "-2729RY"));
        final Table black = new Table("sfen 4k4/P8/9/1P7/9/9/9/9/4K4 b G 1");
        final Set<String> blackMoves = HandMoves.legal(black);
        assertTrue(blackMoves.contains("+9291TO"));
        assertFalse(blackMoves.contains("+9291FU"));  // 行き所のない駒
        assertTrue(blackMoves.contains("+8483FU"));
        assertTrue(blackMoves.contains("+8483TO"));
        assertEquals("▲５五金打", HandMoves.describe(black, "+0055KI"));
        assertEquals("▲５八王(59)", HandMoves.describe(black, "+5958OU"));
        final Table first = new Table(null, 0);
        assertEquals(30, HandMoves.legal(first).size());
        assertEquals("▲７六歩(77)", HandMoves.describe(first, "+7776FU"));
        // 不成の手を指した局面も、駒はそのまま
        final Table after = HandMoves.apply(table, "-2729HI");
        assertEquals("HI", Table.getKomaToString(after.getKoma(1 + (8 * 9))));
    }

    /** 入力にかかった時間は手番の側に付ける。1 手ごとに秒未満を切り捨てる */
    @Test
    public void clockTest() {
        final HandGame game = game(0, HandStart.hirate());
        assertFalse(game.isOpponentTurn());
        assertTrue(game.opponentMove("-3334FU").isEmpty());  // AI の番には入力できない
        now += 3_999;
        assertEquals(List.of("+2726FU,T3"), game.aiLine("+2726FU"));
        assertTrue(game.isOpponentTurn());
        assertTrue(game.aiLine("-3334FU").isEmpty());  // 相手の番に AI は指せない
        assertTrue(game.opponentMove("-3335FU").isEmpty());  // 指せない手
        now += 12_500;
        HandGame.View view = game.view();
        assertArrayEquals(new long[]{3, 12}, view.used());
        assertArrayEquals(new long[]{600 + 5 - 3, 600 + 5 - 12}, view.remain());
        assertEquals("▲２六歩(27)", view.lastMove());
        assertEquals(List.of("-3334FU,T12"), game.opponentMove("-3334FU"));
        now += 700_000;  // 時間が切れても、自動では終わらない
        view = game.view();
        assertEquals(600 + 10 - 3 - 700, view.remain()[0]);
        assertNull(view.end());
        assertEquals(2, view.ply());
    }

    /** 終局: 投了、宣言、24 点法の引き分けの宣言 (選手権では負け)、時間切れ、中断 */
    @Test
    public void endTest() {
        HandGame game = game(0, HandStart.hirate());
        now += 4_000;
        assertEquals(List.of("%TORYO,T4", "#RESIGN", "#LOSE"), game.aiLine("%TORYO"));
        assertEquals(0, game.view().loser());
        assertTrue(game.toCsa(), game.toCsa().endsWith("%TORYO\nT4\n"));
        assertTrue(game.operatorEnd(HandGame.End.CHUDAN, -1).isEmpty());  // 終わった後は何もしない
        //
        game = game(0, HandStart.hirate());
        assertEquals(List.of("%HIKIWAKE,T0", "#ILLEGAL_MOVE", "#LOSE"), game.aiLine("%HIKIWAKE"));
        assertTrue(game.toCsa().endsWith("'%HIKIWAKE\n%+ILLEGAL_ACTION\nT0\n"));
        //
        game = game(0, HandStart.hirate());
        assertEquals(List.of("%KACHI,T0", "#JISHOGI", "#WIN"), game.aiLine("%KACHI"));
        assertEquals(1, game.view().loser());
        //
        game = game(1, HandStart.hirate());
        assertEquals(List.of("%TORYO,T0", "#RESIGN", "#WIN"), game.operatorEnd(HandGame.End.RESIGN, 0));
        game = game(1, HandStart.hirate());
        assertEquals(List.of("#TIME_UP", "#WIN"), game.operatorEnd(HandGame.End.TIME_UP, 0));
        assertTrue(game.toCsa().endsWith("%TIME_UP\n"));
        game = game(1, HandStart.hirate());
        assertEquals(List.of("#CHUDAN"), game.operatorEnd(HandGame.End.CHUDAN, -1));
        assertTrue(game.toCsa().endsWith("%CHUDAN\n"));
        assertFalse(game.isOpponentTurn());
    }

    /** 棋譜の Max_Moves を引き継ぐ。開始局面の前の手の分は、AI には引いて渡す */
    @Test
    public void maxMovesTest() {
        final String csa = "'Max_Moves:4\nPI\n+\n+2726FU,T1\n-8384FU,T1\n";
        final HandGame game = game(0, HandStart.parse(csa));
        assertTrue(game.summary().contains("Max_Moves:4"));
        assertTrue(game.toCsa().contains("'Max_Moves:4\n"));
        game.aiLine("+2625FU");
        assertEquals(List.of("-8485FU,T0", "#MAX_MOVES", "#CENSORED"), game.opponentMove("-8485FU"));
        //
        final HandGame later = game(0, HandStart.of(new Table(null, 0), 20));
        assertTrue(later.summary().contains("Max_Moves:300"));
        assertTrue(later.toCsa().contains("'Max_Moves:320\n"));
    }

    /** 千日手は回数を知らせるだけにして、320 手で終わる */
    @Test
    public void repetitionAndMaxMovesTest() {
        final HandGame game = game(0, HandStart.hirate());
        final String[][] loop = {{"+2838HI", "-8272HI"}, {"+3828HI", "-7282HI"}};
        for (int i = 0; i < MaxMoves.DEFAULT / 2; i++) {
            game.aiLine(loop[i % 2][0]);
            final List<String> last = game.opponentMove(loop[i % 2][1]);
            if (i == 5) {
                assertEquals(12, game.view().repeatedPly());
                assertNull(game.view().end());
            }
            if (i == (MaxMoves.DEFAULT / 2) - 1) {
                assertEquals(List.of("-7282HI,T0", "#MAX_MOVES", "#CENSORED"), last);
            }
        }
        assertEquals(HandGame.End.MAX_MOVES, game.view().end());
        assertEquals(-1, game.view().loser());
    }

    /** 中断した棋譜から、手数と消費時間を指定して再開できる。再開した棋譜からも、もう一度再開できる */
    @Test
    public void resumeTest() {
        final HandGame game = game(0, HandStart.hirate());
        now += 5_000;
        game.aiLine("+2726FU");
        now += 30_000;
        game.opponentMove("-8384FU");
        now += 7_000;
        game.aiLine("+2625FU");
        final HandStart all = HandStart.parse(game.toCsa());
        assertEquals(3, all.ply());
        assertEquals("a", all.names()[0]);
        assertArrayEquals(new long[]{12, 30}, new long[]{all.used(0), all.used(1)});
        assertEquals(game.table(), all.tables().getLast());
        //
        final HandStart two = all.until(2).withUsed(new long[]{100, -1});
        assertArrayEquals(new long[]{100, 30}, new long[]{two.used(0), two.used(1)});
        final HandGame next = new HandGame(
                new HandGame.Config(0, new String[]{"a", "b"}, 600, 5, two), () -> now);
        // AI には、残り時間が合うように調整した持ち時間を渡す: 505 + 5 × 1 - 5 = 600 + 5 - 100
        final List<String> summary = next.summary();
        assertTrue(summary.contains("Total_Time:505"));
        assertTrue(summary.containsAll(List.of("PI", "+", "+2726FU,T5", "-8384FU,T30")));
        assertFalse(summary.contains("+2625FU,T7"));
        next.ready();
        assertArrayEquals(new long[]{600 + 10 - 100, 600 + 5 - 30}, next.view().remain());
        assertEquals("△８四歩(83)", next.view().lastMove());
        now += 9_000;
        next.aiLine("+2625FU");
        final HandStart again = HandStart.parse(next.toCsa());
        assertArrayEquals(new long[]{109, 30}, new long[]{again.used(0), again.used(1)});
        assertTrue(next.toCsa().contains("'Total_Time:600\n"));
        //
        assertThrows(IllegalArgumentException.class, () -> all.until(4));
        assertThrows(IllegalArgumentException.class, () -> HandStart.parse("hello"));
        assertThrows(IllegalArgumentException.class, () -> HandStart.parse("PI\n+\n+2725FU\n"));
    }

    /** 盤に並べた局面からも始められる。手数から、それまでの加算時間を数える */
    @Test
    public void boardStartTest() {
        for (String sfen : List.of(
                "sfen lnsgk1snl/1r4gb1/p1ppppppp/9/1p5P1/2P6/PP1PPPP1P/1B5R1/LNSGKGSNL w - 41",
                "sfen 4k4/9/4+P4/9/9/9/9/9/4K4 b G2r2b3g4s4n4l17p 1")) {
            final Table table = new Table(sfen);
            final HandStart start = HandStart.of(table, 41);
            assertEquals(table, start.tables().getLast());
            assertEquals(41, start.ply());
            assertEquals(41, start.count(0) + start.count(1));
            // 相手が最後に指したので、手番でない側のほうが 1 手多い
            assertEquals(1, start.count(1 - table.getSide()) - start.count(table.getSide()));
        }
        final HandGame game = new HandGame(new HandGame.Config(1, new String[]{"a", "b"}, 600, 5,
                HandStart.of(new Table(null, 0), 40).withUsed(new long[]{50, 60})), () -> now);
        assertTrue(game.summary().contains("Total_Time:" + (600 + (5 * 20) - 60)));
        game.ready();
        assertArrayEquals(new long[]{600 + 105 - 50, 600 + 100 - 60}, game.view().remain());
    }

    /** 本物の StatusManager とつなぐ: 指す、切れてもつなぎ直して続ける、終局する */
    @Test(timeout = 30_000)
    public void serverTest() throws Exception {
        final List<Object> gui = new CopyOnWriteArrayList<>();
        final List<String> saved = new CopyOnWriteArrayList<>();
        final HandServer server = new HandServer(
                new HandGame(new HandGame.Config(0, new String[]{"a", "b"}, 600, 5, HandStart.hirate()),
                        () -> System.nanoTime() / 1_000_000L),
                g -> saved.add(g.toCsa()));
        final HandGame game = server.game();
        final int[] port = new int[1];
        server.start(p -> port[0] = p, gui::add);
        waitFor(() -> port[0] != 0);
        Thread thread = connect(port[0], gui);
        try {
            waitFor(game::isOpponentTurn);  // 平手の先手の初手は決め打ち
            assertEquals("▲２六歩(27)", game.view().lastMove());
            assertFalse(server.opponentMove("-3335FU"));
            // 画面の作り直しで AI の側が止まっても、つなぎ直すと続きから指せる
            thread.interrupt();
            waitFor(() -> !game.view().connected());
            assertFalse(server.opponentMove("-8384FU"));
            thread = connect(port[0], gui);
            waitFor(game::isOpponentTurn);
            assertEquals(1, game.view().ply());
            assertTrue(gui.contains("<+2726FU,T0"));
            //
            assertTrue(server.opponentMove("-8384FU"));
            waitFor(() -> gui.contains("<-8384FU,T0") || gui.stream().anyMatch(x -> x.toString().startsWith("<-8384FU")));
            server.end(HandGame.End.TIME_UP, 1);
            waitFor(() -> gui.contains("<#WIN"));
            waitFor(() -> gui.stream().anyMatch(GameRecordResponse.class::isInstance));
            // 接続している間だけ画面を点けておくための通知
            waitFor(() -> gui.contains(new ConnectionResponse(false)));
            assertTrue(gui.indexOf(new ConnectionResponse(true)) < gui.indexOf(new ConnectionResponse(false)));
            assertTrue(saved.getLast(), saved.getLast().endsWith("%TIME_UP\n"));
            assertEquals(1, game.view().loser());
        } finally {
            thread.interrupt();
            server.close();
        }
    }

    /** 何もしていないときに割り込まれても、StatusManager のスレッドが終わること
     * (画面の作り直しで止められなくなり、空回りしていた) */
    @Test(timeout = 30_000)
    public void interruptIdleTest() throws Exception {
        final StatusManager manager = new StatusManager();
        manager.forGUI(x -> { });
        manager.setTFLiteManager(EngineTestUtil.HASH_TENSO);
        final Thread thread = new Thread(manager, "status-manager-idle-test");
        thread.setDaemon(true);
        thread.start();
        waitFor(() -> thread.getState() == Thread.State.RUNNABLE);
        Thread.sleep(300);  // 待機に入るまで待つ
        thread.interrupt();
        thread.join(10_000);
        assertFalse(thread.isAlive());
    }

    /** StatusManager を動かして接続する
     * @param port ポート番号
     * @param gui GUI に送られたもの
     * @return 動かしているスレッド
     * @throws Exception 例外
     */
    private static Thread connect(int port, List<Object> gui) throws Exception {
        final StatusManager manager = new StatusManager();
        manager.forGUI(gui::add);
        manager.setTFLiteManager(EngineTestUtil.HASH_TENSO);
        final Thread thread = new Thread(manager, "status-manager-hand-test");
        thread.setDaemon(true);
        thread.start();
        manager.send(new MessageConnectRequest(HandServer.HOST, port, "ai", "hand",
                false, false, "", "*", false, 1000, 1, 1, 1));
        return thread;
    }

    /** 条件を満たすまで待つ (テストの timeout で打ち切る)
     * @param condition 条件
     * @throws InterruptedException 割り込まれた場合
     */
    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        while (!condition.getAsBoolean()) {
            Thread.sleep(10);
        }
    }

    /** 相手が入玉宣言できる局面でも、宣言せずに指し続けられること */
    @Test
    public void moveInsteadOfDeclareTest() {
        for (String sfen : new String[]{
                "sfen 1+R+R+B+BGG2/1GGSSNN2/2K6/9/9/9/9/7pp/7pk b 9P2L2S2N6p2l 1",
                "sfen 1+R+R+B1GG2/1SSNNLL2/2K6/9/9/9/9/7pp/7pk b 3Pb2g2sn2n2l10p 1"}) {
            final Table table = new Table(sfen);
            assertNotNull(sfen, table.getDeclaration());
            final Set<String> moves = HandMoves.legal(table);
            assertTrue(sfen, 1 < moves.size());
            assertTrue(sfen, moves.stream().allMatch(move -> move.matches("\\+[0-9]{4}[A-Z]{2}")));
        }
    }

    /** AI から読めない行が来ても、例外を出さずに無視すること */
    @Test
    public void brokenLineTest() {
        final HandGame game = game(0, HandStart.hirate());
        for (String line : List.of(",", ",,", "", ",T1")) {
            assertTrue(line, game.aiLine(line).isEmpty());
        }
        assertFalse(game.isFinished());
    }
}
