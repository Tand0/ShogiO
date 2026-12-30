package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.engin.EngineRandom;
import com.github.tand0.shogio.fight.UsiRival;
import com.github.tand0.shogio.server.CsaServer;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * ShogiO 同士の対局 (FightMatch で前の版や、詰み確認係を止めた版と指した棋譜) を、
 * A001DBCreate が読める zip にまとめる。あわせて、ShogiO の評価値がどれだけ甘いかを表にする。
 * <p>
 * やねうら王との中盤で「自分を甘く見る」傾向があったので、ShogiO 自身が指した対局の勝敗を学習に足す。
 * 自分の評価値が良いと思っていたのに負けた対局 (甘く見て負けた対局) は、repeat 回入れて重くする。
 * </p>
 * <p>
 * <b>やねうら王や技巧2 など、ほかの人が作ったソフトが指した対局は入れない</b> ({@link UsiRival} の名前の棋譜は飛ばす)。
 * やねうら王の値は学習に使わない決まり (やねうら王の規約に違反しないため) なので、対局ごと外す。
 * 棋譜のコメント (評価値) も書き出さない。
 * </p>
 * <p>
 * <b>ランダムな手を含む対局も入れない</b>。持ち時間が無くなると、ShogiO は読まずにランダムな手を指すので、
 * 勝ち負けが局面の良し悪しを表さない。棋譜と同じフォルダの動作の記録 (g1.shogio.log など) で見分けるので、
 * 記録は棋譜と一緒に残しておくこと (記録が無い対局は、確かめられないまま入れて、局の数を表示する)。
 * </p>
 * <p>
 * 使い方 (Windows でも WSL でも動く。A001 を動かす前に実行する):
 * </p>
 * <pre>{@code
 *   java -cp "tool/build/libs/tool.jar;tool/build/libs/lib/*" com.github.tand0.shogio.tool.SelfKifuExport
 * }</pre>
 * 書き出した zip を config.properties の app.load.target に足すと、A001DBCreate が読み込む。
 * A001DBCreate は、DB (zip と同じ名前の .db) がもうあれば読み直さないので、
 * 棋譜を増やして書き出し直したときは、その .db を消してから A001 を動かす。
 * <ul>
 * <li>in=棋譜を探すフォルダ (コンマ区切り。下のフォルダの g1.csa、g2.csa、… を全部読む。
 *     既定は、config.properties の app.db.tmp のフォルダ。app.db.tmp が無ければ {@value #FALLBACK_IN})</li>
 * <li>out=書き出す zip (既定は、config.properties の app.db.tmp のフォルダの {@value #OUT_NAME}。
 *     app.db.tmp が無ければ {@value #FALLBACK_OUT})。表は同じフォルダの self_kifu_report.txt にも書く</li>
 * <li>repeat=甘く見て負けた対局を入れる回数 (既定 3)</li>
 * <li>optimism=甘く見たとみなす評価値 (負けた側から見た値。既定 500。詰みの値は数えない)</li>
 * </ul>
 */
public final class SelfKifuExport {
    /** app.db.tmp が設定されていない場合に、棋譜を探すフォルダ */
    static final String FALLBACK_IN = "tool/build/fight";

    /** 既定の、書き出す zip のファイル名 (app.db.tmp のフォルダに置く) */
    static final String OUT_NAME = "self_kifu.zip";

    /** app.db.tmp が設定されていない場合に書き出す zip */
    static final String FALLBACK_OUT = "tool/build/selfkifu/" + OUT_NAME;

    /** ランダムな手を指したときに、ShogiO の動作の記録に残る行 (StatusManager が書く) */
    static final String RANDOM_LINE = "engine=" + EngineRandom.class.getName();

    /** 書き出す棋譜に付けるレート (A001DBCreate の app.rate.min で読み飛ばされないように、高めにする) */
    static final float RATE = 3000.0f;

    /** 詰みの評価値 (これ以上は甘さに数えない) */
    static final int MATE = 100000;

    /** 表の区切り (指した側から見た評価値) */
    static final int[] EDGES = {-1000, -500, -200, 0, 200, 500, 1000};

    /** 対局の棋譜のファイル名 */
    private static final Pattern GAME_FILE = Pattern.compile("^g\\d+\\.csa$");

    /** 指し手 */
    private static final Pattern MOVE = Pattern.compile("^[+-]\\d{4}[A-Z]{2}$");

    /**
     * 1 局
     * @param black 先手の名前
     * @param white 後手の名前
     * @param moves 指し手 (初手から)
     * @param evals 指し手ごとの、指した側のエンジンが付けた評価値 (先手から見た値。無ければ null)
     * @param end 終わりの行 (%TORYO、%KACHI。無ければ null)
     * @param winner 勝った側 (0: 先手、1: 後手、-1: 引き分けなど)
     */
    record Game(String black, String white, List<String> moves, List<Integer> evals, String end, int winner) {
        /**
         * ほかの人が作ったソフト (やねうら王、技巧2 など) が指した対局か
         * @return ほかの人が作ったソフトが入っていれば true
         */
        boolean usesRival() {
            return UsiRival.isRival(black) || UsiRival.isRival(white);
        }

        /**
         * 学習に使える終わり方か (投了か入玉宣言で、勝ち負けが付いている)
         * @return 使えるなら true
         */
        boolean isLearnable() {
            return (end != null) && (0 <= winner) && !moves.isEmpty();
        }

        /**
         * 負けた側が、自分の評価値を threshold 以上と思っていたか (甘く見て負けた対局か)
         * @param threshold 甘く見たとみなす評価値 (負けた側から見た値)
         * @return 甘く見て負けたなら true
         */
        boolean isOverOptimisticLoss(int threshold) {
            if (winner < 0) {
                return false;
            }
            final int loser = 1 - winner;
            for (int i = loser; i < moves.size(); i += 2) {
                final Integer v = evals.get(i);
                if ((v == null) || (MATE <= Math.abs(v))) {
                    continue;
                }
                if (threshold <= ((loser == 0) ? v : -v)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * A001DBCreate が読む CSA にする (コメントは書かない)
         * @return CSA の文字列
         */
        String toCsa() {
            final StringBuilder b = new StringBuilder();
            b.append("V2\n");
            b.append("N+").append(black).append('\n');
            b.append("N-").append(white).append('\n');
            b.append(String.format(Locale.ROOT, "'black_rate:%s:%.1f%n", black, RATE).replace("\r", ""));
            b.append(String.format(Locale.ROOT, "'white_rate:%s:%.1f%n", white, RATE).replace("\r", ""));
            CsaServer.HIRATE.forEach(l -> b.append(l).append('\n'));
            b.append("+\n");
            moves.forEach(m -> b.append(m).append('\n'));
            b.append(end).append('\n');
            return b.toString();
        }
    }

    /**
     * 棋譜を読む
     * @param lines 棋譜の行 (FightMatch の g1.csa など)
     * @return 1 局
     */
    static Game parse(List<String> lines) {
        String black = null;
        String white = null;
        String end = null;
        int winner = -1;
        final List<String> moves = new ArrayList<>();
        final List<Integer> evals = new ArrayList<>();
        for (String raw : lines) {
            final String line = raw.strip();
            if (line.startsWith("N+")) {
                black = line.substring(2);
            } else if (line.startsWith("N-")) {
                white = line.substring(2);
            } else if (MOVE.matcher(line).matches()) {
                moves.add(line);
                evals.add(null);
            } else if (line.startsWith("'** ") && !moves.isEmpty()) {
                evals.set(evals.size() - 1, parseEval(line.substring(4)));
            } else if (line.equals("%TORYO") || line.equals("%KACHI")) {
                end = line;
            } else if (line.startsWith("'summary:")) {
                // 'summary:toryo:shogio win:old lose (先手、後手の順)
                final String[] split = line.split(":");
                if (split.length >= 4) {
                    winner = split[2].endsWith(" win") ? 0 : split[3].endsWith(" win") ? 1 : -1;
                }
            }
        }
        return new Game(black, white, List.copyOf(moves), new ArrayList<>(evals), end, winner);
    }

    /**
     * コメントの最初の数を読む
     * @param text {@code 123 7g7f ...}
     * @return 評価値 (読めなければ null)
     */
    private static Integer parseEval(String text) {
        final String first = text.strip().split("\\s+")[0];
        try {
            return Integer.parseInt(first);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 評価値の甘さの表を作る。
     * 指した側のエンジンが付けた評価値 (指した側から見た値) ごとに、実際に勝った割合を数える。
     * 評価値が高いのに勝った割合が低ければ、甘く見ている
     * @param games 対局
     * @return 表の行
     */
    static List<String> calibration(List<Game> games) {
        final long[] count = new long[EDGES.length + 1];
        final long[] wins = new long[EDGES.length + 1];
        for (Game g : games) {
            if (g.winner() < 0) {
                continue;
            }
            for (int i = 0; i < g.moves().size(); i++) {
                final Integer v = g.evals().get(i);
                if ((v == null) || (MATE <= Math.abs(v))) {
                    continue;
                }
                final int mover = i % 2;
                final int mine = (mover == 0) ? v : -v;
                int bin = 0;
                while ((bin < EDGES.length) && (EDGES[bin] <= mine)) {
                    bin++;
                }
                count[bin]++;
                if (mover == g.winner()) {
                    wins[bin]++;
                }
            }
        }
        final List<String> rows = new ArrayList<>();
        rows.add("評価値 (指した側から見た値)    手の数   実際に勝った割合");
        for (int bin = 0; bin <= EDGES.length; bin++) {
            final String range = (bin == 0) ? ("～ " + EDGES[0])
                    : (bin == EDGES.length) ? (EDGES[bin - 1] + " ～")
                    : (EDGES[bin - 1] + " ～ " + EDGES[bin]);
            final String rate = (count[bin] == 0) ? "-"
                    : String.format(Locale.ROOT, "%.3f", wins[bin] / (double) count[bin]);
            rows.add(String.format(Locale.ROOT, "%-28s %8d   %s", range, count[bin], rate));
        }
        return rows;
    }

    /**
     * フォルダの下の、対局の棋譜 (g1.csa など) を探す
     * @param root フォルダ
     * @return 棋譜のファイル (名前の順)
     * @throws IOException 読めない場合
     */
    static List<Path> findGames(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(f -> GAME_FILE.matcher(f.getFileName().toString()).matches()).sorted().toList();
        }
    }

    /**
     * zip に書き出す
     * @param games 書き出す対局 (ほかのソフトとの対局は入っていないこと)
     * @param names 対局ごとの、zip の中のファイル名の元
     * @param repeat 甘く見て負けた対局を入れる回数
     * @param optimism 甘く見たとみなす評価値
     * @param out 書き出し先
     * @return 書き出したファイルの数
     * @throws IOException 書けない場合
     */
    static int writeZip(List<Game> games, List<String> names, int repeat, int optimism, OutputStream out)
            throws IOException {
        int written = 0;
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < games.size(); i++) {
                final Game g = games.get(i);
                if (g.usesRival()) {
                    throw new IllegalArgumentException("ほかのソフトとの対局は書き出さない: " + names.get(i));
                }
                final int times = g.isOverOptimisticLoss(optimism) ? repeat : 1;
                final byte[] csa = g.toCsa().getBytes(StandardCharsets.UTF_8);
                for (int k = 0; k < times; k++) {
                    zip.putNextEntry(new ZipEntry(names.get(i) + "_" + k + ".csa"));
                    zip.write(csa);
                    zip.closeEntry();
                    written++;
                }
            }
        }
        return written;
    }

    /**
     * 棋譜と同じフォルダにある、その局の動作の記録 (g1.csa なら g1.shogio.log、g1.noprover.log など) を探す
     * @param csa 棋譜のファイル
     * @return 動作の記録のファイル
     * @throws IOException フォルダを読めない場合
     */
    static List<Path> findLogs(Path csa) throws IOException {
        final String prefix = csa.getFileName().toString().replaceAll("csa$", "");
        try (Stream<Path> files = Files.list(csa.toAbsolutePath().getParent())) {
            return files.filter(p -> p.getFileName().toString().startsWith(prefix)
                    && p.getFileName().toString().endsWith(".log")).sorted().toList();
        }
    }

    /**
     * どちらかの ShogiO が、読む時間が無くてランダムな手を指したか
     * @param logs その局の動作の記録
     * @return ランダムな手が 1 手でもあれば true
     * @throws IOException 読めない場合
     */
    static boolean usesRandom(List<Path> logs) throws IOException {
        for (Path log : logs) {
            // TensorFlow などの出力も混ざるので、UTF-8 として読めないバイトがあっても止まらない文字コードで読む
            try (Stream<String> lines = Files.lines(log, StandardCharsets.ISO_8859_1)) {
                if (lines.anyMatch(l -> l.strip().equals(RANDOM_LINE))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 既定の、棋譜を探すフォルダを決める
     * @param dir 設定の app.db.tmp のフォルダ (設定されていなければ null)
     * @return 棋譜を探すフォルダ
     */
    static String defaultIn(String dir) {
        return (dir == null) ? FALLBACK_IN : dir;
    }

    /**
     * 既定の、書き出す zip の場所を決める
     * @param dir 書き出すフォルダ (設定の app.db.tmp。設定されていなければ null)
     * @return 書き出す zip
     */
    static Path defaultOut(String dir) {
        return (dir == null) ? Path.of(FALLBACK_OUT) : Path.of(dir, OUT_NAME);
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (クラスの説明を参照)
     * @throws IOException 読み書きできない場合
     */
    public static void main(String[] arg) throws IOException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        final Map<String, String> args = new HashMap<>(Map.of(
                "in", "", "out", "", "repeat", "3", "optimism", "500"));
        for (String a : arg) {
            final int eq = a.indexOf('=');
            if ((eq <= 0) || !args.containsKey(a.substring(0, eq))) {
                throw new IllegalArgumentException("in=、out=、repeat=、optimism= だけ使えます: " + a);
            }
            args.put(a.substring(0, eq), a.substring(eq + 1));
        }
        final int repeat = Integer.parseInt(args.get("repeat"));
        final int optimism = Integer.parseInt(args.get("optimism"));
        final String in = args.get("in").isBlank() ? defaultIn(DBBase.tempDir()) : args.get("in");
        final List<Game> games = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        int rival = 0;
        int unusable = 0;
        int random = 0;
        int noLog = 0;
        for (String dir : in.split(",")) {
            final Path root = Path.of(dir.strip());
            for (Path file : findGames(root)) {
                final Game g = parse(Files.readAllLines(file, StandardCharsets.UTF_8));
                if (g.usesRival()) {
                    rival++;
                    continue;
                }
                if (!g.isLearnable()) {
                    unusable++;
                    continue;
                }
                final List<Path> logs = findLogs(file);
                if (usesRandom(logs)) {
                    random++;
                } else {
                    if (logs.isEmpty()) {
                        noLog++;
                    }
                    games.add(g);
                    names.add(root.relativize(file).toString().replace('\\', '_').replace('/', '_')
                            .replaceAll("\\.csa$", ""));
                }
            }
        }
        final Path out = args.get("out").isBlank() ? defaultOut(DBBase.tempDir()) : Path.of(args.get("out"));
        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        final int written;
        try (OutputStream os = Files.newOutputStream(out)) {
            written = writeZip(games, names, repeat, optimism, os);
        }
        final long optimistic = games.stream().filter(g -> g.isOverOptimisticLoss(optimism)).count();
        final List<String> report = new ArrayList<>();
        report.add("ShogiO 同士の対局: " + games.size() + " 局 (甘く見て負けた対局 " + optimistic + " 局を "
                + repeat + " 回ずつ入れて、" + written + " ファイル)");
        report.add("飛ばした対局: ほかのソフト " + rival + " 局、勝ち負けが付いていない " + unusable + " 局、ランダムな手を含む "
                + random + " 局");
        if (0 < noLog) {
            report.add("動作の記録 (g1.*.log など) が無く、ランダムな手を確かめられないまま入れた対局: " + noLog + " 局");
        }
        report.add("書き出し先: " + out.toAbsolutePath());
        report.add("");
        report.addAll(calibration(games));
        report.forEach(System.out::println);
        Files.write(out.resolveSibling("self_kifu_report.txt"), report, StandardCharsets.UTF_8);
    }
}
