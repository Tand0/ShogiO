package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.TableTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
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
        return reader.readLine();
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
                    m.sendSocket("TEST\r\n");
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
