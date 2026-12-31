package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.Table;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * 相手の指し手を人が入力する対局の進行と時計 (通信は {@link HandServer})。
 * <p>
 * 対戦サーバが使えないときのための対局で、AI (StatusManager) には本物の将棋サーバと同じ行を返す。
 * 時間は手番の側に付ける。相手の手を入力するのにかかった時間は、相手の消費時間になる。
 * 確定した手は取り消せない。
 * 持ち時間が無くなっても自動では負けにしない (判定は審判がするので、操作者が終局を選ぶ)
 * </p>
 */
public class HandGame {
    /** 終局の理由 */
    public enum End {
        /** 投了 */ RESIGN,
        /** 入玉宣言 (勝ち) */ DECLARE,
        /** 引き分けの宣言 (24 点法)。選手権の規定には無いので負けになる */ DRAW_DECLARE,
        /** 時間切れ */ TIME_UP,
        /** 反則 */ ILLEGAL,
        /** 千日手 */ SENNICHITE,
        /** 最大手数 */ MAX_MOVES,
        /** 中断 */ CHUDAN
    }

    /** 対局の条件
     * @param aiSide AI の手番 (0: 先手、1: 後手)
     * @param names 対局者名 (0: 先手、1: 後手)
     * @param total 持ち時間 (秒)
     * @param increment 自分の手番ごとに足す時間 (秒)
     * @param start 始める局面
     */
    public record Config(int aiSide, String[] names, long total, long increment, HandStart start) {
        /** 次の手に使える残り時間 (この手番で足される時間を含む)
         * @param side 0: 先手、1: 後手
         * @return 秒
         */
        public long remain(int side) {
            return total + (increment * (start.count(side) + 1L)) - start.used(side);
        }
    }

    /** 画面に出す内容
     * @param connected AI とつながっているか
     * @param table 今の局面
     * @param ply 手数
     * @param lastMove 最後の手 (▲７六歩(77) など。無ければ空)
     * @param lastSide 最後の手を指した側 (無ければ -1)
     * @param used 消費時間の累計 (秒。考えている途中の時間を含む)
     * @param remain 残り時間 (秒)
     * @param thinking この手に使っている時間 (秒)
     * @param repeatedPly 同じ局面が 4 回目になった手数 (千日手。なければ 0)。AI が次の手を指しても消えない
     * @param end 終局の理由 (対局中は null)
     * @param loser 負けた側 (引き分けと中断は -1)
     */
    public record View(boolean connected, Table table, int ply, String lastMove, int lastSide,
                       long[] used, long[] remain, long thinking, int repeatedPly, End end, int loser) {
    }

    /** 対局の条件 */
    private final Config config;

    /** 時計 (ミリ秒) */
    private final LongSupplier clock;

    /** 棋譜 */
    private final GameRecord record = new GameRecord();

    /** 対局の ID */
    private final String id;

    /** 開始局面からの局面 */
    private final List<Table> tables;

    /** 始めた後の指し手と消費時間 */
    private final List<String> moves = new ArrayList<>();

    /** 最後の手の表示 */
    private String lastMove = "";

    /** 最後の手を指した側 */
    private int lastSide = -1;

    /** 消費時間の累計 (秒) */
    private final long[] used = new long[2];

    /** 指した手の数 */
    private final int[] count = new int[2];

    /** 今の手番が始まった時刻 (ミリ秒) */
    private long turnStart;

    /** 対局が始まっているか */
    private boolean started;

    /** AI とつながっているか (START を送ってから、切れるまで) */
    private boolean connected;

    /** 同じ局面が 4 回目になった手数 (なければ 0) */
    private int repeatedPly;

    /** 終局の理由 */
    private End end;

    /** 負けた側 */
    private int loser = -1;

    /** コンストラクタ
     * @param config 対局の条件
     * @param clock 時計 (ミリ秒)
     */
    public HandGame(Config config, LongSupplier clock) {
        this.config = config;
        this.clock = clock;
        this.id = "hand-" + System.currentTimeMillis();
        final HandStart start = config.start();
        this.tables = new ArrayList<>(start.tables());
        for (int side = 0; side < 2; side++) {
            used[side] = start.used(side);
            count[side] = start.count(side);
        }
        if (!start.moves().isEmpty()) {
            setLast(tables.get(tables.size() - 2), start.moves().getLast());
        }
        checkRepetition();
        for (String line : header(config.total(), start.maxMoves())) {
            record.summary(line);
        }
        start.position().forEach(record::position);
        record.comment(start.comment());
        start.moves().forEach(record::move);
    }

    /** AI の手番
     * @return 0: 先手、1: 後手
     */
    public int aiSide() {
        return config.aiSide();
    }

    /** Game_Summary のうち、局面より前の行
     * @param total 持ち時間 (秒)
     * @param maxMoves 最大手数
     * @return 行
     */
    private List<String> header(long total, int maxMoves) {
        return List.of(
                "Game_ID:" + id,
                "Name+:" + config.names()[0],
                "Name-:" + config.names()[1],
                "Your_Turn:" + ((config.aiSide() == 0) ? "+" : "-"),
                MaxMoves.KEY + maxMoves,
                "Time_Unit:1sec",
                "Total_Time:" + total,
                "Byoyomi:0",
                "Increment:" + config.increment());
    }

    /** AI に送る対局の情報。つなぎ直したときは、そこまでの指し手も入る
     * @return 行
     */
    synchronized List<String> summary() {
        // AI は「持ち時間 + 加算時間 × 自分の手数 - 指し手の消費時間」で残り時間を計算する。
        // 指し手に表れない分 (審判が指定した消費時間、開始局面の前の手の加算時間) を、持ち時間に含めて渡す
        final int ai = config.aiSide();
        final HandStart start = config.start();
        final long before = start.count(ai)
                - start.moves().stream().filter(m -> m.startsWith((ai == 0) ? "+" : "-")).count();
        final List<String> lines = new ArrayList<>(List.of("BEGIN Game_Summary"));
        // AI は、受け取った指し手だけを数える。開始局面の前に指されていた手の分は、最大手数から引いて渡す
        lines.addAll(header(config.total() + (config.increment() * before) - start.adjust()[ai],
                Math.max(1, start.maxMoves() - start.before())));
        lines.add("BEGIN Position");
        lines.addAll(start.position());
        lines.addAll(start.moves());
        lines.addAll(moves);
        lines.add("END Position");
        lines.add("END Game_Summary");
        return lines;
    }

    /** AI の準備ができた。初めてなら対局を始めて、時計を動かす
     * @return AI に送る行
     */
    synchronized List<String> ready() {
        if (!started) {
            started = true;
            turnStart = clock.getAsLong();
            record.start();
        }
        connected = true;
        return List.of("START:" + id);
    }

    /** AI との接続が切れた (時計は止めない) */
    synchronized void disconnected() {
        connected = false;
    }

    /** 終わっているか
     * @return 終わっていれば true
     */
    public synchronized boolean isFinished() {
        return end != null;
    }

    /** 今の局面
     * @return 局面
     */
    public synchronized Table table() {
        return tables.getLast();
    }

    /** 相手の手を入力できるか
     * @return 対局中で、AI とつながっていて、相手の手番なら true
     */
    public synchronized boolean isOpponentTurn() {
        return started && connected && (end == null) && (table().getSide() != config.aiSide());
    }

    /** 相手の手を指す
     * @param move CSA 形式の指し手
     * @return AI に送る行 (指せない場合は空)
     */
    synchronized List<String> opponentMove(String move) {
        return (isOpponentTurn() && HandMoves.legal(table()).contains(move)) ? move(move) : List.of();
    }

    /** AI から届いた行を処理する
     * @param line 指し手 (+7776FU)、%TORYO、%KACHI、%HIKIWAKE など
     * @return AI に送る行
     */
    synchronized List<String> aiLine(String line) {
        final int ai = config.aiSide();
        if (!started || (end != null) || (table().getSide() != ai)) {
            return List.of();
        }
        final String body = line.split(",", 2)[0];
        return switch (body) {
            case "%TORYO" -> finish(End.RESIGN, ai, body);
            case "%KACHI" -> finish(End.DECLARE, 1 - ai, body);
            case "%HIKIWAKE" -> finish(End.DRAW_DECLARE, ai, body);
            default -> {
                if (!body.startsWith("+") && !body.startsWith("-")) {
                    yield List.of();
                }
                yield HandMoves.legal(table()).contains(body) ? move(body) : finish(End.ILLEGAL, ai, null);
            }
        };
    }

    /** 操作者が終局を選んだ
     * @param reason 終局の理由
     * @param loser 負けた側 (引き分けと中断は -1)
     * @return AI に送る行
     */
    synchronized List<String> operatorEnd(End reason, int loser) {
        if (end != null) {
            return List.of();
        }
        // 投了と宣言は手番の側だけができる
        final String command = switch (reason) {
            case RESIGN -> "%TORYO";
            case DECLARE -> "%KACHI";
            default -> null;
        };
        return finish(reason, loser, command);
    }

    /** この手に使った時間 (秒未満は切り捨て)
     * @return 秒
     */
    private long elapsed() {
        return (started && (end == null)) ? Math.max(0, (clock.getAsLong() - turnStart) / 1000L) : 0;
    }

    /** 指し手を進める
     * @param move CSA 形式の指し手
     * @return AI に送る行
     */
    private List<String> move(String move) {
        final Table old = table();
        final int side = old.getSide();
        final long time = elapsed();
        turnStart = clock.getAsLong();
        final String line = move + ",T" + time;
        used[side] += time;
        count[side]++;
        moves.add(line);
        record.move(line);
        tables.add(HandMoves.apply(old, move));
        setLast(old, line);
        checkRepetition();
        final List<String> out = new ArrayList<>(List.of(line));
        if ((config.start().maxMoves() <= ply()) && !HandMoves.legal(table()).isEmpty()) {
            out.addAll(finish(End.MAX_MOVES, -1, null));
        }
        return out;
    }

    /** 今の局面が 4 回目なら、その手数を覚える (判定は審判がするので、対局は止めない) */
    private void checkRepetition() {
        if ((repeatedPly == 0) && (4 <= tables.stream().filter(table()::equals).count())) {
            repeatedPly = ply();
        }
    }

    /** 最後の手を覚える
     * @param old 指す前の局面
     * @param line 指し手と消費時間
     */
    private void setLast(Table old, String line) {
        lastMove = HandMoves.describe(old, line.split(",", 2)[0]);
        lastSide = old.getSide();
    }

    /** 対局を終える
     * @param reason 理由
     * @param loserSide 負けた側 (引き分けと中断は -1)
     * @param command 投了や宣言 (無ければ null)
     * @return AI に送る行
     */
    private List<String> finish(End reason, int loserSide, String command) {
        final List<String> out = new ArrayList<>();
        final int side = table().getSide();
        final long time = elapsed();
        if (command != null) {
            used[side] += time;
            out.add(command + ",T" + time);
            record.command(out.getFirst(), side);
        }
        out.add(switch (reason) {
            case RESIGN -> "#RESIGN";
            case DECLARE -> "#JISHOGI";
            case DRAW_DECLARE, ILLEGAL -> "#ILLEGAL_MOVE";
            case TIME_UP -> "#TIME_UP";
            case SENNICHITE -> "#SENNICHITE";
            case MAX_MOVES -> "#MAX_MOVES";
            case CHUDAN -> "#CHUDAN";
        });
        if (0 <= loserSide) {
            out.add((loserSide == config.aiSide()) ? "#LOSE" : "#WIN");
        } else if (reason == End.SENNICHITE) {
            out.add("#DRAW");
        } else if (reason == End.MAX_MOVES) {
            out.add("#CENSORED");
        }
        out.stream().filter(l -> l.startsWith("#")).forEach(record::result);
        end = reason;
        loser = loserSide;
        return out;
    }

    /** 手数
     * @return 手数
     */
    private int ply() {
        return config.start().ply() + moves.size();
    }

    /** 画面に出す内容を取り出す
     * @return 画面に出す内容
     */
    public synchronized View view() {
        final int side = table().getSide();
        final long thinking = elapsed();
        final long[] nowUsed = used.clone();
        nowUsed[side] += thinking;
        final long[] remain = new long[2];
        for (int s = 0; s < 2; s++) {
            // 加算時間は、自分の手番になるごとに足す
            remain[s] = config.total() + (config.increment() * (count[s] + ((s == side) ? 1L : 0L))) - nowUsed[s];
        }
        return new View(connected, table(), ply(), lastMove, lastSide,
                nowUsed, remain, thinking, repeatedPly, end, loser);
    }

    /** 今までの棋譜 (対局の途中なら %CHUDAN で終わる)
     * @return CSA 標準棋譜形式の棋譜
     */
    public synchronized String toCsa() {
        return record.toCsa(config.aiSide());
    }

    /** 棋譜のファイル名
     * @return ファイル名 (20270503_100000_hand.csa)
     */
    public synchronized String fileName() {
        return record.fileName().replace(".csa", "_hand.csa");
    }
}
