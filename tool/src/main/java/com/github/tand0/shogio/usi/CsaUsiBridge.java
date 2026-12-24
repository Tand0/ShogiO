package com.github.tand0.shogio.usi;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * USI エンジン (Lesserkai.exe など) を、将棋所などの GUI を使わずに CSA のサーバ (shogi-server) につなぐ。
 * <p>
 * サーバとは CSA プロトコル、エンジンとは USI プロトコルで話し、指し手と持ち時間を変換する。
 * サーバからの行と、エンジンからの行は 1 つの待ち行列に入れ、1 つのスレッドで順に処理する
 * (行の頭に {@value #CSA_PREFIX} か {@value UsiEngine#PREFIX} を付けて見分ける)。
 * <p>
 * 引数は「名前=値」の形で渡す。
 * <ul>
 * <li>{@code host}: サーバ (既定 localhost)</li>
 * <li>{@code port}: ポート (既定 4081)</li>
 * <li>{@code user}: ログイン名 (既定 Lesserkai)</li>
 * <li>{@code pass}: パスワード。対局の名前を渡すとその対局に入る (既定 default-1500-0)</li>
 * <li>{@code engine}: USI エンジンの実行ファイル (既定 {@value #DEFAULT_ENGINE})</li>
 * <li>{@code games}: 続けて指す局数 (既定 1)</li>
 * <li>{@code margin}: 通信の遅れに備えて、エンジンに渡す時間から引くミリ秒 (既定 1000)</li>
 * <li>{@code option.名前}: エンジンに setoption で渡す (例: {@code option.USI_Hash=256})</li>
 * </ul>
 */
public final class CsaUsiBridge {
    /** 待ち行列で、サーバからの行に付ける印 */
    static final String CSA_PREFIX = "C:";

    /** サーバとの接続が切れたことを表す行 */
    static final String CSA_EOF = CSA_PREFIX + "<EOF>";

    /** 既定の USI エンジン */
    static final String DEFAULT_ENGINE = "D:/gitwork/Ari-Shogi-Server/Shogidokoro/Engine/Lesserkai.exe";

    /** 対局の終わりを表す行 */
    private static final List<String> RESULTS = List.of("#WIN", "#LOSE", "#DRAW", "#CENSORED", "#CHUDAN");

    /** サーバ */
    private String host = "localhost";

    /** ポート */
    private int port = 4081;

    /** ログイン名 */
    private String user = "Lesserkai";

    /** パスワード (対局の名前) */
    private String pass = "default-1500-0";

    /** USI エンジン */
    private String engine = DEFAULT_ENGINE;

    /** 続けて指す局数 */
    private int games = 1;

    /** エンジンに渡す時間から引くミリ秒 */
    private long marginMs = 1000;

    /** setoption で渡すオプション (名前 → 値) */
    private final Map<String, String> options = new LinkedHashMap<>();

    /** サーバからの行とエンジンからの行を入れる待ち行列 */
    private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

    /** 引数の既定値を入れる */
    public CsaUsiBridge() {
        options.put("USI_Ponder", "false");
        options.put("USI_Hash", "256");
    }

    /**
     * 引数を解析する
     * @param arg 「名前=値」の形の引数
     */
    void parseArgs(String[] arg) {
        for (String a : arg) {
            final int pos = a.indexOf('=');
            if (pos <= 0) {
                throw new IllegalArgumentException("名前=値 の形で指定してください: " + a);
            }
            final String key = a.substring(0, pos).trim();
            final String value = a.substring(pos + 1).trim();
            if (key.startsWith("option.")) {
                options.put(key.substring("option.".length()), value);
                continue;
            }
            switch (key.toLowerCase(Locale.ROOT)) {
                case "host" -> host = value;
                case "port" -> port = Integer.parseInt(value);
                case "user" -> user = value;
                case "pass" -> pass = value;
                case "engine" -> engine = value;
                case "games" -> games = Math.max(1, Integer.parseInt(value));
                case "margin" -> marginMs = Math.max(0, Long.parseLong(value));
                default -> throw new IllegalArgumentException("知らない引数です: " + key);
            }
        }
    }

    /**
     * setoption で送る形にする
     * @return {@code name 名前 value 値} のリスト
     */
    List<String> usiOptions() {
        final List<String> list = new ArrayList<>();
        options.forEach((k, v) -> list.add("name " + k + " value " + v));
        return list;
    }

    /**
     * エンジンを起動して、決めた局数を指す
     * @throws IOException エンジンかサーバとやり取りできない場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void run() throws IOException, InterruptedException {
        try (UsiEngine usi = new UsiEngine(new File(engine), queue)) {
            usi.init(usiOptions());
            System.out.println("エンジン: " + usi.name());
            for (int g = 0; g < games; g++) {
                if (g > 0) {
                    usi.isReady();
                }
                queue.removeIf(line -> line.startsWith(CSA_PREFIX));  // 前の対局の残り
                System.out.println("対局 " + (g + 1) + "/" + games + " 結果: " + playOneGame(usi));
            }
        }
    }

    /**
     * 1 局指す
     * @param usi USI エンジン (isready 済み)
     * @return 結果 (#WIN など。対局が始まらなかった場合は理由)
     * @throws IOException エンジンかサーバとやり取りできない場合
     * @throws InterruptedException 割り込まれた場合
     */
    String playOneGame(UsiEngine usi) throws IOException, InterruptedException {
        try (Socket socket = new Socket(host, port)) {
            socket.setTcpNoDelay(true);
            final Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
            final Thread reader = new Thread(() -> readSocket(socket), "csa_reader");
            reader.setDaemon(true);
            reader.start();
            final Game game = new Game(usi, out);
            game.sendCsa("LOGIN " + user + " " + pass);
            return game.loop();
        }
    }

    /**
     * サーバからの行を 1 行ずつ待ち行列に入れる
     * @param socket サーバとの接続
     */
    private void readSocket(Socket socket) {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                queue.add(CSA_PREFIX + line.trim());
            }
        } catch (IOException e) {
            // 接続が切れた
        }
        queue.add(CSA_EOF);
    }

    /** 1 局分の状態 */
    private final class Game {
        /** USI エンジン */
        private final UsiEngine usi;

        /** サーバへの書き込み */
        private final Writer out;

        /** Game_Summary の行 (読んでいる途中は null でない) */
        private List<String> summaryLines;

        /** 開始局面の SFEN */
        private String startSfen;

        /** 今の局面 */
        private CsaBoard board;

        /** 開始局面からの USI の指し手 */
        private final List<String> usiMoves = new ArrayList<>();

        /** 時計 */
        private UsiClock clock;

        /** 時間の単位 (ミリ秒) */
        private long timeUnitMs = 1000;

        /** true: 自分が先手 */
        private boolean mySente;

        /** true: 対局が始まった (START を受け取った) */
        private boolean started;

        /** true: エンジンが考えている */
        private boolean thinking;

        /** 今の手番でエンジンが最後に出した評価値 (先手が良ければ正。まだ無ければ null) */
        private Integer score;

        /** 対局の結果 (終わるまでは null) */
        private String result;

        /**
         * 1 局分の状態を作る
         * @param usi USI エンジン
         * @param out サーバへの書き込み
         */
        Game(UsiEngine usi, Writer out) {
            this.usi = usi;
            this.out = out;
        }

        /**
         * サーバに 1 行送る
         * @param line CSA の行
         * @throws IOException 送れない場合
         */
        void sendCsa(String line) throws IOException {
            System.out.println("CSA> " + (line.startsWith("LOGIN ") ? "LOGIN " + user + " ****" : line));
            out.write(line + "\n");
            out.flush();
        }

        /**
         * 対局が終わるまで、待ち行列の行を順に処理する
         * @return 結果
         * @throws IOException エンジンかサーバとやり取りできない場合
         * @throws InterruptedException 割り込まれた場合
         */
        String loop() throws IOException, InterruptedException {
            long logoutDeadline = Long.MAX_VALUE;
            while (true) {
                final long rest = logoutDeadline - System.currentTimeMillis();
                if (rest <= 0) {
                    return result;  // LOGOUT の返事が来ないが、対局は終わっている
                }
                final String line = queue.poll(Math.min(rest, 60_000), TimeUnit.MILLISECONDS);
                if (line == null) {
                    continue;
                }
                if (line.startsWith(UsiEngine.PREFIX)) {
                    onUsi(line.substring(UsiEngine.PREFIX.length()));
                    continue;
                }
                final String csa = line.substring(CSA_PREFIX.length());
                if (line.equals(CSA_EOF)) {
                    if (result == null) {
                        stopThinking();
                        throw new IOException("サーバとの接続が切れました");
                    }
                    return result;
                }
                if (!csa.isEmpty()) {
                    System.out.println("CSA< " + csa);
                }
                if (onCsa(csa)) {
                    return (result != null) ? result : csa;
                }
                if ((result != null) && (logoutDeadline == Long.MAX_VALUE)) {
                    logoutDeadline = System.currentTimeMillis() + 5000;
                }
            }
        }

        /**
         * サーバからの 1 行を処理する
         * @param csa サーバからの行
         * @return true: この接続での処理は終わり
         * @throws IOException エンジンかサーバとやり取りできない場合
         * @throws InterruptedException 割り込まれた場合
         */
        boolean onCsa(String csa) throws IOException, InterruptedException {
            if (summaryLines != null) {
                if (csa.equals("END Game_Summary")) {
                    final GameSummary summary = GameSummary.parse(summaryLines);
                    summaryLines = null;
                    board = summary.board();
                    startSfen = board.toSfen();
                    clock = summary.newClock();
                    timeUnitMs = summary.timeUnitMs();
                    mySente = summary.isSente();
                    sendCsa("AGREE");
                } else {
                    summaryLines.add(csa);
                }
                return false;
            }
            if (csa.startsWith("LOGIN:")) {
                if (!csa.endsWith(" OK")) {
                    result = "ログインできません: " + csa;
                    return true;
                }
            } else if (csa.equals("BEGIN Game_Summary")) {
                summaryLines = new ArrayList<>();
            } else if (csa.startsWith("START:")) {
                started = true;
                usi.send("usinewgame");
                thinkIfMyTurn();
            } else if (csa.startsWith("REJECT:")) {
                result = "対局が成立しませんでした: " + csa;
                sendCsa("LOGOUT");
                return true;
            } else if (CsaBoard.isMoveLine(csa)) {
                onMove(csa);
            } else if (RESULTS.contains(csa)) {
                result = csa;
                stopThinking();
                usi.send("gameover " + switch (csa) {
                    case "#WIN" -> "win";
                    case "#LOSE" -> "lose";
                    default -> "draw";
                });
                sendCsa("LOGOUT");
            } else if (csa.startsWith("LOGOUT:")) {
                return true;
            }
            return false;
        }

        /**
         * サーバが送った指し手 (自分の手も相手の手も来る) を盤面と時計に反映する
         * @param csa {@code +7776FU,T3}
         * @throws IOException エンジンとやり取りできない場合
         */
        void onMove(String csa) throws IOException {
            final String move = csa.substring(0, 7);
            final boolean sente = move.charAt(0) == '+';
            usiMoves.add(board.toUsiMove(move));
            board.apply(move);
            final int t = csa.indexOf(",T");
            if (t >= 0) {
                clock.spend(sente, Long.parseLong(csa.substring(t + 2)) * timeUnitMs);
            }
            thinkIfMyTurn();
        }

        /**
         * 自分の手番ならエンジンに考えさせる
         * @throws IOException エンジンとやり取りできない場合
         */
        void thinkIfMyTurn() throws IOException {
            if (!started || (result != null) || thinking || (board.isSenteToMove() != mySente)) {
                return;
            }
            usi.send("position sfen " + startSfen + (usiMoves.isEmpty() ? "" : " moves " + String.join(" ", usiMoves)));
            score = null;  // 前の手番の評価値を残さない
            usi.send(clock.goCommand(mySente, marginMs));
            thinking = true;
        }

        /**
         * 考えている途中なら止める (返ってくる bestmove は捨てる)
         * @throws IOException エンジンとやり取りできない場合
         * @throws InterruptedException 割り込まれた場合
         */
        void stopThinking() throws IOException, InterruptedException {
            if (!thinking) {
                return;
            }
            thinking = false;
            usi.send("stop");
            // bestmove を待ってから gameover を送る (待ち行列のほかの行は後で処理するので残す)
            final long end = System.currentTimeMillis() + 5000;
            final List<String> keep = new ArrayList<>();
            while (System.currentTimeMillis() < end) {
                final String line = queue.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
                if ((line == null) || line.startsWith(UsiEngine.PREFIX + "bestmove")
                        || line.equals(UsiEngine.PREFIX + UsiEngine.EOF)) {
                    break;
                }
                if (!line.startsWith(UsiEngine.PREFIX)) {
                    keep.add(line);
                }
            }
            queue.addAll(keep);
        }

        /**
         * エンジンからの 1 行を処理する
         * @param line エンジンからの行
         * @throws IOException サーバとやり取りできない場合
         */
        void onUsi(String line) throws IOException {
            if (line.equals(UsiEngine.EOF)) {
                throw new IOException("USI エンジンが終わりました");
            }
            if (!line.startsWith("bestmove")) {
                final Integer s = thinking ? parseScore(line, mySente) : null;
                if (s != null) {
                    score = s;
                }
                return;  // info などは表示しない
            }
            System.out.println("USI< " + line);
            if (!thinking) {
                return;  // 止めた後に来た bestmove
            }
            thinking = false;
            sendCsa(addScore(bestMoveToCsa(line, board), score));
        }
    }

    /** 詰みのときに送る評価値 (shogi-server の usiToCsa.rb と同じ) */
    static final int MATE_SCORE = 100_000;

    /**
     * エンジンの info の行から評価値を取り出す
     * @param line エンジンからの行 ({@code info depth 5 score cp 123 pv 7g7f}、{@code info score mate -3} など)
     * @param sente true: エンジンが先手 (USI の評価値はエンジンから見た値なので、後手なら符号を逆にする)
     * @return 先手が良ければ正の評価値。評価値の無い行と、2 番目以降の候補手 (multipv) の行は null
     */
    public static Integer parseScore(String line, boolean sente) {
        final String[] split = line.split("\\s+");
        if (!split[0].equals("info")) {
            return null;
        }
        Integer found = null;
        for (int i = 1; i + 1 < split.length; i++) {
            if (split[i].equals("string") || split[i].equals("pv")) {
                break;  // この後は文章や読み筋
            }
            if (split[i].equals("multipv") && !split[i + 1].equals("1")) {
                return null;
            }
            if (split[i].equals("score") && (i + 2 < split.length)) {
                final String value = split[i + 2];
                if (split[i + 1].equals("cp") && value.matches("[+-]?\\d{1,9}")) {
                    found = Integer.parseInt(value);
                } else if (split[i + 1].equals("mate")) {
                    found = value.startsWith("-") ? -MATE_SCORE : MATE_SCORE;
                }
            }
        }
        return ((found == null) || sente) ? found : Integer.valueOf(-found);
    }

    /**
     * 指し手の後ろに評価値のコメントを付ける (サーバの棋譜に残り、相手には届かない)
     * @param csa サーバに送る行 (指し手、%TORYO など)
     * @param score 評価値 (無ければ null)
     * @return {@code +7776FU,'* 123} の形。指し手でない行と、評価値が無い場合はそのまま
     */
    static String addScore(String csa, Integer score) {
        return ((score == null) || csa.startsWith("%")) ? csa : (csa + ",'* " + score);
    }

    /**
     * エンジンの bestmove を、サーバに送る CSA の行にする
     * @param line エンジンからの行 ({@code bestmove 7g7f ponder 3c3d}、{@code bestmove draw} など)
     * @param board 今の局面
     * @return CSA の行 (指し手、%TORYO、%KACHI、%HIKIWAKE)
     */
    static String bestMoveToCsa(String line, CsaBoard board) {
        final String[] split = line.split("\\s+");
        final String move = (split.length >= 2) ? split[1] : "resign";
        return switch (move) {
            case "resign" -> "%TORYO";
            case "win" -> "%KACHI";
            case "draw" -> "%HIKIWAKE";  // 24 点法の引き分け宣言
            default -> board.toCsaMove(move);
        };
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (クラスの説明を参照)
     * @throws IOException エンジンかサーバとやり取りできない場合
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws IOException, InterruptedException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        CsaUsiBridge bridge = new CsaUsiBridge();
        bridge.parseArgs(arg);
        bridge.run();
    }
}
