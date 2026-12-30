package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.fight.FightMatch;
import com.github.tand0.shogio.fight.UsiRival;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ShogiO 同士の自動対局を続けて指させ、エンターキーを押したら {@link SelfKifuExport} で棋譜を書き出して終わる。
 * <p>
 * 学習に足す棋譜 (SelfKifuExport が読む g1.csa など) を作るための道具。
 * 対局は {@link FightMatch} で指させる (相手は既定で、詰み確認係を止めた今の版の ShogiO)。
 * やねうら王や技巧2 など、ほかの人が作ったソフトは相手にしない (その対局は学習に使わない決まり)。
 * </p>
 * <p>
 * TensorFlow Java には Windows 用のネイティブライブラリが無いので、対局は WSL で動かす。
 * Windows で main() を呼んだ場合 (Android Studio の実行など) は、jar を作ってから、wsl.exe でこのクラスを呼び直す。
 * WSL から直接動かす場合は、プロジェクトのルートで動かし、先に {@code gradlew :tool:jar :tool:copyRuntimeLibs} で jar を作っておく (対局中は作り直さないこと)。
 * </p>
 * <pre>{@code
 *   wsl -e java -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" com.github.tand0.shogio.tool.C000All
 * }</pre>
 * <ul>
 * <li>記録は、config.properties の app.db.tmp のフォルダの self_日時 に置く (g1.csa、g2.csa、…)。
 *     SelfKifuExport は、app.db.tmp のフォルダの下を全部読む</li>
 * <li>エンターキーを押すと、指している局をやめて (その局は書き出さない)、SelfKifuExport を動かして終わる。
 *     棋譜の zip は、config.properties の app.db.tmp のフォルダに self_kifu.zip として書き出す</li>
 * <li>ShogiO は、対局の後に見つけた悪手を app.db.tmp のフォルダの bad_shogio.txt と bad_noprover.txt に残し、
 *     次の局の始めに読み込む。悪手を覚えないと、開始局面が同じ局で同じ悪手を何度も指して、同じような棋譜ばかりになる。
 *     覚えた悪手を忘れさせるときは、このファイルを消す (bad= で場所を変えられる)</li>
 * <li>引数は FightMatch と同じ「名前=値」 (time=、opponent=、heap= など)。ただし、ほかのソフトの opponent= (yane、gikou など) と、out=、games=、from= は使えない。
 *     port の既定は {@value #DEFAULT_PORT} (FightMatch の既定 4091 で別の対局を動かしていても、同時に動かせる)</li>
 * </ul>
 */
public final class C000All {
    /** 将棋サーバの既定のポート */
    static final String DEFAULT_PORT = "4092";

    /**
     * 記録を置くフォルダの親 (SelfKifuExport の既定の in と同じ。設定の app.db.tmp のフォルダ)
     * @return フォルダ
     */
    static String outParent() {
        return SelfKifuExport.defaultIn(DBBase.tempDir());
    }

    /** 1 回の FightMatch で指す局の数 (エンターキーを押すまで続けるので、十分大きくする) */
    static final int MANY_GAMES = 100_000;

    /** 終わり方の案内 (標準出力の最後に出す) */
    static final String GUIDE = "終わるときはエンターキーを押して";

    /** 対局を止めるのを待つ時間 (ミリ秒) */
    private static final long STOP_WAIT_MS = 60_000;

    /** C000All では使えない引数 */
    private static final List<String> FORBIDDEN = List.of("out", "games", "from");

    /** 止めるように言われたら true */
    private volatile boolean stopping;

    /**
     * FightMatch に渡す引数を作る
     * @param arg C000All の引数
     * @param out 記録を置くフォルダ
     * @param from 最初の局の番号
     * @return FightMatch の引数
     */
    static String[] matchArgs(String[] arg, Path out, int from) {
        final Map<String, String> map = new LinkedHashMap<>();
        map.put("opponent", FightMatch.NO_PROVER);
        map.put("port", DEFAULT_PORT);
        map.put("bad", outParent());  // 悪手を局をまたいで覚え、同じ悪手を何度も指さないようにする
        for (String a : arg) {
            final int eq = a.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("「名前=値」の形で指定してください: " + a);
            }
            final String name = a.substring(0, eq);
            final String value = a.substring(eq + 1);
            if (FORBIDDEN.contains(name)) {
                throw new IllegalArgumentException(name + "= は C000All では使えません");
            }
            if (name.equals("opponent") && UsiRival.isRival(value)) {
                throw new IllegalArgumentException("ほかのソフトとの対局は学習に使わないので、opponent=" + value + " は使えません");
            }
            map.put(name, value);
        }
        map.put("out", out.toString());
        map.put("games", String.valueOf(MANY_GAMES));
        map.put("from", String.valueOf(from));
        final List<String> list = new ArrayList<>();
        map.forEach((k, v) -> list.add(k + "=" + v));
        return list.toArray(new String[0]);
    }

    /**
     * 終わった局の数 (result.txt の行の数)
     * @param out 記録を置くフォルダ
     * @return 局の数
     * @throws IOException 読めない場合
     */
    static int finishedGames(Path out) throws IOException {
        final Path result = out.resolve("result.txt");
        return Files.exists(result) ? Files.readAllLines(result, StandardCharsets.UTF_8).size() : 0;
    }

    /**
     * エンターキーを押すまで対局を続ける
     * @param arg 引数 (クラスの説明を参照)
     * @param out 記録を置くフォルダ
     */
    private void playLoop(String[] arg, Path out) {
        int from = 1;
        while (!stopping) {
            final FightMatch match = new FightMatch(matchArgs(arg, out, from));
            match.setOnGameEnd(() -> System.out.println(GUIDE));
            try {
                match.run();
                return;  // MANY_GAMES 局を指し終えた
            } catch (InterruptedException e) {
                return;  // エンターキーで止めた
            } catch (IOException | RuntimeException e) {
                if (stopping) {
                    return;
                }
                // 1 局が終わらなかったなどの場合は、その局を飛ばして続ける
                System.out.println("対局が止まりました。次の局から続けます: " + e.getMessage());
                try {
                    from = finishedGames(out) + 2;
                } catch (IOException ex) {
                    from++;
                }
                System.out.println(GUIDE);
            }
        }
    }

    /**
     * エンターキーを待つ
     * @return エンターキーを押したら true。標準入力が無い (読めない) 場合は false
     */
    private static boolean waitEnter() {
        final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        try {
            return in.readLine() != null;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * WSL で C000All を動かすコマンドを作る
     * @param arg C000All の引数 (そのまま渡す)
     * @return コマンド
     */
    static List<String> buildWslCommand(String[] arg) {
        final List<String> command = new ArrayList<>(List.of("wsl.exe", "-e", "java", "-cp",
                "tool/build/libs/tool.jar:tool/build/libs/lib/*", C000All.class.getName()));
        command.addAll(List.of(arg));
        return command;
    }

    /**
     * Windows から WSL の C000All を呼ぶ (A004DBSearch と同じ方法)。
     * 標準入力もそのままつなぐので、エンターキーは WSL の C000All に届く
     * @param arg C000All の引数
     * @throws IOException jar を作れなかった場合や、WSL の C000All が失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private static void runOnWsl(String[] arg) throws IOException, InterruptedException {
        final File root = new File("").getAbsoluteFile();
        if (!new File(root, "gradlew.bat").exists()) {
            throw new IOException("プロジェクトのルートで動かしてください (gradlew.bat がありません): " + root);
        }
        // 別の対局 (FightMatch など) が同じ jar で動いている間は、jar を作り直さない
        // (pgrep は、見つかれば 0、無ければ 1 を返す。[t] は、pgrep を呼んだ側のコマンドに当てないため)
        final int running = A004DBSearch.runProcess(
                List.of("wsl.exe", "-e", "pgrep", "-f", "[t]ool/build/libs/tool.jar"), root);
        if (running == 0) {
            System.out.println("WSL で tool.jar を使っているプログラムがあるので、jar は作り直さずに今のものを使います");
        } else if (running == 1) {
            final List<String> gradle = A004DBSearch.buildGradleCommand(root);
            System.out.println("jar を作ります: " + String.join(" ", gradle));
            final int gradleExit = A004DBSearch.runProcess(gradle, root);
            if (gradleExit != 0) {
                throw new IOException("jar を作れませんでした: exit_code=" + gradleExit);
            }
        } else {
            throw new IOException("WSL を動かせませんでした: exit_code=" + running);
        }
        final List<String> command = buildWslCommand(arg);
        System.out.println("WSL で対局します: " + String.join(" ", command));
        final int exitCode = A004DBSearch.runProcess(command, root);
        if (exitCode != 0) {
            throw new IOException("WSL の C000All が失敗しました: exit_code=" + exitCode);
        }
    }

    /**
     * メイン処理
     * @param arg 引数 (クラスの説明を参照)
     * @throws IOException 動かせない場合
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws IOException, InterruptedException {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        matchArgs(arg, Path.of(outParent()), 1);  // 引数の誤りは、WSL を呼ぶ前や対局を始める前に知らせる
        if (!MyPropertiesAccess.isLinux()) {
            runOnWsl(arg);
            return;
        }
        FightMatch.checkEnvironment();
        final String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        final Path out = Path.of(outParent(), "self_" + time);
        final C000All all = new C000All();
        final Thread player = new Thread(() -> all.playLoop(arg, out), "c000-play");
        player.start();
        System.out.println("ShogiO 同士の対局を続けて指します。記録: " + out.toAbsolutePath());
        System.out.println(GUIDE);
        if (!waitEnter()) {
            System.out.println("標準入力がありません。対局が全部終わるまで待ちます (止めるときはプロセスを止めてください)");
            player.join();
        } else {
            System.out.println("止めています (指している局は書き出しません)…");
            all.stopping = true;
            player.interrupt();
            player.join(STOP_WAIT_MS);
        }
        System.out.println("終わった局: " + finishedGames(out) + " 局。棋譜を書き出します");
        SelfKifuExport.main(new String[0]);
        System.exit(0);  // 対局のスレッドが残っていても終わる
    }
}
