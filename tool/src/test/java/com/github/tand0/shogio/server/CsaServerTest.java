package com.github.tand0.shogio.server;

import com.github.tand0.shogio.util.Table;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** {@link CsaServer} のテスト (本物のソケットで、2 人のクライアントを指させる) */
public class CsaServerTest {
    /** 記録を置くフォルダ */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** サーバ */
    private CsaServer server;

    /** ポート */
    private int port;

    /**
     * サーバを動かす
     * @throws IOException 動かせない場合
     */
    @Before
    public void setUp() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        server = new CsaServer(port, folder.getRoot().toPath(), "test", 256);
        server.start();
    }

    /** サーバを止める */
    @After
    public void tearDown() {
        server.close();
    }

    /** テスト用のクライアント */
    private final class Client implements Closeable {
        /** 接続 */
        final Socket socket;
        /** 読み込み */
        final BufferedReader in;
        /** 書き込み */
        final Writer out;
        /** 読んだ行 */
        final List<String> lines = new ArrayList<>();

        /**
         * つなぐ
         * @throws IOException つなげない場合
         */
        Client() throws IOException {
            socket = new Socket("localhost", port);
            socket.setSoTimeout(5000);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
        }

        /**
         * 1 行送る (ShogiO と同じく CRLF で送る)
         * @param line 行
         * @throws IOException 送れない場合
         */
        void send(String line) throws IOException {
            out.write(line + "\r\n");
            out.flush();
        }

        /**
         * 決まった行が来るまで読む
         * @param prefix 行の先頭
         * @return 来た行
         * @throws IOException 来ない場合
         */
        String until(String prefix) throws IOException {
            String line;
            while ((line = in.readLine()) != null) {
                lines.add(line);
                if (line.startsWith(prefix)) {
                    return line;
                }
            }
            throw new IOException("来ません: " + prefix + " " + lines);
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /**
     * 2 人をログインさせ、START まで進める
     * @param game 対局名
     * @param black 先手
     * @param white 後手
     * @throws IOException 進められない場合
     */
    private void startGame(String game, Client black, Client white) throws IOException {
        black.send("LOGIN a " + game + "-B,x");
        assertEquals("LOGIN:a OK", black.until("LOGIN:"));
        white.send("LOGIN b " + game + "-W,x");
        assertEquals("LOGIN:b OK", white.until("LOGIN:"));
        black.until("END Game_Summary");
        white.until("END Game_Summary");
        black.send("AGREE");
        white.send("AGREE");
        assertTrue(black.until("START:").startsWith("START:test+" + game + "+a+b+"));
        white.until("START:");
    }

    /**
     * 終わった対局の棋譜を読む
     * @return 棋譜
     * @throws Exception 読めない場合
     */
    private String kifu() throws Exception {
        final Path file = server.pollFinished(5, TimeUnit.SECONDS);
        assertNotNull(file);
        return Files.readString(file);
    }

    /** 開始局面から指し、投了で終わる。コメントは '** として棋譜に残る */
    @Test
    public void toryoTest() throws Exception {
        server.setOpening("t1-600-0", "+7776FU-3334FU");
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t1-600-0", a, b);
            assertTrue(a.lines.contains("Your_Turn:+"));
            assertTrue(b.lines.contains("Your_Turn:-"));
            assertTrue(a.lines.contains("To_Move:+"));
            assertTrue(a.lines.contains("Total_Time:600"));
            assertTrue(a.lines.contains("-3334FU,T1"));
            a.send("+2726FU,'* 30 2g2f");
            assertEquals("+2726FU,T0", a.until("+2726FU"));
            assertEquals("+2726FU,T0", b.until("+2726FU"));
            b.send("%TORYO");
            a.until("#RESIGN");
            assertEquals("#WIN", a.until("#"));
            b.until("#RESIGN");
            assertEquals("#LOSE", b.until("#"));
            a.send("LOGOUT");
            assertEquals("LOGOUT:completed", a.until("LOGOUT:"));
        }
        final String csa = kifu();
        assertTrue(csa.startsWith("V2\nN+a\nN-b\n"));
        assertTrue(csa.contains("'buoy game starting with 2 moves\n+7776FU\nT1\n-3334FU\nT1\n"));
        assertTrue(csa.contains("+2726FU\nT0\n'** 30 2g2f\n%TORYO\n"));
        assertTrue(csa.contains("'summary:toryo:a win:b lose"));
        assertFalse(csa.contains("0x"));
    }

    /** 反則の手を指した側の負け */
    @Test
    public void illegalMoveTest() throws Exception {
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t2-600-0", a, b);
            a.send("+7775FU");
            a.until("#ILLEGAL_MOVE");
            assertEquals("#LOSE", a.until("#"));
            assertEquals("#WIN", b.until("#WIN"));
        }
        assertTrue(kifu().contains("'summary:illegal move:a lose:b win"));
    }

    /** 指さないまま持ち時間が切れると負け */
    @Test
    public void timeUpTest() throws Exception {
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t3-1-0", a, b);
            a.until("#TIME_UP");
            assertEquals("#LOSE", a.until("#"));
            assertEquals("#WIN", b.until("#WIN"));
        }
        assertTrue(kifu().contains("'summary:time up:a lose:b win"));
    }

    /** 加算がある対局では、指すたびに自分の残り時間が増え、使い切ると負け */
    @Test
    public void incrementTest() throws Exception {
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t9-1-2F", a, b);
            assertTrue(a.lines.contains("Total_Time:1"));
            assertTrue(a.lines.contains("Byoyomi:0"));
            assertTrue(a.lines.contains("Increment:2"));
            a.send("+7776FU");
            b.until("+7776FU");
            b.send("-3334FU");
            a.until("-3334FU");
            Thread.sleep(1500);  // 加算が無ければ (残り 1 秒) 時間切れになる
            a.send("+2726FU");
            assertEquals("+2726FU,T1", b.until("+2726FU"));
            b.until("#TIME_UP");  // 後手は残り 3 秒を使い切る
            assertEquals("#LOSE", b.until("#"));
            assertEquals("#WIN", a.until("#WIN"));
        }
        assertTrue(kifu().contains("'summary:time up:a win:b lose"));
    }

    /** 開始局面までの手も、1 秒使って加算をもらったものとして数える (アプリと中継の数え方に合わせる) */
    @Test
    public void openingIncrementTest() throws Exception {
        server.setOpening("t10-1-2F", "+7776FU-3334FU");
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t10-1-2F", a, b);
            Thread.sleep(1500);  // 残りは 1 - 1 + 2 = 2 秒。加算を数えないと時間切れになる
            a.send("+2726FU");
            assertEquals("+2726FU,T1", b.until("+2726FU"));
            b.send("%TORYO");
            a.until("#WIN");
        }
        assertTrue(kifu().contains("'summary:toryo:a win:b lose"));
    }

    /** 同じ局面が 4 回出たら千日手で引き分け */
    @Test
    public void sennichiteTest() throws Exception {
        final List<String> loop = List.of("+5958OU", "-5152OU", "+5859OU", "-5251OU");
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t4-600-0", a, b);
            for (int i = 0; i < 12; i++) {
                final String move = loop.get(i % 4);
                ((i % 2 == 0) ? a : b).send(move);
                a.until(move);
                b.until(move);
            }
            a.until("#SENNICHITE");
            assertEquals("#DRAW", a.until("#"));
            b.until("#SENNICHITE");
        }
        assertTrue(kifu().contains("'summary:sennichite:a draw:b draw"));
    }

    /** 手番でないときに来た手は、手番が来てから処理する */
    @Test
    public void deferredTest() throws Exception {
        try (Client a = new Client(); Client b = new Client()) {
            startGame("t5-600-0", a, b);
            b.send("-3334FU");  // まだ先手の手番
            a.send("+7776FU");
            assertEquals("+7776FU,T0", a.until("+"));
            assertEquals("-3334FU,T0", a.until("-"));
            a.send("%TORYO");
            b.until("#WIN");
        }
        assertTrue(kifu().contains("+7776FU\nT0\n-3334FU\nT0\n%TORYO\n"));
    }

    /** 対局中に切れた側の負け */
    @Test
    public void disconnectTest() throws Exception {
        try (Client a = new Client()) {
            final Client b = new Client();
            startGame("t6-600-0", a, b);
            b.close();
            assertEquals("#WIN", a.until("#WIN"));
        }
        assertTrue(kifu().contains("'summary:abnormal:a win:b lose"));
    }

    /** パスワードの形が違うとログインできない */
    @Test
    public void loginIncorrectTest() throws Exception {
        try (Client a = new Client(); Client b = new Client()) {
            a.send("LOGIN a nopass");
            assertEquals("LOGIN:incorrect", a.until("LOGIN:"));
            b.send("LOGIN b noTime-B,x");
            assertEquals("LOGIN:incorrect", b.until("LOGIN:"));
        }
    }

    /** 合法手だけを通す */
    @Test
    public void nextTableTest() {
        final Table hirate = new Table(null, 0);
        assertNotNull(CsaServer.nextTable(hirate, "+7776FU"));
        assertNull(CsaServer.nextTable(hirate, "+7775FU"));  // 2 マス進めない
        assertNull(CsaServer.nextTable(hirate, "-3334FU"));  // 手番が違う
        assertNull(CsaServer.nextTable(hirate, "+7776KY"));  // 駒が違う
        assertNull(CsaServer.nextTable(hirate, "+0055FU"));  // 持っていない駒は打てない
        assertNull(CsaServer.nextTable(hirate, "%TORYO"));
        assertThrows(IllegalArgumentException.class, () -> server.setOpening("x-1-0", "+7775FU"));
    }

    /** 4 回目の同じ局面で千日手。片方だけが王手を掛け続けていたら、その側の負け */
    @Test
    public void repetitionTest() {
        // 局面 A (先手番) と B, C, D を回る。最後の行が手番
        final String a = "A\n+\n";
        final String b = "B\n-\n";
        final String c = "C\n+\n";
        final String d = "D\n-\n";
        final List<String> history = new ArrayList<>(List.of(a, b, c, d, a, b, c, d, a, b, c, d));
        final List<Boolean> quiet = new ArrayList<>(List.of(false, false, false, false, false, false,
                false, false, false, false, false, false));
        assertEquals(CsaServer.NO_REPETITION, CsaServer.repetition(history, quiet));
        history.add(a);
        quiet.add(false);
        assertEquals(CsaServer.DRAW, CsaServer.repetition(history, quiet));
        // 先手の手 (b と d にした手) が全部王手
        final List<Boolean> senteChecks = new ArrayList<>();
        for (int i = 0; i < history.size(); i++) {
            senteChecks.add(history.get(i).endsWith("-\n"));
        }
        assertEquals(0, CsaServer.repetition(history, senteChecks));
        // 後手の手 (c と a にした手) が全部王手
        final List<Boolean> goteChecks = new ArrayList<>();
        for (int i = 0; i < history.size(); i++) {
            goteChecks.add((i > 0) && history.get(i).endsWith("+\n"));
        }
        assertEquals(1, CsaServer.repetition(history, goteChecks));
        // 王手でない手が 1 つでも混じれば、ただの千日手
        senteChecks.set(history.size() - 2, false);
        assertEquals(CsaServer.DRAW, CsaServer.repetition(history, senteChecks));
    }

    /** 王手を見分ける */
    @Test
    public void isCheckTest() {
        Table t = new Table(null, 0);
        assertFalse(CsaServer.isCheck(t));
        for (String m : List.of("+7776FU", "-3334FU", "+8822UM", "-3122GI", "+0055KA")) {
            t = CsaServer.nextTable(t, m);
            assertNotNull(m, t);
        }
        assertFalse(CsaServer.isCheck(t));  // 5五角は玉に当たっていない
        t = CsaServer.nextTable(t, "-4132KI");
        assertNotNull(t);
        t = CsaServer.nextTable(t, "+5533UM");
        assertNotNull(t);
        assertTrue(CsaServer.isCheck(t));  // 3三馬は 4二を通して 5一の玉に当たる
    }
}
