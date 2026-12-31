package com.github.tand0.shogio.engin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * 相手の指し手を人が入力する対局で使う、端末の中だけの将棋サーバ (127.0.0.1)。
 * <p>
 * AI の側 (StatusManager) は、ふだんと同じように CSA サーバプロトコルで接続する。
 * 接続が切れたら (画面の作り直しなど)、つなぎ直すのを待ち、そこまでの指し手を渡して続ける
 * </p>
 */
public class HandServer {
    /** 自分自身のアドレス (IPv4 に決めておく) */
    public static final String HOST = "127.0.0.1";

    /** 送信のスレッドを終わらせる印 */
    private static final String STOP = "";

    /** 対局 */
    private final HandGame game;

    /** 対局が進むたびに棋譜を渡す先 */
    private final Consumer<HandGame> onChange;

    /** 今の接続に送る行 */
    private BlockingQueue<String> out = new LinkedBlockingQueue<>();

    /** 接続を待つソケット */
    private ServerSocket server;

    /** 今の接続 */
    private Socket socket;

    /** 閉じたか */
    private boolean closed;

    /** ポート番号 (まだなら 0) */
    private int port;

    /** コンストラクタ
     * @param game 対局
     * @param onChange 対局が進むたびに呼ぶ (棋譜の保存用。UI のスレッドとは限らない)
     */
    public HandServer(HandGame game, Consumer<HandGame> onChange) {
        this.game = game;
        this.onChange = onChange;
    }

    /** 対局の取得
     * @return 対局
     */
    public HandGame game() {
        return game;
    }

    /** ポート番号の取得
     * @return ポート番号 (まだ待ち受けていなければ 0)
     */
    public synchronized int port() {
        return port;
    }

    /** 待ち受けを始める
     * @param onReady 待ち受けたらポート番号を渡す (別のスレッドから呼ぶ)
     * @param onError 失敗したらメッセージを渡す
     */
    public void start(IntConsumer onReady, Consumer<String> onError) {
        final Thread thread = new Thread(() -> {
            try (ServerSocket ss = new ServerSocket(0, 5, InetAddress.getByName(HOST))) {
                synchronized (this) {
                    if (closed) {
                        return;
                    }
                    server = ss;
                    port = ss.getLocalPort();
                }
                onReady.accept(ss.getLocalPort());
                while (!isDone()) {
                    try (Socket s = ss.accept()) {
                        serve(s);
                    } catch (IOException | RuntimeException e) {
                        // 実行時例外も捕まえないと、このスレッドだけでなくアプリごと終わってしまう
                        if (!isDone()) {
                            onError.accept("hand server: " + e);
                        }
                    }
                }
            } catch (IOException e) {
                onError.accept("hand server: " + e.getMessage());
            }
        }, "hand_server");
        thread.setDaemon(true);
        thread.start();
    }

    /** 接続を待たなくてよいか
     * @return 対局が終わったか、閉じたら true
     */
    private synchronized boolean isDone() {
        return closed || game.isFinished();
    }

    /** 1 つの接続を、切れるまで処理する
     * @param s 接続
     * @throws IOException 通信に失敗した場合
     */
    private void serve(Socket s) throws IOException {
        s.setTcpNoDelay(true);
        final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
        synchronized (this) {
            socket = s;
            out = queue;
        }
        final Thread writer = new Thread(() -> write(s, queue), "hand_server_writer");
        writer.setDaemon(true);
        writer.start();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                receive(line.strip());
            }
        } finally {
            synchronized (this) {
                game.disconnected();
                socket = null;
            }
            queue.add(STOP);
        }
    }

    /** AI から届いた 1 行を処理する
     * @param line 行
     */
    private void receive(String line) {
        if (line.startsWith("LOGIN ")) {
            send(List.of("LOGIN:" + line.split(" ")[1] + " OK"));
            synchronized (this) {
                send(game.summary());
            }
        } else if (line.startsWith("AGREE")) {
            synchronized (this) {
                send(game.ready());
            }
            onChange.accept(game);
        } else if (!line.isEmpty() && !line.startsWith("LOGOUT")) {
            synchronized (this) {
                send(game.aiLine(line));
            }
            onChange.accept(game);
        }
    }

    /** 送る行を積む
     * @param lines 行
     */
    private synchronized void send(List<String> lines) {
        out.addAll(lines);
    }

    /** 積まれた行を送る (UI のスレッドで通信しないように、専用のスレッドで送る)
     * @param s 接続
     * @param queue 送る行
     */
    private static void write(Socket s, BlockingQueue<String> queue) {
        try {
            final OutputStream stream = s.getOutputStream();
            String line;
            while (!(line = queue.take()).equals(STOP)) {
                stream.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                stream.flush();
            }
        } catch (IOException e) {
            // 切れた。受信の側で処理する
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 相手の手を指す
     * @param move CSA 形式の指し手
     * @return 指せたら true
     */
    public boolean opponentMove(String move) {
        final boolean ok;
        synchronized (this) {
            final List<String> lines = game.opponentMove(move);
            ok = !lines.isEmpty();
            send(lines);
        }
        if (ok) {
            onChange.accept(game);
        }
        return ok;
    }

    /** 操作者が終局を選んだ
     * @param reason 終局の理由
     * @param loser 負けた側 (引き分けと中断は -1)
     */
    public void end(HandGame.End reason, int loser) {
        final boolean connected;
        synchronized (this) {
            send(game.operatorEnd(reason, loser));
            connected = socket != null;
        }
        onChange.accept(game);
        if (!connected) {
            close();  // AI とつながっていないので、待ち受けをやめる
        }
    }

    /** 待ち受けと接続を閉じる (対局が途中なら、棋譜は %CHUDAN で終わる) */
    public synchronized void close() {
        closed = true;
        try {
            if (socket != null) {
                socket.close();
            }
            if (server != null) {
                server.close();
            }
        } catch (IOException e) {
            // 閉じるだけなので、何もしない
        }
    }
}
