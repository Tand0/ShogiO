package com.github.tand0.shogio.yane;

import com.github.tand0.shogio.linux.TFLiteManagerLinux;
import com.github.tand0.shogio.server.CsaServer;
import com.github.tand0.shogio.tool.MyPropertiesAccess;
import com.github.tand0.shogio.usi.CsaUsiBridge;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * ShogiO と相手 (やねうら王、または前の版の ShogiO) を、PC の中の将棋サーバで続けて対局させる。
 * <p>
 * TensorFlow Java には Windows 用のネイティブライブラリが無いので、WSL で、プロジェクトのルートから動かす。
 * 先に {@code gradlew :tool:jar :tool:copyRuntimeLibs} で jar を作っておく (対局中は作り直さないこと)。
 * </p>
 * <pre>{@code
 *   wsl -e java -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" com.github.tand0.shogio.yane.YaneMatch games=5
 * }</pre>
 * 将棋サーバは、この JVM の中で {@link CsaServer} を動かす (ruby の shogi-server は使わない)。
 * サーバの通信の記録は out の server.log、サーバが書いた棋譜は out の kifu に残る。
 * 開始局面は {@link #OPENINGS} の 5 種類を順に使い、1 局ごとに先後を入れ替える
 * (10 局で、どの局面も両方の手番を持つ)。
 * 結果は out の result.txt に足していき、棋譜は g1.csa、g2.csa、…、動作の記録は g1.shogio.log などに残す。
 * 途中で止まったら、{@code from=3} のように、続きの局から動かせる。
 * <ul>
 * <li>games=最後の局の番号 (既定 5)、from=最初の局の番号 (既定 1)</li>
 * <li>time=持ち時間 (秒。切れ負け。既定 600)</li>
 * <li>opponent=相手。{@value #YANE} はやねうら王 (既定)。
 *     {@value #NO_PROVER} は、詰み確認係を止めた今の版の ShogiO。
 *     model:種類 (model:resnet など) は、app.model.kind の代わりにその種類の model を使う今の版の ShogiO
 *     (自分は config.properties の app.model.kind の model を使う)。
 *     フォルダを渡すと、そこにあるクラス (前の版の core の build/classes/java/main の写し) で動かした ShogiO</li>
 * <li>engine=やねうら王の実行ファイル、threads=スレッド数 (既定 4)、hash=作業用メモリ (MB、既定 256)</li>
 * <li>port=将棋サーバのポート (既定 4091)、out=記録を置くフォルダ (既定 {@value YaneArgs#DEFAULT_OUT})</li>
 * <li>heap=ShogiO の Java のメモリの上限 (既定 1500m。PC のメモリが少ないと対局が止められることがある)</li>
 * <li>bad=悪手を残すフォルダ (既定は空で、残さない)。渡すと、ShogiO は対局の後に見つけた悪手を
 *     bad_shogio.txt などに残し、次の局の始めに読み込む (1 局ごとに起動し直しても、同じ悪手を指さない)。
 *     前の版の ShogiO (opponent=フォルダ) には使わない</li>
 * </ul>
 */
public final class YaneMatch {
    /** 相手がやねうら王のときの opponent の値。対局でのログイン名にも使う */
    public static final String YANE = "yane";

    /** ShogiO のログイン名 */
    static final String SHOGIO = "shogio";

    /** 前の版の ShogiO のログイン名 */
    static final String OLD = "old";

    /** 相手が詰み確認係を止めた今の版のときの opponent の値。対局でのログイン名にも使う */
    public static final String NO_PROVER = "noprover";

    /** 相手を、model の種類だけ替えた今の版の ShogiO にするときの opponent の前置き (model:resnet など) */
    static final String MODEL_PREFIX = "model:";

    /** 詰み確認係を止める Java のシステムプロパティ (EngineExplorerPuct.NO_MATE_PROVER と同じ) */
    static final String NO_PROVER_PROPERTY = "-Dshogio.noMateProver=true";

    /** 開始局面までの指し手 */
    static final List<String> OPENINGS = List.of(
            "+7776FU-3334FU+2726FU-8384FU",
            "+2726FU-8384FU+2625FU-8485FU+7776FU-4132KI",
            "+7776FU-8384FU+7968GI-3334FU+6877GI",
            "+7776FU-3334FU+6766FU-8384FU+2868HI",
            "+5756FU-8384FU+7776FU-8485FU+8877KA-5354FU+2858HI");

    /** 対局の前後 (モデルの読み込みなど) にかかる時間の見込み (秒) */
    private static final int MARGIN_SECONDS = 240;

    /** 引数 */
    private final YaneArgs args;

    /** 記録を置くフォルダ */
    private final Path out;

    /** 動かしているプロセス (終わるときに止める) */
    private final List<Process> processes = new ArrayList<>();

    /** 将棋サーバ (動かしていないときは null) */
    private CsaServer server;

    /** 1 局終わるたびに呼ぶ処理 (結果の行を出した後) */
    private Runnable onGameEnd = () -> { };

    /**
     * コンストラクタ
     * @param arg 「名前=値」の形の引数 (クラスの説明を参照)
     */
    public YaneMatch(String[] arg) {
        args = new YaneArgs(arg, Map.ofEntries(
                Map.entry("games", "5"), Map.entry("from", "1"), Map.entry("time", "600"),
                Map.entry("opponent", YANE), Map.entry("engine", YaneArgs.DEFAULT_ENGINE),
                Map.entry("threads", "4"), Map.entry("hash", "256"),
                Map.entry("port", "4091"),
                Map.entry("out", YaneArgs.DEFAULT_OUT), Map.entry("heap", "1500m"), Map.entry("bad", "")));
        out = args.file("out").toPath();
    }

    /** 開始局面の番号
     * @param game 局の番号 (1 から)
     * @return OPENINGS の添字
     */
    static int opening(int game) {
        return (game - 1) % OPENINGS.size();
    }

    /** ShogiO が先手か (1 局ごとに入れ替える。開始局面は奇数個なので、6 局目からは同じ局面で手番が逆になる)
     * @param game 局の番号 (1 から)
     * @return 先手なら true
     */
    static boolean isShogiOSente(int game) {
        return game % 2 == 1;
    }

    /** 対局の名前 (shogi-server の buoy の形。名前-持ち時間-秒読み)
     * @param opening 開始局面の番号
     * @param time 持ち時間 (秒)
     * @return 対局の名前
     */
    static String gameName(int opening, int time) {
        return "buoy_yane" + (opening + 1) + "-" + time + "-0";
    }

    /** 指定した対局に、指定した手番で入るためのパスワード
     * @param game 対局の名前
     * @param sente true: 先手
     * @return パスワード
     */
    static String password(String game, boolean sente) {
        return game + (sente ? "-B" : "-W") + ",x";
    }

    /**
     * 全部の局を指させる
     * @throws IOException サーバを動かせない、または対局が終わらない場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void run() throws IOException, InterruptedException {
        final int port = args.number("port");
        if (isListening(port)) {
            throw new IOException("ポート " + port + " はほかのプログラムが使っています。port= で変えてください");
        }
        Files.createDirectories(out);
        Runtime.getRuntime().addShutdownHook(new Thread(this::stopAll));
        try {
            server = new CsaServer(port, out, YANE);
            for (int i = 0; i < OPENINGS.size(); i++) {
                server.setOpening(gameName(i, args.number("time")), OPENINGS.get(i));
            }
            server.start();
            for (int game = args.number("from"); game <= args.number("games"); game++) {
                final String line = play(game);
                System.out.println(line);
                Files.writeString(out.resolve("result.txt"), line + "\n",
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                onGameEnd.run();
            }
        } finally {
            stopAll();
        }
    }

    /** 1 局指させる
     * @param game 局の番号 (1 から)
     * @return 結果の行
     * @throws IOException 対局が終わらない場合
     * @throws InterruptedException 割り込まれた場合
     */
    private String play(int game) throws IOException, InterruptedException {
        final int time = args.number("time");
        final boolean sente = isShogiOSente(game);
        final String name = gameName(opening(game), time);
        final boolean yane = args.text("opponent").equals(YANE);
        final boolean noProver = args.text("opponent").equals(NO_PROVER);
        final String kind = modelKindOf(args.text("opponent"));
        final String opponent = yane ? YANE : noProver ? NO_PROVER : (kind != null) ? kind : OLD;
        final File root = new File("").getAbsoluteFile();
        final Process p1 = start(shogiOCommand("", List.of(), SHOGIO, name, sente), root,
                "g" + game + "." + SHOGIO + ".log", true);
        final Process p2;
        if (yane) {
            p2 = start(yaneCommand(name, !sente), root, "g" + game + "." + YANE + ".log", false);
        } else if (noProver) {
            p2 = start(shogiOCommand("", List.of(NO_PROVER_PROPERTY), NO_PROVER, name, !sente), root,
                    "g" + game + "." + NO_PROVER + ".log", true);
        } else if (kind != null) {
            p2 = start(shogiOCommand("", List.of("-D" + TFLiteManagerLinux.MODEL_KIND_PROPERTY + "=" + kind), kind, name,
                    !sente), root, "g" + game + "." + kind + ".log", true);
        } else {
            p2 = start(shogiOCommand(args.file("opponent") + File.pathSeparator, List.of(), OLD, name, !sente), root,
                    "g" + game + "." + OLD + ".log", true);
        }
        final long end = System.currentTimeMillis() + 1000L * (2L * time + MARGIN_SECONDS);
        try {
            long deadAt = 0;
            while (System.currentTimeMillis() < end) {
                final Path csa = server.pollFinished(1, TimeUnit.SECONDS);
                if (csa != null) {
                    final String text = Files.readString(csa);
                    Files.copy(csa, out.resolve("g" + game + ".csa"), StandardCopyOption.REPLACE_EXISTING);
                    if (!args.text("bad").isEmpty()) {
                        // 対局の後の悪手の確認が終わると、ShogiO は悪手を保存して自分で終わる。それを待つ
                        waitExit(p1, BAD_WAIT_SECONDS);
                        if (!yane) {
                            waitExit(p2, BAD_WAIT_SECONDS);
                        }
                    }
                    if (yane) {
                        p2.waitFor(10, TimeUnit.SECONDS);  // やねうら王が自分で終わるのを待つ
                    }
                    return resultLine(game, sente, opponent, text);
                }
                if (!p1.isAlive() || !p2.isAlive()) {
                    // 対局中に切れたなら、サーバが棋譜を閉じるので少し待つ。始まる前に終わったなら、ここで諦める
                    if (deadAt == 0) {
                        deadAt = System.currentTimeMillis();
                    } else if (System.currentTimeMillis() - deadAt > 5000) {
                        break;
                    }
                }
            }
            throw new IOException(game + " 局目が終わりません。" + out + " の g" + game + ".*.log を見てください");
        } finally {
            stop(p1);
            stop(p2);
        }
    }

    /** 結果の行を作る
     * @param game 局の番号
     * @param sente true: ShogiO が先手
     * @param opponent 相手のログイン名
     * @param csa サーバの棋譜
     * @return 結果の行
     */
    static String resultLine(int game, boolean sente, String opponent, String csa) {
        final String summary = csa.lines().filter(l -> l.startsWith("'summary:")).findFirst().orElse("");
        final long moves = csa.lines().filter(l -> l.matches("^[+-]\\d{4}[A-Z]{2}.*")).count();
        final String result = summary.contains(SHOGIO + " win") ? "ShogiO の勝ち"
                : summary.contains(SHOGIO + " lose") ? "ShogiO の負け" : "引き分けなど";
        return game + " 局目 開始局面 " + (opening(game) + 1) + " ShogiO=" + (sente ? "先手" : "後手")
                + " 相手=" + opponent + " " + moves + " 手 " + result + " " + summary;
    }

    /** 対局の後の悪手の確認を待つ時間の上限 (秒。棋譜の全局面を評価し直すので、少しかかる) */
    static final int BAD_WAIT_SECONDS = 120;

    /** opponent が「model:種類」のときの model の種類
     * @param opponent opponent の値
     * @return model の種類 (resnet、se、se_attn など)。「model:」で始まらない場合は null
     */
    static String modelKindOf(String opponent) {
        if (!opponent.startsWith(MODEL_PREFIX)) {
            return null;
        }
        final String kind = opponent.substring(MODEL_PREFIX.length()).trim();
        return kind.isEmpty() ? null : kind;
    }

    /**
     * 悪手を残すファイル
     * @param user ログイン名
     * @return ファイル。bad= が無い場合や、前の版の ShogiO (bad= を知らない) の場合は null
     */
    Path badMoveFile(String user) {
        if (args.text("bad").isEmpty() || !(user.equals(SHOGIO) || user.equals(NO_PROVER))) {
            return null;
        }
        return Path.of(args.text("bad"), "bad_" + user + ".txt");
    }

    /**
     * プロセスが自分で終わるのを待つ
     * @param p プロセス
     * @param seconds 待つ時間の上限 (秒)
     * @throws InterruptedException 割り込まれた場合
     */
    private static void waitExit(Process p, int seconds) throws InterruptedException {
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
            System.out.println("悪手の確認が " + seconds + " 秒で終わらなかったので止めます: pid=" + p.pid());
        }
    }

    /** ShogiO を動かすコマンド
     * @param prefix クラスパスの先頭に足すもの (前の版のクラス。無ければ空)
     * @param properties Java に渡すシステムプロパティ ({@code -D名前=値})
     * @param user ログイン名
     * @param game 対局の名前
     * @param sente true: 先手
     * @return コマンド
     */
    private List<String> shogiOCommand(String prefix, List<String> properties, String user, String game,
                                       boolean sente) {
        final List<String> list = new ArrayList<>(List.of(javaCommand(),
                "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow",
                "-Xmx" + args.text("heap")));
        list.addAll(properties);
        if (nvidiaDir() != null) {
            list.add("-Dorg.bytedeco.javacpp.platform.extension=-gpu");
        }
        list.addAll(List.of("-cp", prefix + System.getProperty("java.class.path"), ShogiOPlayer.class.getName(),
                "port=" + args.text("port"), "user=" + user, "game=" + game, "side=" + (sente ? "B" : "W")));
        final Path bad = badMoveFile(user);
        if (bad != null) {
            list.add("bad=" + bad);
        }
        return list;
    }

    /** やねうら王を動かすコマンド
     * @param game 対局の名前
     * @param sente true: 先手
     * @return コマンド
     */
    private List<String> yaneCommand(String game, boolean sente) {
        return List.of(javaCommand(), "-Xmx256m", "-cp", System.getProperty("java.class.path"),
                CsaUsiBridge.class.getName(),
                "port=" + args.text("port"), "user=" + YANE, "pass=" + password(game, sente),
                "engine=" + args.file("engine"), "margin=0",  // やねうら王が自分で通信の遅れを見込む
                "option.Threads=" + args.text("threads"), "option.USI_Hash=" + args.text("hash"),
                "option.FV_SCALE=20", "option.BookFile=no_book");
    }

    /** java の実行ファイル
     * @return パス
     */
    private static String javaCommand() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    /** .venv にある CUDA のライブラリのフォルダ (run_search.sh と同じものを使う)
     * @return フォルダ (GPU を使わない場合は null)
     */
    private static File nvidiaDir() {
        final File[] pythons = new File(".venv/lib").getAbsoluteFile().listFiles((d, n) -> n.startsWith("python3."));
        if (pythons == null) {
            return null;
        }
        return Arrays.stream(pythons).map(p -> new File(p, "site-packages/nvidia"))
                .filter(d -> new File(d, "cuda_nvcc").isDirectory()).findFirst().orElse(null);
    }

    /** プロセスを動かす
     * @param command コマンド
     * @param dir カレントフォルダ
     * @param log 出力を書くファイルの名前
     * @param gpu true: GPU を使えるようにする
     * @return プロセス
     * @throws IOException 動かせない場合
     */
    private Process start(List<String> command, File dir, String log, boolean gpu) throws IOException {
        final ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(dir);
        pb.redirectErrorStream(true);
        pb.redirectOutput(out.resolve(log).toFile());
        final File nvidia = gpu ? nvidiaDir() : null;
        final File[] libs = (nvidia == null) ? null : nvidia.listFiles(d -> new File(d, "lib").isDirectory());
        if (libs != null) {
            final StringBuilder path = new StringBuilder("/usr/lib/wsl/lib");  // WSL の GPU ドライバを先に見る
            for (File lib : libs) {
                path.append(':').append(lib).append("/lib");
            }
            pb.environment().put("LD_LIBRARY_PATH", path.toString());
            pb.environment().put("XLA_FLAGS", "--xla_gpu_cuda_data_dir=" + nvidia + "/cuda_nvcc");
            pb.environment().put("TF_FORCE_GPU_ALLOW_GROWTH", "true");  // ShogiO 同士では、1 つの GPU を 2 つで使う
        }
        final Process p = pb.start();
        synchronized (processes) {
            processes.add(p);
        }
        return p;
    }

    /** 起動したプロセスと、その子プロセスを止める
     * @param p プロセス
     */
    private static void stop(Process p) {
        final List<ProcessHandle> children = p.descendants().toList();
        p.destroy();
        children.forEach(ProcessHandle::destroy);
        try {
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    /** 起動したプロセスを全部止める */
    private void stopAll() {
        synchronized (processes) {
            processes.forEach(YaneMatch::stop);
            processes.clear();
        }
        if (server != null) {
            server.close();
            server = null;
        }
    }

    /** ポートを確かめるときに、つながるのを待つ時間 (ミリ秒)。
     * WSL のミラーモードでは、誰も待っていないポートにつなぐと、断られずに 2 分以上待たされることがある */
    private static final int CONNECT_WAIT_MS = 2000;

    /** ポートで待っているプログラムがあるか
     * @param port ポート
     * @return あるなら true
     */
    private static boolean isListening(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", port), CONNECT_WAIT_MS);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (クラスの説明を参照)
     * @throws IOException サーバを動かせない、または対局が終わらない場合
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws IOException, InterruptedException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        final YaneMatch match = new YaneMatch(arg);
        checkEnvironment();
        match.run();
    }

    /**
     * 対局を動かせる環境か確かめる (WSL で動いていて、学習したモデルがある)
     * @throws IOException モデルが無い場合
     */
    public static void checkEnvironment() throws IOException {
        if (!MyPropertiesAccess.isLinux()) {
            throw new IllegalStateException("WSL で動かしてください (クラスの説明を参照)");
        }
        final File model = new File(TFLiteManagerLinux.defaultModelDir());
        if (!model.isDirectory()) {
            throw new IOException("モデルがありません。先に学習してください: " + model);
        }
    }

    /**
     * 1 局終わるたびに呼ぶ処理を決める
     * @param onGameEnd 処理 (結果の行を出した後に呼ぶ)
     */
    public void setOnGameEnd(Runnable onGameEnd) {
        this.onGameEnd = onGameEnd;
    }
}
