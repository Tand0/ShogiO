package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * 通信、エンジン、GUI のスレッドの間の受け渡しのテスト
 */
public class StatusManagerThreadTest {

    /** 待つ時間の上限 (ミリ秒) */
    private static final int WAIT_MS = 10_000;

    /** 推論が呼ばれた回数 */
    private final AtomicLong count = new AtomicLong();

    /** 探索エンジンの推論を止めておくための門 (null なら止めない) */
    private volatile CountDownLatch engineGate;

    /** GUI に送られたもの */
    private final List<Object> gui = new CopyOnWriteArrayList<>();

    /** テスト対象 */
    private StatusManager manager;

    /** 状態管理のスレッド */
    private Thread thread;

    /** テスト用の将棋サーバ */
    private ServerSocket server;

    /** 将棋サーバ側の接続 */
    private Socket socket;

    /** 将棋サーバ側の読み込み */
    private BufferedReader reader;

    /** 将棋サーバに届いたログインの行 */
    private String login;

    /** テストの前から動いていたスレッド */
    private Set<Thread> before;

    /** 準備
     * @throws Exception 例外
     */
    @Before
    public void setUp() throws Exception {
        before = Thread.getAllStackTraces().keySet();
        server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        server.setSoTimeout(WAIT_MS);
        manager = new StatusManager();
        manager.forGUI(gui::add);
        manager.setDatabase(k -> null);
        manager.setTFLiteManager(table -> {
            count.incrementAndGet();
            try {
                final CountDownLatch gate = engineGate;
                if ((gate != null) && Thread.currentThread().getName().startsWith("engine_explorer")) {
                    gate.await();
                }
                Thread.sleep(2);  // 実際の推論のように時間をかける (先読みがすぐに上限に達しないように)
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return EngineTestUtil.HASH_TENSO.runCompiledModel(table);
        });
    }

    /** 後片付け
     * @throws Exception 例外
     */
    @After
    public void tearDown() throws Exception {
        if (thread != null) {
            thread.interrupt();
        }
        if (socket != null) {
            socket.close();
        }
        server.close();
    }

    /** 条件が成り立つまで待つ
     * @param text 成り立たなかったときの説明
     * @param condition 条件
     * @throws Exception 例外
     */
    private void waitFor(String text, BooleanSupplier condition) throws Exception {
        final long limit = System.currentTimeMillis() + WAIT_MS;
        while (!condition.getAsBoolean() && (System.currentTimeMillis() < limit)) {
            Thread.sleep(10);
        }
        assertTrue(text + ": " + gui, condition.getAsBoolean());
    }

    /** 将棋サーバから行を送る
     * @param lines 行
     * @throws Exception 例外
     */
    private void write(String... lines) throws Exception {
        socket.getOutputStream().write((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** 状態管理が指した手を読む
     * @return 手
     * @throws Exception 例外
     */
    private String readMove() throws Exception {
        String line = reader.readLine();
        while ((line != null) && !line.startsWith("+")) {
            line = reader.readLine();
        }
        assertNotNull(line);
        return line;
    }

    /** 対局を始めて、先手で初手を指すところまで進める
     * @throws Exception 例外
     */
    private void startGame() throws Exception {
        thread = new Thread(manager, "status-manager-test");
        thread.setDaemon(true);
        thread.start();
        manager.send(new MessageConnectRequest("127.0.0.1", server.getLocalPort(), "test", "secret",
                false, false, "default-1500-0", "*", false, 300_000, 25, 4, 20));
        socket = server.accept();
        socket.setSoTimeout(WAIT_MS);
        reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        login = reader.readLine();
        write("LOGIN:test OK", "BEGIN Game_Summary", "Game_ID:k", "Your_Turn:+", "BEGIN Time",
                "Time_Unit:1sec", "Total_Time:600", "END Time", "END Game_Summary", "START:k");
        write(readMove() + ",T1");
    }

    /** このテストで増えた、まだ動いているエンジンのスレッド
     * @return スレッドの名前
     */
    private List<String> engineThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> !before.contains(t) && t.isAlive() && t.getName().startsWith("engine_"))
                .map(Thread::getName).sorted().collect(Collectors.toList());
    }

    /** GUI とエンジンに渡した棋譜は、その後に対局が進んでも変わらないこと */
    @Test
    public void copyListTest() {
        final List<TableInfo> list = new ArrayList<>(List.of(new TableInfo(new Table(null, 0))));
        final EngineKifuResponse kifu = new EngineKifuResponse(list);
        final EngineRequest request = new EngineRequest(null, 1, list, false, 0);
        list.add(list.getFirst());
        assertEquals(1, kifu.displayList().size());
        assertEquals(1, request.addTableList().size());
    }

    /** 対局中はボタンからエンジンを動かさないこと。対局の始まりと終わりを GUI に知らせること。
     * 終局したら先読みをやめ、終わったらエンジンのスレッドも終わること
     * @throws Exception 例外
     */
    @Test
    public void gameTest() throws Exception {
        startGame();
        waitFor("先読みを始めない", () -> 20 < count.get());
        assertTrue(gui.contains(new GameStateResponse(true)));
        // サーバには本当のパスワードを送り、ログには出さないこと
        assertEquals("LOGIN test secret", login);
        assertTrue(gui.contains(">LOGIN test ***"));
        assertTrue(gui.stream().noneMatch(x -> String.valueOf(x).contains("secret")));
        assertFalse(gui.contains(new GameStateResponse(false)));
        //
        manager.send(new MessageManualRequest(new OldNewTable(null, new Table(null, 0)), "engine_explorer_puct"));
        waitFor("断らない", () -> gui.contains(StatusManager.MANUAL_ENGINE_NG));
        assertTrue(gui.stream().noneMatch(x -> String.valueOf(x).startsWith("manual engine=")));
        //
        // 相手の手番のまま終局する
        write("%TORYO", "#RESIGN", "#WIN");
        waitFor("終局を知らせない", () -> gui.contains(new GameStateResponse(false)));
        waitFor("終局の処理が終わらない",
                () -> gui.stream().anyMatch(x -> String.valueOf(x).startsWith(StatusManager.BAD_MOVE_CHECK_FINISHED)));
        Thread.sleep(300);  // 終わりかけの推論を待つ
        final long now = count.get();
        Thread.sleep(500);
        assertEquals("終局しても先読みを続けている", now, count.get());
        //
        // 終局した後は、ボタンで動かせること
        manager.send(new MessageManualRequest(new OldNewTable(null, new Table(null, 0)), "engine_random"));
        waitFor("動かせない", () -> gui.stream().anyMatch(x -> String.valueOf(x).startsWith("manual engine=")));
        //
        assertEquals(5, engineThreads().size());
        thread.interrupt();
        waitFor("スレッドが残っている", () -> engineThreads().isEmpty());
        assertFalse(thread.isAlive());
    }

    /** 終局しても、エンジンが止まりきるまでは、終局を GUI に知らせず (ボタンを押せないまま)、
     * ボタンの要求も断ること。止まったら知らせて、ボタンで動かせること
     * @throws Exception 例外
     */
    @Test
    public void waitEngineIdleTest() throws Exception {
        startGame();
        waitFor("先読みを始めない", () -> 20 < count.get());
        final CountDownLatch gate = new CountDownLatch(1);
        engineGate = gate;
        try {
            Thread.sleep(200);  // 推論の途中で止まるのを待つ
            write("%TORYO", "#RESIGN", "#WIN");
            waitFor("終局の処理が終わらない",
                    () -> gui.stream().anyMatch(x -> String.valueOf(x).startsWith(StatusManager.BAD_MOVE_CHECK_FINISHED)));
            final MessageManualRequest request = new MessageManualRequest(
                    new OldNewTable(null, new Table(null, 0)), "engine_random");
            manager.send(request);
            waitFor("断らない", () -> gui.contains(StatusManager.MANUAL_ENGINE_NG));
            assertFalse("止まる前に知らせた", gui.contains(new GameStateResponse(false)));
            //
            engineGate = null;
            gate.countDown();
            waitFor("終局を知らせない", () -> gui.contains(new GameStateResponse(false)));
            manager.send(request);
            waitFor("動かせない", () -> gui.stream().anyMatch(x -> String.valueOf(x).startsWith("manual engine=")));
            assertEquals(1, gui.stream().filter(x -> x.equals(new GameStateResponse(false))).count());
        } finally {
            gate.countDown();
        }
    }

    /** 対局中にメモリが足りなくなっても、スレッドは止まらず、接続も閉じず、その手番を 1 回だけ指すこと
     * @throws Exception 例外
     */
    @Test
    public void outOfMemoryTest() throws Exception {
        startGame();
        waitFor("先読みを始めない", () -> 20 < count.get());
        // 相手の手を反映した所、手を選んだ所、手を送る所で、1 回ずつ失敗させる
        final Set<String> failed = new java.util.concurrent.ConcurrentSkipListSet<>();
        manager.forGUI(x -> {
            gui.add(x);
            final String text = String.valueOf(x);
            final String place = (x instanceof EngineKifuResponse) ? "kifu"
                    : text.startsWith("engine=") ? "engine" : text.startsWith(">+") ? "send" : null;
            if ((place != null) && failed.add(place)) {
                throw new OutOfMemoryError("test " + place);
            }
        });
        write("-3334FU,T1");
        waitFor("思考を要求しない", () -> gui.stream().anyMatch(x -> String.valueOf(x).startsWith("out of memory")));
        // 考える時間が過ぎたことにする
        manager.send(new MessageRequest() {
            @Override
            public void run(StatusManager m) throws InterruptedException {
                m.invokeEngine(null, true);
            }
        });
        final String move = readMove();
        assertEquals(Set.of("kifu", "engine", "send"), failed);
        socket.setSoTimeout(500);
        try {
            assertFalse("2 回指した", reader.readLine().startsWith("+"));
        } catch (java.net.SocketTimeoutException e) {
            // 何も来ない (正しい)
        }
        socket.setSoTimeout(WAIT_MS);
        final Table now = new Table(new Table(new Table(null, 0), Table.changeTeStringToInt("+2726FU")),
                Table.changeTeStringToInt("-3334FU"));
        final Table next = new Table(now, Table.changeTeStringToInt(move));
        assertTrue("合法手でない: " + move, now.createChild().stream().anyMatch(x -> x.table.equals(next)));
        assertTrue(thread.isAlive());
    }

    /** ダメな手の一覧は、読んでいる途中で追加されても壊れないこと */
    @Test
    public void badTableSetTest() {
        final Set<TableInfo> set = manager.topObBadTeTableSet();
        final Table root = new Table(null, 0);
        final List<TableInfo> children = new ArrayList<>(root.createChild());
        set.add(children.get(0));
        set.add(children.get(1));
        int read = 0;
        for (TableInfo ignored : set) {
            set.add(children.get(2 + read));
            read++;
            if (10 < read) {
                break;
            }
        }
        assertTrue(2 <= read);
    }

    /** 先読みの途中で状態管理が終わっても、エンジンのスレッドが残らないこと
     * @throws Exception 例外
     */
    @Test
    public void quitWhilePonderTest() throws Exception {
        startGame();
        waitFor("先読みを始めない", () -> 20 < count.get());
        thread.interrupt();
        waitFor("スレッドが残っている", () -> engineThreads().isEmpty());
    }

    /** ファイルの読み書きは、種類ごとの専用のスレッドで頼まれた順に行い、結果は GUI に渡すこと。
     * 選んだファイルに時間がかかっても、対局の棋譜の保存は待たないこと。終わった後に頼まれた保存も捨てないこと
     * @throws Exception 例外
     */
    @Test
    public void fileRequestTest() throws Exception {
        thread = new Thread(manager, "status-manager-test");
        thread.setDaemon(true);
        thread.start();
        final CountDownLatch gate = new CountDownLatch(1);
        final List<String> result = new ArrayList<>();
        manager.send(new MessageFileRequest<>(true, () -> {
            assertTrue(gate.await(WAIT_MS, TimeUnit.MILLISECONDS));
            throw new IOException(Thread.currentThread().getName());
        }, x -> result.add("NG"), e -> result.add(e.getMessage())));
        for (int i = 0; i < 2; i++) {
            final int n = i;
            manager.send(new MessageFileRequest<>(false, () -> Thread.currentThread().getName() + n,
                    result::add, e -> result.add("NG")));
        }
        runGuiTask(1);
        runGuiTask(2);
        assertEquals(List.of("kifu_file0", "kifu_file1"), result);
        gate.countDown();
        runGuiTask(3);
        assertEquals("document_file", result.getLast());
        //
        thread.interrupt();
        thread.join(WAIT_MS);
        manager.send(new MessageFileRequest<>(false, () -> "last", result::add, e -> result.add("NG")));
        runGuiTask(4);
        assertEquals("last", result.getLast());
        waitFor("ファイルのスレッドが残っている", () -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(t -> !before.contains(t) && t.getName().endsWith("_file")));
    }

    /** n 番目に届いた、GUI のスレッドで動かす処理を動かす
     * @param n 何番目か
     * @throws Exception 例外
     */
    private void runGuiTask(int n) throws Exception {
        waitFor("結果が届かない", () -> n <= gui.stream().filter(GuiTask.class::isInstance).count());
        gui.stream().filter(GuiTask.class::isInstance).map(GuiTask.class::cast).toList().get(n - 1).task().run();
    }

    /** メモリが足りないと知らされるたびに、最大局面数を 2 割ずつ減らし、10% より減らさないこと。
     * 設定し直しても、減らした割合が残ること
     * @throws Exception 例外
     */
    @Test
    public void lowMemoryTest() throws Exception {
        thread = new Thread(manager, "status-manager-test");
        thread.setDaemon(true);
        thread.start();
        waitFor("始まらない", () -> manager.explorer() != null);
        manager.explorer().maxTableFactory(100_000);
        for (int i = 0; i < 20; i++) {
            manager.send(new MessageLowMemory());
        }
        manager.send(new MessageRequest() {
            @Override
            public void run(StatusManager m) {
                gui.add("end");
            }
        });
        waitFor("終わらない", () -> gui.contains("end"));
        final List<Object> messages = gui.stream().filter(x -> x.toString().startsWith("memory low")).toList();
        assertEquals("memory low: max table=80000", messages.getFirst());
        assertEquals("memory low: max table=64000", messages.get(1));
        assertEquals("memory low: max table=10000", messages.getLast());
        assertEquals(11, messages.size());  // 下限になったら、もう知らせない
        manager.explorer().maxTableFactory(50_000);
        assertEquals(5_000, manager.explorer().maxTableFactory());
    }

    /** エンジンで例外が起きても、知らせて応答し、次の要求も処理すること
     * @throws Exception 例外
     */
    @Test
    public void engineErrorTest() throws Exception {
        final EngineRequest request =
                new EngineRequest(gui::add, 1, List.of(new TableInfo(new Table(null, 0))), false, 0);
        final Engine engine = new Engine() {
            @Override
            public String getEngineId() {
                return "engine_error";
            }

            @Override
            public void createNow(EngineRequest r) {
                throw new IllegalStateException("test");
            }

            @Override
            protected void ponder(EnginePonder p) {
                throw new IllegalStateException("ponder");
            }
        };
        final Thread t = new Thread(engine, engine.getEngineId());
        t.setDaemon(true);
        t.start();
        for (int i = 1; i <= 2; i++) {
            final int responses = i;
            engine.send(request);
            waitFor("応答が無い", () -> gui.stream().filter(EngineResponse.class::isInstance).count() == responses);
            engine.send(new EnginePonder(request.addTableList(), 1));
            Thread.sleep(50);
        }
        assertEquals(2, gui.stream().filter(x -> (x instanceof GUIMessage m) && m.message().contains("engine_error")).count());
        engine.quit();
        t.join(WAIT_MS);
        assertFalse(t.isAlive());
    }

    /** 手を送った後に、同じ手番の応答や時間切れが来ても、2 回目を送らないこと
     * @throws Exception 例外
     */
    @Test
    @SuppressWarnings("unchecked")
    public void sendOnceTest() throws Exception {
        final EnginePnDn mate = new EnginePnDn();
        manager.addEngineStatusList(mate, true);
        final Table root = new Table(null, 0);
        final Field list = StatusManager.class.getDeclaredField("allTableList");
        list.setAccessible(true);
        ((List<TableInfo>) list.get(manager)).add(new TableInfo(root));
        final Field turn = StatusManager.class.getDeclaredField("engineTurn");
        turn.setAccessible(true);
        turn.setInt(manager, 1);  // この手番で考えさせている
        final EngineResponse response = new EngineResponse(1, root,
                new Table(root, Table.changeTeStringToInt("+7776FU")), EnginePnDn.class, null, 1f);
        //
        manager.invokeEngine(null, true);
        mate.setNow(response);  // 停止の合図が処理される前に、応答が届いた
        manager.invokeEngine(response, false);
        manager.invokeEngine(null, true);
        assertEquals(1, gui.stream().filter(x -> String.valueOf(x).startsWith("engine=")).count());
        mate.quit();
    }
}
