package com.github.tand0.shogio.fight;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 探索の設定を変えた版と、変えない版を、一覧の上から順に対局させる。
 * <p>
 * {@code tool\run_tune.bat} で、Claude Code や Android Studio とは別のプロセスで動かす。
 * 一覧 (既定は tool/tune.json) は JSON の配列で、1 つの条件に name (名前)、games (局数)、time (持ち時間の秒)、
 * inc (1 手ごとに足す秒)、tune (設定) を書く。tune の中の名前は FightMatch の tune= と同じ。推論の速さは、タブレットに合わせる。
 * </p>
 * <ul>
 * <li>途中で止めても、もう一度動かすと、終わっていない局から続ける (指しかけの局は、始めから指し直す)</li>
 * <li>out に {@value #STOP_FILE} という名前のファイルを置くと、今の局が終わったところで止まる</li>
 * <li>{@value #CHECK_GAMES} 局を終えて {@value #GIVE_UP_WINS} 勝以下なら、その条件をやめて次へ進む</li>
 * <li>勝敗の一覧は、1 局終わるたびに out の {@value #SUMMARY_FILE} に書き直す</li>
 * </ul>
 */
public final class TuneMatch {
    /** 止めるときに置くファイルの名前 */
    static final String STOP_FILE = "stop";

    /** 勝敗の一覧の名前 */
    static final String SUMMARY_FILE = "summary.txt";

    /** この局数を終えたら、続けるかを決める */
    static final int CHECK_GAMES = 10;

    /** CHECK_GAMES 局で、勝ちがこの数以下ならやめる */
    static final int GIVE_UP_WINS = 3;

    /** 95% の範囲を求めるときの値 */
    private static final double Z = 1.96;

    /**
     * 1 つの条件
     * @param name 名前 (記録を置くフォルダの名前にもなる)
     * @param games 局数
     * @param time 持ち時間 (秒)
     * @param inc 1 手ごとに足す時間 (秒)
     * @param tune 探索の設定
     */
    record Condition(String name, int games, int time, int inc, String tune) { }

    /**
     * 勝敗
     * @param win 勝ち
     * @param lose 負け
     * @param draw 引き分け
     */
    record Score(int win, int lose, int draw) {
        /** 終わった局数
         * @return 局数
         */
        int games() {
            return win + lose + draw;
        }

        /** 続けても見込みが無いか
         * @return true: やめる
         */
        boolean isGiveUp() {
            return (games() >= CHECK_GAMES) && (win + draw / 2.0 <= GIVE_UP_WINS);
        }

        /** 勝率の 95% の範囲 (ウィルソンの方法。引き分けは 0.5 勝)
         * @return 下限と上限 (0 から 1)
         */
        double[] range() {
            final double n = games();
            if (n == 0) {
                return new double[] {0, 1};
            }
            final double p = (win + draw / 2.0) / n;
            final double center = (p + Z * Z / (2 * n)) / (1 + Z * Z / n);
            final double half = Z * Math.sqrt(p * (1 - p) / n + Z * Z / (4 * n * n)) / (1 + Z * Z / n);
            return new double[] {center - half, center + half};
        }

        /** 勝敗を、表示する文字列にする
         * @return 文字列
         */
        String text() {
            final double[] r = range();
            final String judge = (games() == 0) ? "まだ" : (0.5 < r[0]) ? "強い" : (r[1] < 0.5) ? "弱い" : "偶然の範囲";
            return String.format(Locale.ROOT, "%d勝%d敗%d分 勝率の範囲 %.0f〜%.0f%% %s",
                    win, lose, draw, r[0] * 100, r[1] * 100, judge);
        }
    }

    /** 引数 */
    private final FightArgs args;

    /** 記録を置くフォルダ */
    private final Path out;

    /** 条件の一覧 */
    private final List<Condition> conditions;

    /**
     * コンストラクタ
     * @param arg 「名前=値」の形の引数 (list=一覧のファイル、out=記録を置くフォルダ、port=将棋サーバのポート)
     * @throws IOException 一覧を読めない場合
     */
    TuneMatch(String[] arg) throws IOException {
        args = new FightArgs(arg, Map.of("list", "tool/tune.json", "out", "tool/build/fight/tune", "port", "4091"));
        out = args.file("out").toPath();
        conditions = parse(Files.readString(args.file("list").toPath()));
    }

    /** 1 つの条件に書く項目 */
    private static final Set<String> KEYS = Set.of("name", "games", "time", "inc", "tune");

    /** 条件の一覧を読む。書き間違いは、対局を始める前に見つける
     * @param json 一覧 (JSON の配列)
     * @return 条件
     */
    static List<Condition> parse(String json) {
        final List<Condition> result = new ArrayList<>();
        final Set<String> names = new HashSet<>();
        final JsonReader reader = new JsonReader(new StringReader(json));
        reader.setStrictness(Strictness.STRICT);
        try {
            for (JsonElement e : JsonParser.parseReader(reader).getAsJsonArray()) {
                final Condition c = condition(e.getAsJsonObject());
                if (!names.add(c.name())) {
                    throw new IllegalArgumentException("名前が重なっています: " + c.name());
                }
                result.add(c);
            }
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException | ClassCastException e) {
            throw new IllegalArgumentException("条件の一覧を JSON として読めません: " + e.getMessage(), e);
        }
        return result;
    }

    /** 1 つの条件を読む
     * @param o 条件
     * @return 条件
     */
    private static Condition condition(JsonObject o) {
        if (!o.keySet().equals(KEYS)) {
            throw new IllegalArgumentException("項目は " + new TreeSet<>(KEYS) + " を全部書いてください: " + o);
        }
        final String name = o.get("name").getAsString();
        if (!name.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("名前に使えるのは、半角の英数字と _ . - だけです: " + o);
        }
        // FightMatch の tune= と同じ「名前=値」をカンマで区切った形にする
        final String tune = o.getAsJsonObject("tune").entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue().getAsString()).collect(Collectors.joining(","));
        if (FightMatch.tuneProperties(tune).isEmpty()) {
            throw new IllegalArgumentException("設定がありません: " + o);
        }
        return new Condition(name, o.get("games").getAsInt(), o.get("time").getAsInt(), o.get("inc").getAsInt(), tune);
    }

    /** 終わった局の勝敗を数える
     * @param result FightMatch の result.txt (無ければ 0 局)
     * @return 勝敗
     * @throws IOException 読めない場合
     */
    static Score score(Path result) throws IOException {
        int win = 0;
        int lose = 0;
        int draw = 0;
        if (Files.exists(result)) {
            for (String line : Files.readAllLines(result, StandardCharsets.UTF_8)) {
                if (line.contains(FightMatch.SHOGIO_WIN)) {
                    win++;
                } else if (line.contains(FightMatch.SHOGIO_LOSE)) {
                    lose++;
                } else if (!line.isBlank()) {
                    draw++;
                }
            }
        }
        return new Score(win, lose, draw);
    }

    /** 条件の記録を置くフォルダ
     * @param c 条件
     * @return フォルダ
     */
    private Path folder(Condition c) {
        return out.resolve(c.name());
    }

    /** 条件の、今までの勝敗
     * @param c 条件
     * @return 勝敗
     */
    private Score score(Condition c) {
        try {
            return score(folder(c).resolve("result.txt"));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** 止めるように言われているか
     * @return true: 止める
     */
    private boolean isStop() {
        return Files.exists(out.resolve(STOP_FILE));
    }

    /** 勝敗の一覧を書き直す */
    private void writeSummary() {
        final StringBuilder sb = new StringBuilder();
        for (Condition c : conditions) {
            final Score s = score(c);
            final String state = s.isGiveUp() ? " (打ち切り)" : (s.games() < c.games()) ? " (途中)" : "";
            sb.append(c.name()).append(' ').append(c.tune()).append(" : ").append(s.text()).append(state).append('\n');
        }
        try {
            Files.writeString(out.resolve(SUMMARY_FILE), sb);
        } catch (IOException e) {
            System.out.println("一覧を書けません: " + e);
        }
    }

    /** 全部の条件を、上から順に対局させる
     * @throws IOException 対局を動かせない場合
     * @throws InterruptedException 割り込まれた場合
     */
    void run() throws IOException, InterruptedException {
        Files.createDirectories(out);
        for (Condition c : conditions) {
            final Score s = score(c);
            if (isStop()) {
                break;
            }
            if ((c.games() <= s.games()) || s.isGiveUp()) {
                continue;
            }
            System.out.println(c + " を " + (s.games() + 1) + " 局目から始めます");
            final FightMatch match = new FightMatch(new String[] {
                    "opponent=" + FightMatch.SAME, "tune=" + c.tune(), "tablet=true",
                    "games=" + c.games(), "from=" + (s.games() + 1), "time=" + c.time(), "inc=" + c.inc(),
                    "port=" + args.text("port"), "out=" + folder(c)});
            match.setOnGameEnd(this::writeSummary);
            match.setStop(() -> isStop() || score(c).isGiveUp());
            match.run();
        }
        writeSummary();
        System.out.println(Files.readString(out.resolve(SUMMARY_FILE)));
        System.out.println(isStop() ? "止めました。続けるときは、もう一度動かしてください" : "全部終わりました");
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (コンストラクタの説明を参照)
     * @throws IOException 対局を動かせない場合
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws IOException, InterruptedException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        final TuneMatch match = new TuneMatch(arg);
        FightMatch.checkEnvironment();
        match.run();
    }
}
