package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.linux.TFLiteManagerLinux;
import com.github.tand0.shogio.util.PropertyDefine;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 学習を一回り進める。
 * <p>
 * A000All は出来上がっているものを飛ばすので、学習した後にもう一度動かしても何もしない。
 * 学習した model で探索し直して学習データを作り直すには、次のファイルを片付ける必要がある。
 * このクラスはそれを行ってから、A004DBSearch、A006DBWrite、A007RunPython の順に動かし、
 * 最後に、新しい model に合わせて Policy を学習し直す (A008PolicyWrite、A009RunPolicy)
 * (A001～A003 の DB は棋譜から作るもので、学習では変わらないのでそのまま使う)。
 * <ol>
 * <li>探索値の DB (mytable_total_search.db): 今の model より古ければ、名前を .old に変えて残す
 *     (A004DBSearch が今の model で探索し直す)。今の model より新しければ、今の model で探索済みなので残す。</li>
 * <li>total の学習データのフォルダ (bin_mytable_total): 1 で探索し直す場合は消す
 *     (A006DBWrite が新しい探索値で作り直す)。</li>
 * <li>中盤の局面 (app.db.middle) の探索値の DB と学習データも、1、2 と同じように片付ける。</li>
 * <li>model.keras: 引数 {@code scratch=true} の場合だけ、名前を .old に変えて残す (最初から学習し直す)。
 *     ふだんは残して、続きから学習する。</li>
 * </ol>
 * 引数は「名前=値」の形で渡す。
 * <ul>
 * <li>{@code limit}、{@code depth}、{@code son}、{@code factory}、{@code threads}、{@code model}:
 *     A004DBSearch にそのまま渡す。</li>
 * <li>{@code lr}: 学習率 (既定 {@value #DEFAULT_LEARNING_RATE})。
 *     続きから学習するときは、最初の学習 (1e-3) より小さくして、今の model を壊さないようにする。
 *     {@code scratch=true} の場合の既定は Python の既定値 (1e-3)。</li>
 * <li>{@code scratch=true}: model.keras を .old にして、最初から学習し直す。</li>
 * <li>{@code dry=true}: 片付けるものを表示するだけで、何も変えない。</li>
 * </ul>
 * 途中で止まった場合は、もう一度このクラスを動かせばよい
 * (探索値の DB は今の model より新しいので片付けず、A004DBSearch は作りかけの DB の続きから探索する)。
 */
public class B000All {
    /** 続きから学習するときの既定の学習率 */
    static final String DEFAULT_LEARNING_RATE = "1e-4";

    /** 学習率の最低値 (A001_create.py の learning_rate_last) */
    static final double MIN_LEARNING_RATE = 1e-6;

    /** A004DBSearch に渡す引数の名前 */
    static final Set<String> SEARCH_KEYS = Set.of("limit", "depth", "son", "factory", "threads", "model");

    /**
     * 引数を解析した結果
     * @param searchArgs A004DBSearch に渡す引数
     * @param learningRate 学習率 (null の場合は Python の既定値)
     * @param scratch true: 最初から学習し直す
     * @param dryRun true: 表示するだけ
     */
    record Options(List<String> searchArgs, String learningRate, boolean scratch, boolean dryRun) {
        /**
         * A004DBSearch に渡す model の指定 (無ければ null)
         * @return model= の値
         */
        String model() {
            for (String a : searchArgs) {
                if (a.toLowerCase(Locale.ROOT).startsWith("model=")) {
                    return a.substring("model=".length()).trim();
                }
            }
            return null;
        }
    }

    /**
     * 引数を解析する
     * @param arg 「名前=値」の形の引数
     * @return 解析した結果
     */
    static Options parse(String[] arg) {
        final List<String> searchArgs = new ArrayList<>();
        String lr = null;
        boolean scratch = false;
        boolean dry = false;
        for (String a : (arg == null) ? new String[0] : arg) {
            final int pos = a.indexOf('=');
            if (pos <= 0) {
                throw new IllegalArgumentException("名前=値 の形で指定してください: " + a);
            }
            final String key = a.substring(0, pos).trim().toLowerCase(Locale.ROOT);
            final String value = a.substring(pos + 1).trim();
            if (SEARCH_KEYS.contains(key)) {
                searchArgs.add(key + "=" + value);
            } else {
                switch (key) {
                    case "lr" -> lr = checkLearningRate(value);
                    case "scratch" -> scratch = Boolean.parseBoolean(value);
                    case "dry" -> dry = Boolean.parseBoolean(value);
                    default -> throw new IllegalArgumentException("知らない引数です: " + key);
                }
            }
        }
        if ((lr == null) && !scratch) {
            lr = DEFAULT_LEARNING_RATE;
        }
        return new Options(List.copyOf(searchArgs), lr, scratch, dry);
    }

    /**
     * 学習率を確かめる
     * @param value 学習率の文字列
     * @return 学習率の文字列 (そのまま)
     */
    static String checkLearningRate(String value) {
        final double v;
        try {
            v = Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("lr は数で指定してください: " + value, e);
        }
        if (!((MIN_LEARNING_RATE < v) && (v < 1.0))) {
            throw new IllegalArgumentException("lr は " + MIN_LEARNING_RATE + " より大きく 1 より小さい値にしてください: " + value);
        }
        return value;
    }

    /**
     * 学習を進めるために、ファイルを片付ける
     * @param searchDb 探索値の DB
     * @param savedModel 探索に使う model (SavedModel の saved_model.pb)
     * @param totalBinDir その探索値を使う学習データのフォルダ (total か、中盤の局面)
     * @param modelKeras 学習の続きに使う model.keras
     * @param scratch true: model.keras も片付ける (最初から学習し直す)
     * @param dryRun true: 片付けるものを返すだけで、何も変えない
     * @return 片付けたもの (dryRun の場合は片付けるもの) の説明
     * @throws IOException 名前を変えられない、または消せない場合
     */
    static List<String> prepare(File searchDb, File savedModel, Path totalBinDir, File modelKeras,
                                boolean scratch, boolean dryRun) throws IOException {
        final List<String> actions = new ArrayList<>();
        if (A004DBSearch.isSourceNewer(searchDb, savedModel)) {
            // 探索値は古い model で探索したもの: 今の model で探索し直す
            actions.add("探索値の DB を .old にする: " + searchDb);
            if (Files.isDirectory(totalBinDir)) {
                actions.add("学習データを消す: " + totalBinDir);
            }
            if (!dryRun) {
                A004DBSearch.moveToOld(searchDb);
                if (Files.isDirectory(totalBinDir)) {
                    A006DBWrite.cleanSaveDir(totalBinDir);
                }
            }
        } else if (searchDb.exists()) {
            actions.add("探索値の DB は今の model で探索済みなので残す: " + searchDb);
        }
        if (scratch && modelKeras.exists()) {
            actions.add("model.keras を .old にする (最初から学習し直す): " + modelKeras);
            if (!dryRun) {
                A004DBSearch.moveToOld(modelKeras);
            }
        }
        return actions;
    }

    /**
     * 学習データのフォルダを求める (A006DBWrite と同じ決め方)
     * @param db 学習データの元の DB のプロパティ名
     * @return 学習データのフォルダ
     * @throws IOException 設定を読めない場合
     */
    static Path binDir(String db) throws IOException {
        final A006DBWrite write = new A006DBWrite();
        write.setLoadDB(new String[] {db});
        return Paths.get(write.setTargetDb());
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (クラスの説明を参照)
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     * @throws InterruptedException 割り込まれた場合
     */
    static void main(String[] arg) throws SQLException, IOException, InterruptedException {
        //
        System.setOut(
                new PrintStream(
                        new FileOutputStream(FileDescriptor.out),
                        true, StandardCharsets.UTF_8));
        final Options options = parse(arg);
        //
        // A000All は冪等性があるので、入ってない場合はここで動かしても問題ない
        A000All.main(new String[0]);
        //
        final String[] searchArgs = options.searchArgs().toArray(new String[0]);
        new A004DBSearch().parseArgs(searchArgs);  // 片付ける前に、A004DBSearch の引数を確かめる
        //
        final File sourceDb = new File(MyPropertiesAccess.toLocalPath(
                MyPropertiesAccess.getString(A004DBSearch.READ_DB)));
        final String modelDir = (options.model() != null) ? MyPropertiesAccess.toLocalPath(options.model())
                : TFLiteManagerLinux.defaultModelDir();
        final File savedModel = A004DBSearch.savedModelFile(modelDir);
        // app.model.kind で選んだ model の置き場 (Python が学習の続きに使う model.keras がある)
        final File modelKeras = new File(TFLiteManagerLinux.modelRootDir(), "model.keras");
        if (!sourceDb.exists() || !savedModel.exists()) {
            throw new IllegalStateException("学習を進める前に、A000All を最後まで動かしてください"
                    + " (" + sourceDb + " と " + savedModel + " が必要です)");
        }
        //
        System.out.println(B000All.class.getName() + (options.dryRun() ? " (表示だけ)" : ""));
        System.out.println("A004DBSearch の引数: " + String.join(" ", searchArgs));
        System.out.println("学習率: " + ((options.learningRate() != null) ? options.learningRate() : "Python の既定値")
                + (options.scratch() ? " (最初から学習し直す)" : " (続きから学習する)"));
        for (String db : A004DBSearch.defaultDbs()) {
            final File searchDb = new File(A004DBSearch.toSearchDbPath(
                    MyPropertiesAccess.toLocalPath(MyPropertiesAccess.getString(db))));
            // model.keras を片付けるのは 1 回だけ
            final boolean scratch = options.scratch() && db.equals(A004DBSearch.READ_DB);
            for (String action : prepare(searchDb, savedModel, binDir(db), modelKeras, scratch, options.dryRun())) {
                System.out.println(action);
            }
        }
        if (A005DBOverlook.isEnabled()) {
            // 見誤りやすい局面は model ごとに違うので、新しい model で選び直す
            final File overlookDb = A005DBOverlook.overlookDb();
            for (String action : prepare(new File(A004DBSearch.toSearchDbPath(overlookDb.getPath())), savedModel,
                    binDir(PropertyDefine.APP_DB_OVERLOOK), modelKeras, false, options.dryRun())) {
                System.out.println(action);
            }
            if (A004DBSearch.isSourceNewer(overlookDb, savedModel)) {
                System.out.println("見誤りやすい局面の DB を .old にする: " + overlookDb);
                if (!options.dryRun()) {
                    A004DBSearch.moveToOld(overlookDb);
                }
            }
        }
        if (options.dryRun()) {
            return;
        }
        System.out.println(A004DBSearch.class.getName());
        A004DBSearch.main(searchArgs);
        System.out.println(A005DBOverlook.class.getName());
        A005DBOverlook.main(searchArgs);
        System.out.println(A006DBWrite.class.getName());
        A006DBWrite.main(new String[0]);
        System.out.println(A007RunPython.class.getName());
        A007RunPython.run(options.learningRate());
        System.out.println(A008PolicyWrite.class.getName());
        A008PolicyWrite.main(new String[0]);
        System.out.println(A009RunPolicy.class.getName());
        A009RunPolicy.main(new String[0]);
    }
}
