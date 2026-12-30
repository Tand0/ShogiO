package com.github.tand0.shogio.fight;

import com.github.tand0.shogio.usi.CsaBoard;
import com.github.tand0.shogio.usi.CsaUsiBridge;
import com.github.tand0.shogio.usi.UsiEngine;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * {@link FightMatch} の棋譜の全局面をやねうら王で調べ、ShogiO の手ごとに、勝率をどれだけ落としたかを出す。
 * <p>
 * GPU は使わないが、jar を使うので、{@link FightMatch} と同じくプロジェクトのルートから動かす。
 * </p>
 * <pre>{@code
 *   wsl -e java -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" com.github.tand0.shogio.fight.FightAnalyzer
 * }</pre>
 * 結果は out の ana.txt に書く。点数は全部、ShogiO から見た値。
 * 時間が短いと点数が外れることがあるので、気になった手は ms を増やして調べ直すこと。
 * <ul>
 * <li>out=棋譜のフォルダ、ms=1 局面を調べる時間 (ミリ秒、既定 1000)</li>
 * <li>engine=やねうら王の実行ファイル、threads=スレッド数 (既定 8)、hash=作業用メモリ (MB、既定 256)</li>
 * </ul>
 */
public final class FightAnalyzer {
    /** 棋譜の 1 手
     * @param move CSA の指し手
     * @param score 指した側が付けた評価値 (先手が良ければ正。無ければ null)
     * @param seconds 使った時間 (秒)
     */
    record Move(String move, Integer score, long seconds) {
    }

    /** 1 局面を調べた結果
     * @param score 先手が良ければ正の点数 (分からなければ null)
     * @param best 最善手 (CSA。投了などは USI のまま)
     */
    record Result(Integer score, String best) {
    }

    /** 使わない */
    private FightAnalyzer() {
    }

    /** 点数を勝率にする
     * @param score 点数
     * @return 勝率 (0.0～1.0)
     */
    static double rate(int score) {
        return 1.0 / (1.0 + Math.exp(-Math.clamp(score, -3000, 3000) / 600.0));
    }

    /** サーバの棋譜を読む
     * @param lines 棋譜の行
     * @return 指し手
     */
    static List<Move> parse(List<String> lines) {
        final List<Move> list = new ArrayList<>();
        for (String raw : lines) {
            final String line = raw.trim();
            if (CsaBoard.isMoveLine(line)) {
                list.add(new Move(line.substring(0, 7), null, 0));
            } else if (!list.isEmpty() && line.matches("^'\\*\\* [+-]?\\d{1,9}( .*)?$")) {
                final Move m = list.removeLast();
                list.add(new Move(m.move(), Integer.valueOf(line.split(" ")[1]), m.seconds()));
            } else if (!list.isEmpty() && line.matches("^T\\d+$")) {
                final Move m = list.removeLast();
                list.add(new Move(m.move(), m.score(), Long.parseLong(line.substring(1))));
            }
        }
        return list;
    }

    /** 1 手の結果の行を作る
     * @param number 手数
     * @param m 指した手
     * @param before 指す前の局面
     * @param after 指した後の局面
     * @param sente true: ShogiO が先手
     * @return 結果の行
     */
    static String line(int number, Move m, Result before, Result after, boolean sente) {
        final int sign = sente ? 1 : -1;
        final String head = String.format(Locale.ROOT, "%3d %s 最善 %s ", number, m.move(), before.best());
        final String own = " ShogiO " + ((m.score() == null) ? "-" : String.valueOf(sign * m.score()))
                + " 時間 " + m.seconds() + "秒";
        if ((before.score() == null) || (after.score() == null)) {
            return head + "点数が分かりません" + own;
        }
        final int b = sign * before.score();
        final int a = sign * after.score();
        return head + String.format(Locale.ROOT, "%6d -> %6d 損 %+.3f", b, a, rate(b) - rate(a)) + own;
    }

    /** 1 局面を調べる
     * @param usi エンジン
     * @param queue エンジンの出力
     * @param sfen 開始局面
     * @param moves 開始局面からの USI の指し手
     * @param board 今の局面
     * @param ms 調べる時間 (ミリ秒)
     * @return 結果
     * @throws IOException エンジンが応答しない場合
     * @throws InterruptedException 割り込まれた場合
     */
    private static Result search(UsiEngine usi, BlockingQueue<String> queue, String sfen, List<String> moves,
                                 CsaBoard board, int ms) throws IOException, InterruptedException {
        usi.send("position sfen " + sfen + (moves.isEmpty() ? "" : " moves " + String.join(" ", moves)));
        usi.send("go movetime " + ms);
        Integer score = null;
        while (true) {
            final String raw = queue.poll(ms + 30_000L, TimeUnit.MILLISECONDS);
            if ((raw == null) || raw.equals(UsiEngine.PREFIX + UsiEngine.EOF)) {
                throw new IOException("USI エンジンが応答しません");
            }
            final String line = raw.substring(UsiEngine.PREFIX.length());
            if (line.startsWith("bestmove")) {
                final String best = line.split("\\s+")[1];
                return new Result(score, best.matches("resign|win|draw") ? best : board.toCsaMove(best));
            }
            final Integer s = CsaUsiBridge.parseScore(line, board.isSenteToMove());
            if (s != null) {
                score = s;
            }
        }
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (クラスの説明を参照)
     * @throws IOException 棋譜を読めない、またはエンジンが応答しない場合
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws IOException, InterruptedException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        final FightArgs args = new FightArgs(arg, Map.of("out", FightArgs.DEFAULT_OUT, "ms", "1000",
                "engine", FightArgs.DEFAULT_ENGINE, "threads", "8", "hash", "256"));
        final Path out = args.file("out").toPath();
        if (!Files.exists(out.resolve("g1.csa"))) {
            throw new IOException("棋譜 g1.csa がありません。先に FightMatch を動かすか、out= で指定してください: " + out);
        }
        final List<String> report = new ArrayList<>();
        final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
        try (UsiEngine usi = new UsiEngine(args.file("engine"), queue)) {
            usi.init(List.of("name Threads value " + args.text("threads"), "name USI_Hash value " + args.text("hash"),
                    "name FV_SCALE value 20", "name BookFile value no_book"));
            for (int game = 1; Files.exists(out.resolve("g" + game + ".csa")); game++) {
                final List<String> lines = Files.readAllLines(out.resolve("g" + game + ".csa"));
                final boolean sente = lines.contains("N+" + FightMatch.SHOGIO);
                final List<Move> moves = parse(lines);
                report.add("== " + game + " 局目 ShogiO=" + (sente ? "先手" : "後手") + " " + moves.size() + " 手");
                final CsaBoard board = CsaBoard.hirate();
                final String sfen = board.toSfen();
                final List<String> usiMoves = new ArrayList<>();
                usi.send("usinewgame");
                Result before = search(usi, queue, sfen, usiMoves, board, args.number("ms"));
                for (int i = 0; i < moves.size(); i++) {
                    final Move m = moves.get(i);
                    final boolean mine = board.isSenteToMove() == sente;
                    usiMoves.add(board.toUsiMove(m.move()));
                    board.apply(m.move());
                    final Result after = search(usi, queue, sfen, usiMoves, board, args.number("ms"));
                    if (mine) {
                        report.add(line(i + 1, m, before, after, sente));
                    }
                    before = after;
                }
                Files.write(out.resolve("ana.txt"), report);  // 途中で止めても、終わった局の分は残す
            }
        }
        report.forEach(System.out::println);
    }
}
