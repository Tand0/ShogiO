package com.github.tand0.shogio.usi;

import com.github.tand0.shogio.engin.EngineClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * USI エンジンのプロセス。
 * <p>
 * エンジンが出力した行は、読み込み用のスレッドが受け取り、頭に {@value #PREFIX} を付けて待ち行列に入れる
 * (CSA のサーバからの行と同じ待ち行列に入れて、1 つのスレッドで順に処理するため)。
 * エンジンが終わると、{@value #PREFIX} の後に {@value #EOF} を付けた行を入れる。
 */
public final class UsiEngine implements AutoCloseable {
    /** 待ち行列で、エンジンが出力した行に付ける印 */
    public static final String PREFIX = "U:";

    /** エンジンが終わったことを表す行 */
    public static final String EOF = "<EOF>";

    /** エンジンのプロセス */
    private final Process process;

    /** エンジンへの書き込み */
    private final Writer writer;

    /** エンジンが出力した行を入れる待ち行列 */
    private final BlockingQueue<String> queue;

    /** エンジンの名前 (id name) */
    private volatile String name = "";

    /**
     * エンジンを起動する (エンジンのフォルダをカレントにする。定跡などのファイルを読むため)
     * @param exe エンジンの実行ファイル
     * @param queue エンジンが出力した行を入れる待ち行列
     * @throws IOException 起動できない場合
     */
    public UsiEngine(File exe, BlockingQueue<String> queue) throws IOException {
        this.queue = queue;
        ProcessBuilder pb = new ProcessBuilder(exe.getAbsolutePath());
        pb.directory(exe.getAbsoluteFile().getParentFile());
        pb.redirectErrorStream(true);
        this.process = pb.start();
        this.writer = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
        Thread reader = new Thread(this::readLoop, "usi_reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** エンジンの出力を 1 行ずつ待ち行列に入れる */
    private void readLoop() {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("id name ")) {
                    name = line.substring("id name ".length()).trim();
                }
                queue.add(PREFIX + line);
            }
        } catch (IOException e) {
            // プロセスが終わった
        }
        queue.add(PREFIX + EOF);
    }

    /**
     * エンジンに 1 行送る
     * @param command USI のコマンド
     * @throws IOException 送れない場合
     */
    public synchronized void send(String command) throws IOException {
        System.out.println("USI> " + command);
        writer.write(command + "\n");
        writer.flush();
    }

    /**
     * エンジンの名前
     * @return id name (まだ受け取っていなければ空)
     */
    public String name() {
        return name;
    }

    /**
     * 決まった行が来るまで待つ (usiok、readyok などを待つときに使う)。
     * 待っている間に来たほかの行は捨てる
     * @param queue 待ち行列
     * @param expected 待つ行 (印も含める)
     * @param timeoutMs 待つ時間 (ミリ秒)
     * @throws IOException 時間内に来ない、またはエンジンが終わった場合
     * @throws InterruptedException 割り込まれた場合
     */
    public static void waitFor(BlockingQueue<String> queue, String expected, long timeoutMs)
            throws IOException, InterruptedException {
        final long end = EngineClock.now() + timeoutMs;
        while (true) {
            final long rest = end - EngineClock.now();
            final String line = (rest <= 0) ? null : queue.poll(rest, TimeUnit.MILLISECONDS);
            if (line == null) {
                throw new IOException("USI エンジンから " + expected + " が来ません");
            }
            if (line.equals(expected)) {
                return;
            }
            if (line.equals(PREFIX + EOF)) {
                throw new IOException("USI エンジンが終わりました (" + expected + " を待っていました)");
            }
        }
    }

    /**
     * USI の初期化 (usi → usiok、setoption、isready → readyok)
     * @param options setoption で送るオプション ({@code name 名前 value 値} の形)
     * @throws IOException エンジンが応答しない場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void init(List<String> options) throws IOException, InterruptedException {
        send("usi");
        waitFor(queue, PREFIX + "usiok", 30_000);
        for (String option : options) {
            send("setoption " + option);
        }
        isReady();
    }

    /**
     * isready → readyok (対局の前に呼ぶ)
     * @throws IOException エンジンが応答しない場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void isReady() throws IOException, InterruptedException {
        send("isready");
        waitFor(queue, PREFIX + "readyok", 120_000);  // 定跡や評価関数の読み込みに時間がかかることがある
    }

    /**
     * エンジンを終わらせる (quit を送り、終わらなければ止める)
     */
    @Override
    public void close() {
        try {
            send("quit");
        } catch (IOException e) {
            // もう終わっている
        }
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
