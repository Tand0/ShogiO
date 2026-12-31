package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.Table;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 1 局分の棋譜と消費時間の記録。CSA 標準棋譜形式 (V2.2) の文字列にできる。
 * <p>
 * 将棋サーバから届いた行 (Game_Summary、指し手、終局) を、届いた順に渡す。
 * 対局の途中や、中断した後でも、そこまでの記録を取り出せる
 * </p>
 */
public class GameRecord {
    /** 棋譜にコメントとして残す Game_Summary の項目 (フィッシャー方式の時間は、CSA 形式の V2.2 では書けないため) */
    private static final List<String> COMMENT_KEYS = List.of(
            "Time_Unit:", "Total_Time:", "Byoyomi:", "Delay:", "Increment:", "Max_Moves:");

    /** 対局者の名前 (0: 先手、1: 後手) */
    private final String[] names = {"", ""};

    /** 対局の ID */
    private String gameId = "";

    /** コメントにする Game_Summary の行 */
    private final List<String> comments = new ArrayList<>();

    /** 開始局面の行 (空なら平手) */
    private final List<String> position = new ArrayList<>();

    /** 指し手と消費時間の行 */
    private final List<String> moves = new ArrayList<>();

    /** 使った時間の累計 (0: 先手、1: 後手。Time_Unit 単位) */
    private final long[] used = new long[2];

    /** 終局の意思表示 (%TORYO など。無ければ null) */
    private String command;

    /** 終局の意思表示に使った時間 (Time_Unit 単位) */
    private long commandTime;

    /** 終局の理由と結果 (#RESIGN、#WIN など) */
    private final List<String> results = new ArrayList<>();

    /** 時間の単位 (ミリ秒) */
    private long timeUnitMs = 1000L;

    /** 対局を始めた時刻 (まだなら null) */
    private LocalDateTime startTime;

    /** Game_Summary の 1 行を読む (局面の行は {@link #position(String)} に渡す)
     * @param line 将棋サーバからの行
     */
    void summary(String line) {
        if (line.startsWith("Name+:")) {
            names[0] = line.substring(6).trim();
        } else if (line.startsWith("Name-:")) {
            names[1] = line.substring(6).trim();
        } else if (line.startsWith("Game_ID:")) {
            gameId = line.substring(8).trim();
        } else if (COMMENT_KEYS.stream().anyMatch(line::startsWith)) {
            comments.add(line);
            if (line.startsWith("Time_Unit:")) {
                timeUnitMs = StatusManager.parseTimeUnit(line.substring(10));
            }
        }
    }

    /** 開始局面の 1 行を加える
     * @param line P で始まる行か、手番の行 (+ か -)
     */
    void position(String line) {
        position.add(line);
    }

    /** コメントの行を加える
     * @param line ' で始まる行
     */
    void comment(String line) {
        comments.add(line.substring(1));
    }

    /** 対局の開始を記録する */
    void start() {
        startTime = LocalDateTime.now();
    }

    /** 対局が始まっているか (START を受け取ったか)
     * @return 始まっていれば true
     */
    public boolean isStarted() {
        return startTime != null;
    }

    /** 指し手と消費時間を加える
     * @param line 指し手の行 (+7776FU,T12 など)
     */
    void move(String line) {
        final long time = Table.changeTeStringToTime(line);
        used[line.startsWith("+") ? 0 : 1] += time;
        moves.add(body(line));
        moves.add("T" + seconds(time));
    }

    /** 投了や入玉宣言の行 (%TORYO,T4 など) を加える
     * @param line 将棋サーバからの行
     * @param side 手番 (0: 先手、1: 後手)
     */
    void command(String line, int side) {
        command = body(line);
        commandTime = Table.changeTeStringToTime(line);
        used[side] += commandTime;
    }

    /** 終局の理由と結果の行 (#RESIGN、#WIN など) を加える
     * @param line 将棋サーバからの行
     */
    void result(String line) {
        results.add(line);
    }

    /** ログに出す、1 手の消費時間と両者の累計
     * @param line 指し手の行 (+7776FU,T12 など)
     * @return 例: time: +7776FU 12s (total black 12s, white 0s)
     */
    String timeLog(String line) {
        return "time: " + body(line) + " " + seconds(Table.changeTeStringToTime(line)) + "s"
                + " (total black " + seconds(used[0]) + "s, white " + seconds(used[1]) + "s)";
    }

    /** ファイル名を作る
     * @return 対局を始めた時刻のファイル名 (20270503_100000.csa)
     */
    public String fileName() {
        final LocalDateTime time = isStarted() ? startTime : LocalDateTime.now();
        return time.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".csa";
    }

    /** CSA 標準棋譜形式にする
     * @param mySide 自分の手番 (0: 先手、1: 後手)。反則のとき、どちらの反則かを決めるのに使う
     * @return 棋譜 (終わっていない対局は %CHUDAN で終わる)
     */
    public String toCsa(int mySide) {
        final List<String> out = new ArrayList<>();
        out.add("V2.2");
        out.add("N+" + names[0]);
        out.add("N-" + names[1]);
        if (!gameId.isEmpty()) {
            out.add("$EVENT:" + gameId);
        }
        if (isStarted()) {
            out.add("$START_TIME:" + startTime.format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")));
        }
        comments.forEach(c -> out.add("'" + c));
        if (position.isEmpty()) {
            out.add("PI");
            out.add("+");
        } else {
            out.addAll(position);
        }
        out.addAll(moves);
        results.forEach(r -> out.add("'" + r));
        out.add("'used +:" + seconds(used[0]) + " -:" + seconds(used[1]));
        final String end = endCommand(mySide);
        if ((command != null) && !command.equals(end)) {
            out.add("'" + command);  // 認められなかった宣言
        }
        out.add(end);
        if (command != null) {
            out.add("T" + seconds(commandTime));
        }
        return String.join("\n", out) + "\n";
    }

    /** 棋譜の終わりの行を決める
     * @param mySide 自分の手番
     * @return %TORYO など
     */
    private String endCommand(int mySide) {
        final boolean illegal = results.contains("#ILLEGAL_MOVE");
        if ((illegal && (command != null))
                || results.contains("#ILLEGAL_ACTION") || results.contains("#OUTE_SENNICHITE")) {
            // 条件を満たさない宣言、手番でないときの送信、連続王手の千日手: 負けた側の反則
            final int loser = results.contains("#LOSE") ? mySide : (1 - mySide);
            return (loser == 0) ? "%+ILLEGAL_ACTION" : "%-ILLEGAL_ACTION";
        }
        if (command != null) {
            return command;
        }
        if (illegal) {
            return "%ILLEGAL_MOVE";
        }
        if (results.contains("#TIME_UP")) {
            return "%TIME_UP";
        }
        if (results.contains("#SENNICHITE")) {
            return "%SENNICHITE";
        }
        return "%CHUDAN";  // 中断、最大手数での打ち切り、まだ終わっていない対局
    }

    /** 消費時間やコメントを除いた部分
     * @param line 将棋サーバからの行
     * @return 最初のカンマより前
     */
    private static String body(String line) {
        final int comma = line.indexOf(',');
        return (comma < 0) ? line : line.substring(0, comma);
    }

    /** Time_Unit 単位の時間を秒にする
     * @param time 時間 (Time_Unit 単位)
     * @return 秒 (1 秒未満は切り捨て)
     */
    private long seconds(long time) {
        return time * timeUnitMs / 1000L;
    }
}
