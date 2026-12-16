package com.github.tand0.shogio.usi;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CSA の Game_Summary (BEGIN Game_Summary ～ END Game_Summary) を読んだ結果
 */
public final class GameSummary {
    /** 自分の手番 (+ か -) */
    private char yourTurn = '+';

    /** 開始局面 (それまでに指された手も指した後の局面) */
    private final CsaBoard board = new CsaBoard();

    /** 時間の単位 (ミリ秒) */
    private long timeUnitMs = 1000;

    /** 持ち時間 (時間の単位で数えた値) */
    private long totalTime;

    /** 秒読み (時間の単位で数えた値) */
    private long byoyomi;

    /** 1 手ごとに足す時間 (時間の単位で数えた値) */
    private long increment;

    /** Time_Unit の値 (1sec、1min、100msec など) */
    private static final Pattern TIME_UNIT = Pattern.compile("^(\\d+(?:\\.\\d+)?)\\s*(msec|sec|min)$");

    /** 使わない (parse で作る) */
    private GameSummary() {
    }

    /**
     * Game_Summary を読む
     * @param lines BEGIN Game_Summary と END Game_Summary の間の行
     * @return 読んだ結果
     */
    public static GameSummary parse(List<String> lines) {
        GameSummary s = new GameSummary();
        boolean position = false;
        for (String line : lines) {
            if (line.equals("BEGIN Position")) {
                position = true;
            } else if (line.equals("END Position")) {
                position = false;
            } else if (position) {
                s.board.readPositionLine(line);
            } else if (line.startsWith("Your_Turn:")) {
                s.yourTurn = line.charAt("Your_Turn:".length());
            } else if (line.startsWith("Time_Unit:")) {
                s.timeUnitMs = parseTimeUnit(line.substring("Time_Unit:".length()));
            } else if (line.startsWith("Total_Time:")) {
                s.totalTime = Long.parseLong(line.substring("Total_Time:".length()).trim());
            } else if (line.startsWith("Byoyomi:")) {
                s.byoyomi = Long.parseLong(line.substring("Byoyomi:".length()).trim());
            } else if (line.startsWith("Increment:")) {
                s.increment = Long.parseLong(line.substring("Increment:".length()).trim());
            }
        }
        return s;
    }

    /**
     * Time_Unit の値をミリ秒にする
     * @param text 1sec、1min、100msec など
     * @return ミリ秒
     */
    static long parseTimeUnit(String text) {
        Matcher m = TIME_UNIT.matcher(text.trim().toLowerCase(Locale.ROOT));
        if (!m.matches()) {
            throw new IllegalArgumentException("Time_Unit が分かりません: " + text);
        }
        final double value = Double.parseDouble(m.group(1));
        final long unit = switch (m.group(2)) {
            case "msec" -> 1;
            case "sec" -> 1000;
            default -> 60_000;
        };
        return Math.round(value * unit);
    }

    /**
     * 自分の手番
     * @return true: 先手
     */
    public boolean isSente() {
        return yourTurn == '+';
    }

    /**
     * 開始局面
     * @return 開始局面
     */
    public CsaBoard board() {
        return board;
    }

    /**
     * 時間の単位
     * @return ミリ秒
     */
    public long timeUnitMs() {
        return timeUnitMs;
    }

    /**
     * 時計を作る
     * @return 持ち時間、秒読み、加算をミリ秒にした時計
     */
    public UsiClock newClock() {
        return new UsiClock(totalTime * timeUnitMs, byoyomi * timeUnitMs, increment * timeUnitMs);
    }
}
