package com.github.tand0.shogio.tool;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;

/**
 * 全てをいっきにやる。
 * <p>
 * 1 番目の引数に処理の名前 (例: {@code A003}) を渡すと、その処理から始める。
 * A001DBCreate と A002DBSmall は何時間もかかるので、
 * 途中で止まったときは、止まった処理からやり直せるようにしている。
 * <p>
 * 実行中に core.jar や tool.jar を作り直すと、まだ読み込んでいないクラスが見つからなくなり
 * {@link NoClassDefFoundError} で止まる。
 * 実行中もビルドしたい場合は {@code ./gradlew :tool:runAll} を使う
 * (jar を別のフォルダにコピーしてから、そこで実行する)。
 */
public class A000All {
    /** 1 つの処理 */
    @FunctionalInterface
    private interface Step {
        /**
         * 処理を実行する
         * @param arg arg
         * @throws SQLException SQL Exception
         * @throws IOException IO Exception
         * @throws InterruptedException 割り込まれた場合
         */
        void run(String[] arg) throws SQLException, IOException, InterruptedException;
    }

    /**
     * 処理の名前と中身
     * @param clazz 処理のクラス (名前の表示と開始位置の指定に使う)
     * @param step 処理の中身
     */
    private record Named(Class<?> clazz, Step step) {
        /**
         * 開始位置の指定がこの処理を指しているか
         * @param from 開始位置 (例: A003、A003DBDivide)
         * @return 指していれば true
         */
        boolean matches(String from) {
            String name = clazz.getSimpleName();
            return name.equalsIgnoreCase(from) || name.regionMatches(true, 0, from, 0, from.length());
        }
    }

    /** 実行する順番 */
    private static final List<Named> STEPS = List.of(
            new Named(A001DBCreate.class, A001DBCreate::main),
            new Named(A002DBSmall.class, A002DBSmall::main),
            new Named(A003DBDivide.class, A003DBDivide::main),
            new Named(A004DBSearch.class, A004DBSearch::main),
            new Named(A005DBOverlook.class, A005DBOverlook::main),
            new Named(A006DBWrite.class, A006DBWrite::main),
            new Named(A007RunPython.class, A007RunPython::main),
            new Named(A008PolicyWrite.class, A008PolicyWrite::main),
            new Named(A009RunPolicy.class, A009RunPolicy::main));

    /**
     * 開始位置を求める
     * @param arg arg (1 番目が開始位置。無ければ最初から)
     * @return STEPS の添字
     */
    static int startIndex(String[] arg) {
        if (arg == null || arg.length == 0 || arg[0] == null || arg[0].isBlank()) {
            return 0;
        }
        String from = arg[0].trim();
        for (int i = 0; i < STEPS.size(); i++) {
            if (STEPS.get(i).matches(from)) {
                return i;
            }
        }
        throw new IllegalArgumentException("unknown step: " + from
                + " (A001, A002, A003, A004, A005, A006, A007, A008, A009 のどれかを指定する)");
    }

    /**
     * 各処理に渡す引数を求める (1 番目の開始位置を除いたもの)。
     * 例えば {@code A004 limit=2000000} なら、各処理には {@code limit=2000000} を渡す
     * (開始位置の名前まで渡すと、A004DBSearch が知らない引数として止まる)
     * @param arg arg
     * @return 各処理に渡す引数
     */
    static String[] stepArgs(String[] arg) {
        if ((arg == null) || (arg.length == 0)) {
            return new String[0];
        }
        return Arrays.copyOfRange(arg, 1, arg.length);
    }

    /**
     * メイン処理
     * @param arg arg (1 番目に開始する処理の名前を渡せる。例: A003。2 番目からは各処理に渡す。例: A004 limit=2000000)
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws SQLException, IOException, InterruptedException {
        System.setOut(
                new PrintStream(
                        new FileOutputStream(FileDescriptor.out),
                        true, StandardCharsets.UTF_8));
        int start = startIndex(arg);
        String[] stepArgs = stepArgs(arg);
        for (int i = start; i < STEPS.size(); i++) {
            Named named = STEPS.get(i);
            System.out.println(named.clazz().getName());
            named.step().run(stepArgs);
        }
    }
}
