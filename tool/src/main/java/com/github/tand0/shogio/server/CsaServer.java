package com.github.tand0.shogio.server;

import com.github.tand0.shogio.tool.MyPropertiesAccess;
import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.engin.EngineClock;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 対局用の最小限の CSA サーバ (ruby の shogi-server の、対局に使う部分だけを Java にしたもの)。
 * <p>
 * できること:
 * </p>
 * <ul>
 * <li>{@code LOGIN 名前 対局名-B,何か} (後手は {@code -W}) で入った 2 人を、同じ対局名どうしで組み合わせる。
 *     対局名は {@code 名前-持ち時間-秒読み} (秒) の形。ruby の shogi-server と同じく、
 *     {@code 名前-持ち時間-加算F} なら、秒読みではなく 1 手ごとの加算になる。{@link #setOpening} で開始局面までの指し手を決めておける</li>
 * <li>Game_Summary、AGREE / REJECT、START、指し手の中継 ({@code +7776FU,T3})、LOGOUT</li>
 * <li>合法手の確認 (core の {@link Table#createChild()} を使う。打ち歩詰め、二歩、王手放置なども反則になる)</li>
 * <li>投了、時間切れ、入玉宣言 (24 点法)、千日手、連続王手の千日手、最大手数 (config.properties の app.max.moves。無ければ 320 手)、切断</li>
 * <li>棋譜 (CSA。指し手の後ろの {@code ,'* 評価値} は {@code '** 評価値} として残す) と、通信の記録</li>
 * </ul>
 * できないこと: %% で始まる拡張コマンド (%%SETBUOY など)、観戦、レーティング。
 * <p>
 * 単独でも動かせる (ShogiO のアプリをつないで試すときなど):
 * </p>
 * <pre>{@code
 *   java -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" com.github.tand0.shogio.server.CsaServer port=4081 out=tool/build/csa-server
 * }</pre>
 */
public final class CsaServer implements Closeable {
    /** 平手の初期局面 */
    public static final List<String> HIRATE = List.of(
            "P1-KY-KE-GI-KI-OU-KI-GI-KE-KY",
            "P2 * -HI *  *  *  *  * -KA * ",
            "P3-FU-FU-FU-FU-FU-FU-FU-FU-FU",
            "P4 *  *  *  *  *  *  *  *  * ",
            "P5 *  *  *  *  *  *  *  *  * ",
            "P6 *  *  *  *  *  *  *  *  * ",
            "P7+FU+FU+FU+FU+FU+FU+FU+FU+FU",
            "P8 * +KA *  *  *  *  * +HI * ",
            "P9+KY+KE+GI+KI+OU+KI+GI+KE+KY");

    /** 対局名 (名前-持ち時間-秒読み、または 名前-持ち時間-加算F) */
    private static final Pattern GAME_NAME = Pattern.compile("^(.+)-(\\d+)-(\\d+)(F?)$");

    /** LOGIN のパスワード (対局名-手番,何か) */
    private static final Pattern PASSWORD = Pattern.compile("^(.+)-([BW])(?:,.*)?$");

    /** 指し手 */
    private static final Pattern MOVE = Pattern.compile("^[+-]\\d{4}[A-Z]{2}$");

    /** 時刻の書き方 */
    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** 最大手数 (開始局面までの指し手も数える) */
    private final int maxMoves;

    /** ポート */
    private final int port;

    /** 棋譜を置くフォルダ */
    private final Path kifuDir;

    /** 通信の記録 */
    private final PrintWriter log;

    /** Game_ID の先頭に付ける名前 */
    private final String event;

    /** 対局名ごとの、開始局面までの指し手 */
    private final Map<String, List<String>> openings = new ConcurrentHashMap<>();

    /** 相手を待っている人 (対局名ごとに [先手, 後手]) */
    private final Map<String, Player[]> waiting = new HashMap<>();

    /** 終わった対局の棋譜 */
    private final BlockingQueue<Path> finished = new LinkedBlockingQueue<>();

    /** つないでいる人 */
    private final List<Player> players = Collections.synchronizedList(new ArrayList<>());

    /** 接続ごとのスレッド */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** 時間切れを見るタイマー */
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        final Thread t = new Thread(r, "csa-server-timer");
        t.setDaemon(true);
        return t;
    });

    /** 待ち受け */
    private ServerSocket serverSocket;

    /**
     * サーバを作る (まだ待ち受けない。{@link #start()} で待ち受ける)
     * @param port ポート
     * @param out 記録を置くフォルダ (server.log と、棋譜のフォルダ kifu を作る)
     * @param event Game_ID の先頭に付ける名前
     * @param maxMoves 最大手数
     * @throws IOException フォルダやファイルを作れない場合
     */
    public CsaServer(int port, Path out, String event, int maxMoves) throws IOException {
        this.maxMoves = maxMoves;
        this.port = port;
        this.event = event;
        this.kifuDir = out.resolve("kifu");
        Files.createDirectories(kifuDir);
        this.log = new PrintWriter(Files.newBufferedWriter(out.resolve("server.log"), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND), true);
    }

    /**
     * 対局名に、開始局面までの指し手を決める (決めていない対局名は平手から)
     * @param gameName 対局名
     * @param moves 指し手をつなげたもの ({@code +7776FU-3334FU})
     * @throws IllegalArgumentException 指し手が読めない、または反則の場合
     */
    public void setOpening(String gameName, String moves) {
        if ((moves.length() % 7) != 0) {
            throw new IllegalArgumentException("指し手が読めません: " + moves);
        }
        final List<String> list = new ArrayList<>();
        Table table = new Table(null, 0);
        for (int i = 0; i < moves.length(); i += 7) {
            final String move = moves.substring(i, i + 7);
            table = nextTable(table, move);
            if (table == null) {
                throw new IllegalArgumentException("反則の指し手です: " + move + " (" + moves + ")");
            }
            list.add(move);
        }
        openings.put(gameName, List.copyOf(list));
        log("INFO", "opening " + gameName + " " + moves);
    }

    /**
     * 待ち受けを始める
     * @throws IOException 待ち受けられない場合
     */
    public void start() throws IOException {
        serverSocket = new ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"));
        log("INFO", "start port=" + port);
        final Thread accept = new Thread(this::acceptLoop, "csa-server-accept");
        accept.setDaemon(true);
        accept.start();
    }

    /**
     * 次に終わった対局の棋譜を待つ
     * @param timeout 待つ時間
     * @param unit 時間の単位
     * @return 棋譜のファイル (時間内に終わらなければ null)
     * @throws InterruptedException 割り込まれた場合
     */
    public Path pollFinished(long timeout, TimeUnit unit) throws InterruptedException {
        return finished.poll(timeout, unit);
    }

    /** 止める (つないでいる人も切る) */
    @Override
    public void close() {
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException e) {
            log("WARN", "close: " + e.getMessage());
        }
        synchronized (players) {
            new ArrayList<>(players).forEach(Player::close);
        }
        executor.shutdownNow();
        timer.shutdownNow();
        log("INFO", "shutdown");
        log.close();
    }

    /** 接続を受け付け続ける */
    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                final Socket socket = serverSocket.accept();
                executor.execute(() -> serve(socket));
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    log("WARN", "accept: " + e.getMessage());
                }
            }
        }
    }

    /**
     * 1 つの接続の行を読み続ける
     * @param socket 接続
     */
    private void serve(Socket socket) {
        final Player p;
        try {
            p = new Player(socket);
        } catch (IOException e) {
            log("WARN", "connect: " + e.getMessage());
            return;
        }
        players.add(p);
        try {
            String line;
            while ((line = p.in.readLine()) != null) {
                if (!handle(p, line.strip())) {
                    break;
                }
            }
        } catch (IOException e) {
            if (!p.closed) {
                log("WARN", p.label() + " read: " + e.getMessage());
            }
        } finally {
            disconnected(p);
            p.close();
            players.remove(p);
        }
    }

    /**
     * 1 行を処理する
     * @param p 送ってきた人
     * @param line 行
     * @return false: 接続を閉じる
     */
    private boolean handle(Player p, String line) {
        if (line.isEmpty()) {
            return true;  // 接続を保つための空行
        }
        if (p.name == null) {
            return login(p, line);
        }
        log("INFO", p.name + "< " + line);
        if (line.equals("LOGOUT")) {
            p.send("LOGOUT:completed\n");
            return false;
        }
        final Game game = p.game;
        if (line.startsWith("%%") || (game == null)) {
            log("WARN", p.name + " ignored: " + line);
        } else if (line.startsWith("AGREE")) {
            game.agree(p);
        } else if (line.startsWith("REJECT")) {
            game.reject(p);
        } else {
            game.onMessage(p, line, EngineClock.now());
        }
        return true;
    }

    /**
     * LOGIN を処理し、相手がいれば対局を始める
     * @param p 送ってきた人
     * @param line 行
     * @return false: 接続を閉じる
     */
    private boolean login(Player p, String line) {
        final String[] split = line.split("\\s+");
        final Matcher pass = (split.length >= 3) ? PASSWORD.matcher(split[2]) : null;
        if (!split[0].equals("LOGIN") || (pass == null) || !pass.matches()
                || !GAME_NAME.matcher(pass.group(1)).matches()) {
            log("WARN", "login incorrect: " + (line.startsWith("LOGIN") ? split[0] + " " + (split.length > 1 ? split[1] : "") : line));
            p.send("LOGIN:incorrect\n");
            return false;
        }
        final String gameName = pass.group(1);
        final int side = pass.group(2).equals("B") ? 0 : 1;
        Game game = null;
        synchronized (waiting) {
            final Player[] pair = waiting.computeIfAbsent(gameName, k -> new Player[2]);
            if ((pair[side] != null) && !pair[side].closed) {
                log("WARN", "login twice: " + split[1] + " " + gameName + " " + pass.group(2));
                p.send("LOGIN:incorrect\n");
                return false;
            }
            p.name = split[1];
            p.send("LOGIN:" + p.name + " OK\n");
            log("INFO", "login " + p.name + " " + gameName + " " + pass.group(2));
            pair[side] = p;
            if ((pair[0] != null) && (pair[1] != null)) {
                waiting.remove(gameName);
                game = new Game(gameName, pair[0], pair[1]);
            }
        }
        if (game != null) {
            game.begin();
        }
        return true;
    }

    /**
     * 接続が切れた人の後始末
     * @param p 切れた人
     */
    private void disconnected(Player p) {
        synchronized (waiting) {
            waiting.values().forEach(pair -> {
                for (int i = 0; i < pair.length; i++) {
                    if (pair[i] == p) {
                        pair[i] = null;
                    }
                }
            });
        }
        if (p.game != null) {
            p.game.disconnected(p);
        }
        if (p.name != null) {
            log("INFO", "logout " + p.name);
        }
    }

    /**
     * 記録に 1 行書く
     * @param level INFO、WARN など
     * @param message 内容
     */
    void log(String level, String message) {
        synchronized (log) {
            log.println(LocalDateTime.now().format(LOG_TIME) + " [" + level + "] " + message);
        }
    }

    /**
     * 指し手を指した後の局面を作る
     * @param now 今の局面
     * @param move CSA の指し手 ({@code +7776FU})
     * @return 指した後の局面 (読めない、手番が違う、または反則なら null)
     */
    static Table nextTable(Table now, String move) {
        if (!MOVE.matcher(move).matches() || ((move.charAt(0) == '+') != (now.getSide() == 0))) {
            return null;
        }
        final Table next;
        try {
            next = new Table(now, Table.changeTeStringToInt(move));
        } catch (RuntimeException e) {
            return null;
        }
        final List<AbstractTable> children = now.createChild();
        if ((children.size() == 1) && key(children.getFirst().table).equals(key(now))) {
            return next;  // 入玉宣言できる局面では合法手を作らないので、確かめずに通す
        }
        final String key = key(next);
        for (AbstractTable child : children) {
            if (key(child.table).equals(key)) {
                return next;
            }
        }
        return null;
    }

    /**
     * 局面を表す文字列 (盤面、持ち駒、手番。千日手を調べるのに使う)
     * @param table 局面
     * @return 文字列
     */
    static String key(Table table) {
        return table.toString();
    }

    /** {@link #repetition} の返り値: 千日手ではない */
    static final int NO_REPETITION = -2;

    /** {@link #repetition} の返り値: 千日手で引き分け */
    static final int DRAW = -1;

    /**
     * 千日手かを調べる。最後の局面が 4 回目なら千日手。
     * 最後の局面が初めて出てから後の手が、片方だけ全部王手だったら、その側の負け (連続王手の千日手)
     * @param history 今までの局面 ({@link #key} の文字列。最後の行が手番)
     * @param checks history[i] にした手が王手だったか
     * @return {@link #NO_REPETITION}、{@link #DRAW}、または負けた側 (0: 先手、1: 後手)
     */
    static int repetition(List<String> history, List<Boolean> checks) {
        final String last = history.getLast();
        if (Collections.frequency(history, last) < 4) {
            return NO_REPETITION;
        }
        final boolean[] allCheck = {true, true};
        for (int i = history.indexOf(last) + 1; i < history.size(); i++) {
            final int mover = history.get(i - 1).strip().endsWith("-") ? 1 : 0;  // history[i] にした手を指した側
            allCheck[mover] &= checks.get(i);
        }
        if (allCheck[0] == allCheck[1]) {
            return DRAW;
        }
        return allCheck[0] ? 0 : 1;
    }

    /**
     * 王手が掛かっているか
     * @param table 局面
     * @return 手番の側の玉に王手が掛かっていれば true
     */
    static boolean isCheck(Table table) {
        return new AllBitboard(table).isKingAttacked(table.getSide());
    }

    /** つないでいる 1 人 */
    final class Player {
        /** 接続 */
        final Socket socket;
        /** 読み込み */
        final BufferedReader in;
        /** 書き込み */
        final Writer out;
        /** ログイン名 (ログイン前は null) */
        volatile String name;
        /** 指している対局 */
        volatile Game game;
        /** 切れたら true */
        volatile boolean closed;

        /**
         * 接続から作る
         * @param socket 接続
         * @throws IOException 読み書きを用意できない場合
         */
        Player(Socket socket) throws IOException {
            this.socket = socket;
            this.in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            this.out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
        }

        /**
         * 送る (改行を含めて渡す)
         * @param text 送る文字
         */
        synchronized void send(String text) {
            if (closed) {
                return;
            }
            for (String line : text.split("\n")) {
                log("INFO", label() + "> " + line);
            }
            try {
                out.write(text);
                out.flush();
            } catch (IOException e) {
                log("WARN", label() + " write: " + e.getMessage());
            }
        }

        /** 記録に書く名前
         * @return 名前 (ログイン前は接続元)
         */
        String label() {
            return (name != null) ? name : String.valueOf(socket.getRemoteSocketAddress());
        }

        /** 切る */
        void close() {
            closed = true;
            try {
                socket.close();
            } catch (IOException ignored) {
                // 切れていれば何もしない
            }
        }
    }

    /** 1 局 */
    final class Game {
        /** 対局名 */
        final String name;
        /** Game_ID */
        final String id;
        /** [先手, 後手] */
        final Player[] sides;
        /** 持ち時間 (秒) */
        final int total;
        /** 秒読み (秒) */
        final int byoyomi;
        /** 指した後に、自分の残り時間に足す時間 (秒) */
        final int increment;
        /** 残り時間 (秒。[先手, 後手]) */
        final int[] remain = new int[2];
        /** AGREE したか ([先手, 後手]) */
        final boolean[] agreed = new boolean[2];
        /** 手番でないときに来た行 ([先手, 後手]) */
        final List<Deque<String>> deferred = List.of(new ArrayDeque<>(), new ArrayDeque<>());
        /** 開始局面までの指し手 */
        final List<String> opening;
        /** 今までの局面 (平手の初期局面から) */
        final List<String> history = new ArrayList<>();
        /** history[i] にした手が王手だったか (history[0] は false) */
        final List<Boolean> checks = new ArrayList<>();
        /** 棋譜 */
        final Path file;
        /** 棋譜の書き込み */
        final PrintWriter fh;
        /** 今の局面 */
        Table now = new Table(null, 0);
        /** 手番の人が考え始めた時刻 (ミリ秒) */
        long startMs;
        /** 始まったら true */
        boolean started;
        /** 終わったら true */
        boolean over;
        /** 時間切れの予定 */
        ScheduledFuture<?> timeout;

        /**
         * 対局を作る
         * @param name 対局名
         * @param black 先手
         * @param white 後手
         */
        Game(String name, Player black, Player white) {
            this.name = name;
            this.sides = new Player[] {black, white};
            final Matcher m = GAME_NAME.matcher(name);
            if (!m.matches()) {
                throw new IllegalArgumentException(name);
            }
            this.total = Integer.parseInt(m.group(2));
            final int extra = Integer.parseInt(m.group(3));
            final boolean fischer = !m.group(4).isEmpty();
            this.byoyomi = fischer ? 0 : extra;
            this.increment = fischer ? extra : 0;
            remain[0] = total;
            remain[1] = total;
            this.opening = openings.getOrDefault(name, List.of());
            final String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
            this.id = event + "+" + name + "+" + black.name + "+" + white.name + "+" + time;
            this.file = kifuDir.resolve(id.replaceAll("[^A-Za-z0-9_.+-]", "_") + ".csa");
            PrintWriter w;
            try {
                w = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8), true);
            } catch (IOException e) {
                log("WARN", "kifu: " + e.getMessage());
                w = new PrintWriter(Writer.nullWriter());
            }
            this.fh = w;
            black.game = this;
            white.game = this;
        }

        /**
         * 棋譜に 1 行書く (どの OS でも改行は LF)
         * @param line 行
         */
        private void write(String line) {
            fh.print(line);
            fh.print('\n');
            fh.flush();
        }

        /**
         * 指した側の残り時間から使った時間を引き、加算時間を足す
         * @param side 指した側
         * @param used 使った時間 (秒)
         */
        private void spend(int side, int used) {
            remain[side] = Math.max(0, remain[side] - used) + increment;
        }

        /** Game_Summary を送り、棋譜の頭を書く */
        synchronized void begin() {
            history.add(key(now));
            checks.add(false);
            final List<String> moveLines = new ArrayList<>();
            for (String move : opening) {
                spend(now.getSide(), 1);  // T1 として送るので、クライアントの数え方に合わせる
                now = new Table(now, Table.changeTeStringToInt(move));
                history.add(key(now));
                checks.add(isCheck(now));
                moveLines.add(move + ",T1");
            }
            log("INFO", "game " + id);
            write("V2");
            write("N+" + sides[0].name);
            write("N-" + sides[1].name);
            write("'" + MaxMoves.KEY + maxMoves);
            write("'Least_Time_Per_Move:0");
            write("$EVENT:" + id);
            write("$START_TIME:" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")));
            HIRATE.forEach(this::write);
            write("+");
            if (!opening.isEmpty()) {
                write("'buoy game starting with " + opening.size() + " moves");
                for (String move : opening) {
                    write(move);
                    write("T1");
                }
            }
            for (int side = 0; side < 2; side++) {
                final StringBuilder b = new StringBuilder();
                b.append("BEGIN Game_Summary\n")
                        .append("Protocol_Version:1.2\n")
                        .append("Protocol_Mode:Server\n")
                        .append("Format:Shogi 1.0\n")
                        .append("Declaration:Jishogi 24\n")
                        .append("Game_ID:").append(id).append('\n')
                        .append("Name+:").append(sides[0].name).append('\n')
                        .append("Name-:").append(sides[1].name).append('\n')
                        .append("Your_Turn:").append(side == 0 ? '+' : '-').append('\n')
                        .append("Rematch_On_Draw:NO\n")
                        .append("To_Move:").append(now.getSide() == 0 ? '+' : '-').append('\n')
                        .append(MaxMoves.KEY).append(maxMoves).append('\n')
                        .append("BEGIN Time\n")
                        .append("Time_Unit:1sec\n")
                        .append("Total_Time:").append(total).append('\n')
                        .append("Byoyomi:").append(byoyomi).append('\n')
                        .append("Increment:").append(increment).append('\n')
                        .append("Least_Time_Per_Move:0\n")
                        .append("END Time\n")
                        .append("BEGIN Position\n");
                HIRATE.forEach(l -> b.append(l).append('\n'));
                b.append("+\n");
                moveLines.forEach(l -> b.append(l).append('\n'));
                b.append("END Position\n")
                        .append("END Game_Summary\n");
                sides[side].send(b.toString());
            }
        }

        /**
         * AGREE を受け取る。両方そろったら始める
         * @param p 送ってきた人
         */
        synchronized void agree(Player p) {
            if (started || over) {
                return;
            }
            agreed[sideOf(p)] = true;
            if (agreed[0] && agreed[1]) {
                started = true;
                for (Player s : sides) {
                    s.send("START:" + id + "\n");
                }
                startMs = EngineClock.now();
                scheduleTimeout();
            }
        }

        /**
         * REJECT を受け取る。対局はしない
         * @param p 送ってきた人
         */
        synchronized void reject(Player p) {
            if (started || over) {
                return;
            }
            for (Player s : sides) {
                s.send("REJECT:" + id + " by " + p.name + "\n");
            }
            finish("reject", -1, null);
        }

        /**
         * 指し手などを受け取る
         * @param p 送ってきた人
         * @param line 行 ({@code +7776FU,'* 30} など)
         * @param receivedMs 受け取った時刻 (ミリ秒)
         */
        synchronized void onMessage(Player p, String line, long receivedMs) {
            if (!started || over) {
                log("WARN", p.name + " ignored (not playing): " + line);
                return;
            }
            final int side = sideOf(p);
            final int turn = now.getSide();
            if (side != turn) {
                deferred.get(side).add(line);  // 相手の手番の間に来た行は、手番が来てから処理する
                log("WARN", p.name + " deferred: " + line);
                return;
            }
            final int comma = line.indexOf(",'");
            final String body = (comma < 0) ? line : line.substring(0, comma);
            final String comment = (comma < 0) ? null : line.substring(comma + 2);
            final int used = (int) (Math.max(0L, receivedMs - startMs) / 1000L);
            if (isTimeUp(turn, used)) {
                timeUp(turn);
                return;
            }
            switch (body) {
                case TableDefine.STRING_LOS -> {
                    write("%TORYO");
                    finish("toryo", 1 - turn, "%TORYO\n#RESIGN\n");
                }
                case TableDefine.STRING_WIN -> {
                    write("%KACHI");
                    if (TableDefine.STRING_WIN.equals(now.getDeclaration())) {
                        finish("kachi", turn, "%KACHI\n#JISHOGI\n");
                    } else {
                        finish("illegal kachi", 1 - turn, "%KACHI\n#ILLEGAL_MOVE\n");
                    }
                }
                case TableDefine.STRING_DRAW -> {
                    write("%HIKIWAKE");
                    if (now.getDeclaration() != null) {
                        finish("hikiwake", -1, "#JISHOGI\n");
                    } else {
                        finish("illegal hikiwake", 1 - turn, "%HIKIWAKE\n#ILLEGAL_MOVE\n");
                    }
                }
                default -> move(turn, body, comment, used, receivedMs);
            }
        }

        /**
         * 指し手を処理する
         * @param turn 手番
         * @param body 指し手 ({@code +7776FU})
         * @param comment 指し手の後ろのコメント ({@code * 30} など。無ければ null)
         * @param used 使った時間 (秒)
         * @param receivedMs 受け取った時刻 (ミリ秒)
         */
        private void move(int turn, String body, String comment, int used, long receivedMs) {
            final Table next = nextTable(now, body);
            if (next == null) {
                write("'ILLEGAL_MOVE(" + body + ")");
                finish("illegal move", 1 - turn, "#ILLEGAL_MOVE\n");
                return;
            }
            spend(turn, used);
            for (Player s : sides) {
                s.send(body + ",T" + used + "\n");
            }
            write(body);
            write("T" + used);
            if (comment != null) {
                write("'*" + comment);
            }
            now = next;
            history.add(key(now));
            checks.add(isCheck(now));
            if (checkRepetition()) {
                return;
            }
            if (history.size() - 1 >= maxMoves) {
                finish("max_moves", -2, "#MAX_MOVES\n");
                return;
            }
            startMs = receivedMs;
            scheduleTimeout();
            final Deque<String> queue = deferred.get(now.getSide());
            while (!queue.isEmpty() && !over && (now.getSide() == 1 - turn)) {
                onMessage(sides[now.getSide()], queue.poll(), startMs);
            }
        }

        /**
         * 同じ局面が 4 回出たら千日手にする。片方がずっと王手を掛けていたら、その側の負け
         * @return 千日手で終わったら true
         */
        private boolean checkRepetition() {
            final int result = repetition(history, checks);
            if (result == NO_REPETITION) {
                return false;
            }
            if (result == DRAW) {
                finish("sennichite", -1, "#SENNICHITE\n");
            } else {
                finish("oute_sennichite", 1 - result, "#OUTE_SENNICHITE\n");
            }
            return true;
        }

        /**
         * 時間切れか (ruby の shogi-server と同じく、秒の端数は切り捨てる)
         * @param side 手番
         * @param used 使った時間 (秒)
         * @return 時間切れなら true
         */
        private boolean isTimeUp(int side, int used) {
            return ((total > 0) || (byoyomi > 0)) && (remain[side] - used + byoyomi <= 0);
        }

        /** 手番の人の持ち時間が切れる時刻に、時間切れを調べる予定を入れる */
        private void scheduleTimeout() {
            if (timeout != null) {
                timeout.cancel(false);
            }
            if ((total <= 0) && (byoyomi <= 0)) {
                return;
            }
            final int ply = history.size();
            final int side = now.getSide();
            final long at = startMs + 1000L * (remain[side] + byoyomi);
            timeout = timer.schedule(() -> onTimer(ply, side),
                    Math.max(0L, at - EngineClock.now()), TimeUnit.MILLISECONDS);
        }

        /**
         * 時間切れの予定の時刻になった
         * @param ply 予定を入れたときの局面の数
         * @param side 予定を入れたときの手番
         */
        private synchronized void onTimer(int ply, int side) {
            if (!over && (history.size() == ply)
                    && isTimeUp(side, (int) ((EngineClock.now() - startMs) / 1000L))) {
                timeUp(side);
            }
        }

        /**
         * 時間切れで終える
         * @param side 時間が切れた側
         */
        private void timeUp(int side) {
            finish("time up", 1 - side, "#TIME_UP\n");
        }

        /**
         * 接続が切れた
         * @param p 切れた人
         */
        synchronized void disconnected(Player p) {
            if (over) {
                return;
            }
            final int side = sideOf(p);
            if (!started) {
                sides[1 - side].send("REJECT:" + id + " by " + p.name + "\n");
                finish("reject", -1, null);
                return;
            }
            finish("abnormal", 1 - side, "%TORYO\n#RESIGN\n");
        }

        /**
         * 対局を終える
         * @param type 終わり方 ('summary に書く)
         * @param winner 勝った側 (0: 先手、1: 後手、-1: 引き分け、-2: 最大手数)
         * @param reason 結果の前に両方へ送る行 (null なら結果も送らない)
         */
        private void finish(String type, int winner, String reason) {
            over = true;
            if (timeout != null) {
                timeout.cancel(false);
            }
            final String[] result = new String[2];
            for (int side = 0; side < 2; side++) {
                result[side] = (winner < 0) ? "draw" : (side == winner) ? "win" : "lose";
                if (reason != null) {
                    final String end = (winner == -2) ? "#CENSORED" : (winner == -1) ? "#DRAW"
                            : (side == winner) ? "#WIN" : "#LOSE";
                    sides[side].send(reason + end + "\n");
                }
            }
            for (String line : key(now).split("\n")) {
                write("'" + line.replaceAll(" 0x[0-9a-f]{16}$", ""));
            }
            write("'summary:" + type + ":" + sides[0].name + " " + result[0] + ":" + sides[1].name + " " + result[1]);
            write("'$END_TIME:" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")));
            fh.close();
            log("INFO", "game over " + id + " " + type + " " + sides[0].name + " " + result[0]
                    + " " + sides[1].name + " " + result[1]);
            finished.add(file);
        }

        /**
         * 人の手番
         * @param p 人
         * @return 0: 先手、1: 後手
         */
        private int sideOf(Player p) {
            return (sides[0] == p) ? 0 : 1;
        }
    }

    /**
     * 単独で動かす (止めるまで動き続ける)
     * @param arg port=ポート (既定 4081)、out=記録を置くフォルダ (既定 tool/build/csa-server)
     * @throws IOException 待ち受けられない場合
     * @throws InterruptedException 割り込まれた場合
     */
    public static void main(String[] arg) throws IOException, InterruptedException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        final Map<String, String> args = new HashMap<>(Map.of("port", "4081", "out", "tool/build/csa-server"));
        for (String a : arg) {
            final int eq = a.indexOf('=');
            if (eq <= 0 || !args.containsKey(a.substring(0, eq))) {
                throw new IllegalArgumentException("port= と out= だけ使えます: " + a);
            }
            args.put(a.substring(0, eq), a.substring(eq + 1));
        }
        final Path out = Path.of(args.get("out"));
        final CsaServer server = new CsaServer(Integer.parseInt(args.get("port")), out, "csa",
                MaxMoves.parse(MyPropertiesAccess.getString(PropertyDefine.APP_MAX_MOVES)));
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        server.start();
        System.out.println("CSA サーバを動かしています。port=" + args.get("port") + " 記録=" + out.toAbsolutePath());
        while (true) {
            final Path kifu = server.pollFinished(1, TimeUnit.HOURS);
            if (kifu != null) {
                System.out.println("対局が終わりました: " + kifu);
            }
        }
    }
}
