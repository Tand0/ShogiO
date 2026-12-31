package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.TableTest;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.*;

/**
 * StatusManager の再接続のテスト。
 * テスト用の将棋サーバ (ServerSocket) を立てて、本物のセレクターのスレッドで接続する
 */
public class StatusManagerReconnectTest {

    /** 接続や受信を待つ時間 (ミリ秒) */
    private static final int WAIT_MS = 5_000;

    /** テスト対象 */
    private StatusManager manager;

    /** StatusManager.run() を動かすスレッド */
    private Thread thread;

    /** テスト用の将棋サーバ */
    private ServerSocket server;

    /** GUI に送られたもの */
    private final List<Object> gui = new CopyOnWriteArrayList<>();

    /** 準備: テスト用のサーバを立てて、StatusManager のスレッドを起動する
     * @throws Exception 例外
     */
    @Before
    public void setUp() throws Exception {
        server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        server.setSoTimeout(WAIT_MS);
        manager = new StatusManager();
        manager.forGUI(gui::add);
        manager.setTFLiteManager(EngineTestUtil.HASH_TENSO);  // 終局後の悪手探しで使う (スレッドを起動する前に設定する)
        thread = new Thread(manager, "status-manager-test");
        thread.setDaemon(true);
        thread.start();
    }

    /** 後片付け
     * @throws Exception 例外
     */
    @After
    public void tearDown() throws Exception {
        thread.interrupt();
        server.close();
    }

    /** 接続要求を作る
     * @return 接続要求 (テスト用サーバへ、CSA 拡張モード、連続実行なし)
     */
    private MessageConnectRequest request() {
        return new MessageConnectRequest(
                "127.0.0.1", server.getLocalPort(),
                "test", "test",
                false, true,
                "default-1500-0", "*",
                false,
                1, 1, 1, 1);
    }

    /** 接続を受け付けて、最初の行 (LOGIN) を読む
     * @param socket 受け付けた接続
     * @return 最初の行
     * @throws Exception 例外
     */
    private String readLogin(Socket socket) throws Exception {
        socket.setSoTimeout(WAIT_MS);
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        // 行の終わりは LF だけ (CSA サーバプロトコル)。CR が混ざっていないことを見るため、1 文字ずつ読む
        final StringBuilder line = new StringBuilder();
        int ch;
        while (((ch = reader.read()) != -1) && (ch != '\n')) {
            line.append((char) ch);
        }
        assertEquals(-1, line.indexOf("\r"));
        return line.toString();
    }

    /** サーバ側から切断されたあとも、もう一度接続できること
     * (切断の処理で取り消された SelectionKey を触って、セレクターのスレッドが止まっていたため再接続できなかった)
     * @throws Exception 例外
     */
    @Test
    public void reconnectAfterServerCloseTest() throws Exception {
        manager.send(request());
        try (Socket first = server.accept()) {
            assertTrue(readLogin(first).startsWith("LOGIN test test"));
        } // サーバ側から切断する
        //
        // 切断の処理が終わるのを待ってから、もう一度接続する
        long limit = System.currentTimeMillis() + WAIT_MS;
        while (!gui.contains("socket closed by server") && (System.currentTimeMillis() < limit)) {
            Thread.sleep(10);
        }
        assertTrue("切断を検知していない: " + gui, gui.contains("socket closed by server"));
        Thread.sleep(200);
        assertTrue("セレクターのスレッドが止まっている", thread.isAlive());
        //
        manager.send(request());
        try (Socket second = server.accept()) {
            assertTrue(readLogin(second).startsWith("LOGIN test test"));
        }
    }

    /** keepAliveMs で警告が出ないようにテストの追加 */
    @Test
    public void keepAliveMsTest() {
        int keepAliveMs = 200;
        manager.keepAliveMs(keepAliveMs);
        Assert.assertEquals(keepAliveMs, manager.keepAliveMs());
        //
        keepAliveMs = 300;
        manager.keepAliveMs(keepAliveMs);
        Assert.assertEquals(keepAliveMs, manager.keepAliveMs());

    }

    /** 対局を待っている間は空の行を送り、対局が始まったら送らないこと
     * @throws Exception 例外
     */
    @Test
    public void keepAliveTest() throws Exception {
        assertTrue("30 秒以内に送ると反則になりうる", 30_000L < StatusManager.KEEP_ALIVE_MS);
        manager.keepAliveMs(200);
        manager.send(request());
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(WAIT_MS);
            final BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            final OutputStream out = socket.getOutputStream();
            assertTrue(reader.readLine().startsWith("LOGIN "));
            Thread.sleep(500);
            assertFalse("ログインが済む前に送っている", reader.ready());
            out.write("LOGIN:test OK\n".getBytes(StandardCharsets.UTF_8));
            assertTrue(reader.readLine().startsWith("%%GAME "));
            final long start = System.nanoTime();
            for (int i = 0; i < 3; i++) {
                assertEquals("", reader.readLine());
                out.write('\n');  // サーバも空の行を返す
            }
            assertTrue("間隔が短い", 500_000_000L < System.nanoTime() - start);
            assertFalse(gui.contains(">"));  // ログには出さない
            assertFalse(gui.contains("<"));
            //
            // 自分は後手。始まったら、相手が指すまで何も送らない
            out.write(("""
                    BEGIN Game_Summary
                    Game_ID:k
                    Name+:a
                    Name-:test
                    Your_Turn:-
                    BEGIN Time
                    Total_Time:600
                    END Time
                    END Game_Summary
                    """).getBytes(StandardCharsets.UTF_8));
            String line = reader.readLine();
            while (line.isEmpty()) {
                line = reader.readLine();
            }
            assertEquals("AGREE", line);
            out.write("START:k\n".getBytes(StandardCharsets.UTF_8));
            waitGui("<START:k");
            Thread.sleep(100);
            while (reader.ready()) {
                assertEquals("", reader.readLine());  // 始まる前に送った分
            }
            Thread.sleep(700);
            assertFalse("対局中に空の行を送っている", reader.ready());
        }
    }

    /** GUI に msg が届くまで待つ
     * @param msg 待つメッセージ
     * @throws Exception 例外
     */
    private void waitGui(String msg) throws Exception {
        long limit = System.currentTimeMillis() + WAIT_MS;
        while (!gui.contains(msg) && (System.currentTimeMillis() < limit)) {
            Thread.sleep(10);
        }
        assertTrue(msg + " が来ない: " + gui, gui.contains(msg));
    }

    /** 送信している間も受信を待つこと (OP_WRITE と一緒に OP_READ も立っていること)
     * @throws Exception 例外
     */
    @Test
    public void readWhileWritingTest() throws Exception {
        manager.send(request());
        try (Socket socket = server.accept()) {
            assertTrue(readLogin(socket).startsWith("LOGIN test test"));
            //
            // セレクターのスレッドで送信を積み、その直後のキーの状態を調べる
            final int[] ops = {-1};
            manager.send(new MessageRequest() {
                @Override
                public void run(StatusManager m) throws InterruptedException {
                    m.sendSocket("TEST\n");
                    for (SelectionKey key : m.selector.keys()) {
                        if (key.channel() instanceof SocketChannel) {
                            ops[0] = key.interestOps();
                        }
                    }
                    m.forGUI().send("checked");
                }
            });
            waitGui("checked");
            assertEquals(SelectionKey.OP_READ | SelectionKey.OP_WRITE, ops[0]);
        }
    }

    /** 終局の通知の直後に将棋サーバが切断しても、終局の処理が先に 1 回だけ行われ、そのあと再接続できること
     * @throws Exception 例外
     */
    @Test
    public void gameEndThenServerCloseTest() throws Exception {
        manager.send(request());
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(WAIT_MS);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = socket.getOutputStream();
            assertTrue(reader.readLine().startsWith("LOGIN test test"));
            write(out, "LOGIN:test OK");
            assertTrue(reader.readLine().startsWith("%%GAME"));
            write(out, "BEGIN Game_Summary", "Protocol_Version:1.2", "Game_ID:test",
                    "Name+:a", "Name-:test", "Your_Turn:-", "To_Move:+",
                    "BEGIN Time", "Time_Unit:1sec", "Total_Time:600", "END Time",
                    "END Game_Summary");
            assertEquals("AGREE", reader.readLine().trim());
            //
            // 対局を始めてすぐに終局を通知し、そのまま切断する (#LOSE と切断がほぼ同時に届く)
            write(out, "START:test", "%TORYO", "#RESIGN", "#WIN");
        }
        waitGui("close invokeMessageConnect()");
        Thread.sleep(500);  // 切断の通知が後から処理されるのを待つ
        //
        // 終局の処理は 1 回だけで、終局の行より先に接続が閉じられていないこと
        assertEquals(1, gui.stream().filter("close invokeMessageConnect()"::equals).count());
        assertTrue("終局の処理より先に閉じられた: " + gui,
                gui.contains(">LOGOUT") && !gui.contains("selector or socketChannel == null"));
        assertFalse("終了済みなのに切断の処理をした: " + gui, gui.contains("socket closed by server"));
        assertTrue("セレクターのスレッドが止まっている", thread.isAlive());
        //
        manager.send(request());
        try (Socket second = server.accept()) {
            assertTrue(readLogin(second).startsWith("LOGIN test test"));
        }
    }

    /** 入玉宣言できる局面で自分の手番になったら、考えずに宣言すること (24 点法)。
     * 先手も後手も 24 ～ 30 点は %HIKIWAKE、31 点以上は %KACHI
     * @throws Exception 例外
     */
    @Test
    public void declarationTest() throws Exception {
        for (int side = 0; side <= 1; side++) {
            for (int point : new int[]{24, 30, 31}) {
                final boolean win = 31 <= point;
                gui.clear();
                manager.send(request());
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(WAIT_MS);
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    OutputStream out = socket.getOutputStream();
                    assertTrue(reader.readLine().startsWith("LOGIN test test"));
                    write(out, "LOGIN:test OK");
                    assertTrue(reader.readLine().startsWith("%%GAME"));
                    write(out, "BEGIN Game_Summary", "Declaration:Jishogi 24",
                            "Your_Turn:" + ((side == 0) ? "+" : "-"),
                            "BEGIN Time", "Time_Unit:1sec", "Total_Time:600", "END Time",
                            "BEGIN Position");
                    write(out, TableTest.declarationPosition(side, point).toArray(new String[0]));
                    write(out, "END Position", "END Game_Summary");
                    assertEquals("AGREE", reader.readLine().trim());
                    write(out, "START:test");
                    final String expected = win ? "%KACHI" : "%HIKIWAKE";
                    assertEquals("side=" + side + " point=" + point, expected, reader.readLine().trim());
                    //
                    // 終局の通知で対局が終わること
                    write(out, expected + ",T1", "#JISHOGI", win ? "#WIN" : "#DRAW");
                    assertEquals("LOGOUT", reader.readLine().trim());
                }
                waitGui("close invokeMessageConnect()");
            }
        }
    }

    /** 接続要求を作る
     * @param ip 宛先
     * @param port ポート番号
     * @param looping 連続実行なら true
     * @return 接続要求
     */
    private static MessageConnectRequest request(String ip, int port, boolean looping) {
        return new MessageConnectRequest(ip, port, "test", "test", false, false, "default-1500-0", "*", looping,
                1, 1, 1, 1);
    }

    /** GUI に msg が届いた回数
     * @param msg メッセージ
     * @return 回数
     */
    private long count(Object msg) {
        return gui.stream().filter(msg::equals).count();
    }

    /** GUI に例外が届くまで待つ
     * @param type 例外の種類
     * @throws Exception 例外
     */
    private void waitException(Class<? extends Exception> type) throws Exception {
        final long limit = System.currentTimeMillis() + WAIT_MS;
        while (gui.stream().noneMatch(type::isInstance) && (System.currentTimeMillis() < limit)) {
            Thread.sleep(10);
        }
        assertTrue(type + " が来ない: " + gui, gui.stream().anyMatch(type::isInstance));
    }

    /** テスト用のサーバに、もう一度接続できること
     * @throws Exception 例外
     */
    private void assertConnectable() throws Exception {
        manager.send(request());
        try (Socket socket = server.accept()) {
            assertTrue(readLogin(socket).startsWith("LOGIN test test"));
        }
        assertTrue(thread.isAlive());
    }

    /** 接続を受け付けて、対局を始める (自分は後手)
     * @param totalTime Total_Time の値
     * @return 接続
     * @throws Exception 例外
     */
    private Socket startGame(String totalTime) throws Exception {
        final Socket socket = server.accept();
        readLogin(socket);
        write(socket.getOutputStream(), "LOGIN:test OK", "BEGIN Game_Summary", "Game_ID:k", "Your_Turn:-",
                "BEGIN Time", "Time_Unit:1sec", "Total_Time:" + totalTime, "END Time", "END Game_Summary",
                "START:k");
        return socket;
    }

    /** 名前を引けない宛先や、範囲外のポート番号でも、セレクターのスレッドが止まらず、つなぎ直せること
     * @throws Exception 例外
     */
    @Test
    public void badAddressTest() throws Exception {
        manager.send(request("no-such-host.invalid", 4081, true));
        waitException(UnresolvedAddressException.class);
        manager.send(request("127.0.0.1", 70_000, true));
        waitException(IllegalArgumentException.class);
        assertConnectable();
    }

    /** サーバから盤の外の指し手が来ても、セレクターのスレッドが止まらず、つなぎ直せること
     * @throws Exception 例外
     */
    @Test
    public void badLineTest() throws Exception {
        manager.send(request());
        try (Socket socket = startGame("600")) {
            write(socket.getOutputStream(), "+RESIGN");
            waitException(ArrayIndexOutOfBoundsException.class);
        }
        assertConnectable();
    }

    /** 接続を断られたら、待ち時間を無限に戻すこと (残っていると、10 秒後に手を選ぼうとしてスレッドが止まる)。
     * 1 度もログインできていないので、連続実行でもつなぎに行かないこと
     * @throws Exception 例外
     */
    @Test
    public void refusedTest() throws Exception {
        final int port;
        try (ServerSocket closed = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = closed.getLocalPort();
        }
        manager.reconnectWaitMs(50);
        manager.send(request("127.0.0.1", port, true));
        waitException(ConnectException.class);
        Thread.sleep(300);
        assertEquals(0, count("reconnect invokeMessageConnect()"));
        final Field f = StatusManager.class.getDeclaredField("targetTime");
        f.setAccessible(true);
        assertEquals(0L, f.getLong(manager));
        assertConnectable();
    }

    /** 対局中に異常な切断 (RST) をされても、終局の処理をして、連続実行なら再接続すること
     * @throws Exception 例外
     */
    @Test
    public void resetTest() throws Exception {
        manager.send(request("127.0.0.1", server.getLocalPort(), true));
        try (Socket socket = startGame("600")) {
            waitGui("<START:k");
            socket.setSoLinger(true, 0);  // close() で RST を送る
        }
        try (Socket second = server.accept()) {
            assertTrue(readLogin(second).startsWith("LOGIN test test"));
        }
        assertEquals(1, count("close invokeMessageConnect()"));
        assertTrue(thread.isAlive());
    }

    /** 再接続を断られても、間をあけて、サーバが戻るまでつなぎに行くこと。切断の要求が来たら止めること
     * @throws Exception 例外
     */
    @Test
    public void reconnectRetryTest() throws Exception {
        manager.reconnectWaitMs(0, 100);
        final int port = server.getLocalPort();
        manager.send(request("127.0.0.1", port, true));
        Socket socket = startGame("600");
        waitGui("<START:k");
        server.close();
        socket.close();
        final long limit = System.currentTimeMillis() + WAIT_MS;
        while ((count("reconnect invokeMessageConnect()") < 3) && (System.currentTimeMillis() < limit)) {
            Thread.sleep(10);
        }
        assertTrue("続けてつなぎに行かない: " + gui, 3 <= count("reconnect invokeMessageConnect()"));
        //
        // サーバが戻ったら、つながること
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.setSoTimeout(WAIT_MS);
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        socket = startGame("600");
        //
        // もう一度止めて、待っている間に切断の要求を送る
        server.close();
        socket.close();
        Thread.sleep(500);
        manager.send(new MessageConnectCloseRequest());
        Thread.sleep(200);
        final long before = count("reconnect invokeMessageConnect()");
        Thread.sleep(500);
        assertEquals(before, count("reconnect invokeMessageConnect()"));
        final List<Object> screen = gui.stream().filter(ConnectionResponse.class::isInstance).toList();
        assertEquals("画面が点いたままになる", new ConnectionResponse(false), screen.getLast());
    }

    /** 接続がすぐに終わったとき (OP_CONNECT の通知が来ない) も、ログインすること
     * @throws Exception 例外
     */
    @Test
    public void connectImmediatelyTest() throws Exception {
        final StatusManager quick = new StatusManager() {
            @Override
            boolean startConnect(SocketChannel ch, SocketAddress address) throws IOException {
                ch.configureBlocking(true);
                final boolean result = ch.connect(address);
                ch.configureBlocking(false);
                return result;
            }
        };
        quick.forGUI(gui::add);
        final Thread t = new Thread(quick, "status-manager-quick");
        t.setDaemon(true);
        t.start();
        quick.send(request());
        try (Socket socket = server.accept()) {
            assertTrue(readLogin(socket).startsWith("LOGIN test test"));
            write(socket.getOutputStream(), "LOGIN:test OK");
            waitGui("<LOGIN:test OK");
        }
        t.interrupt();
        t.join(WAIT_MS);
        assertFalse(t.isAlive());
    }

    /** 割り込まれたら、接続とセレクターを閉じて終わり、その後に送っても例外にならないこと
     * @throws Exception 例外
     */
    @Test
    public void closeSelectorTest() throws Exception {
        manager.send(request());
        try (Socket socket = server.accept()) {
            readLogin(socket);
            thread.interrupt();
            thread.join(WAIT_MS);
            assertFalse(thread.isAlive());
            assertFalse(manager.selector.isOpen());
            assertEquals("接続が残っている", -1, socket.getInputStream().read());
        }
        manager.send(request());
    }

    /** GUI の指示で例外が起きても、将棋サーバとの接続を閉じず、次の指示も処理すること
     * @throws Exception 例外
     */
    @Test
    public void guiExceptionTest() throws Exception {
        manager.send(request());
        try (Socket socket = server.accept()) {
            readLogin(socket);
            manager.send(new MessageRequest() {
                @Override
                public void run(StatusManager m) {
                    throw new IllegalStateException("test");
                }
            });
            manager.send(new MessageRequest() {
                @Override
                public void run(StatusManager m) throws InterruptedException {
                    m.sendSocket("NEXT\n");
                }
            });
            assertEquals("NEXT", readLogin(socket));
        }
    }

    /** 短いメッセージをすぐに送る設定 (TCP_NODELAY) で接続すること
     * @throws Exception 例外
     */
    @Test
    public void tcpNoDelayTest() throws Exception {
        manager.send(request());
        try (Socket socket = server.accept()) {
            readLogin(socket);
            manager.send(new MessageRequest() {
                @Override
                public void run(StatusManager m) throws InterruptedException {
                    for (SelectionKey key : m.selector.keys()) {
                        try {
                            m.forGUI().send("nodelay="
                                    + ((SocketChannel) key.channel()).getOption(StandardSocketOptions.TCP_NODELAY));
                        } catch (IOException e) {
                            m.forGUI().send(e);
                        }
                    }
                }
            });
            waitGui("nodelay=true");
        }
    }

    /** エンジンの時計が、今の時刻から始まり、戻らずに進むこと
     * @throws Exception 例外
     */
    @Test
    public void clockTest() throws Exception {
        assertEquals(System.currentTimeMillis(), EngineClock.now(), 1_000.0);
        final long start = EngineClock.now();
        Thread.sleep(50);
        final long diff = EngineClock.now() - start;
        assertTrue("diff=" + diff, (49 <= diff) && (diff < WAIT_MS));
    }

    /** テスト用サーバから行を送る
     * @param out 出力先
     * @param lines 送る行
     * @throws Exception 例外
     */
    private void write(OutputStream out, String... lines) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
