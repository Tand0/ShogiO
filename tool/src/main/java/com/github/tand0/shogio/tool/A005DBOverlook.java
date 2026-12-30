package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.linux.TFLiteManagerLinux;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.TensoInterface;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 今の model が見誤りやすい局面を集め、読み直して、学習データにする。
 * <p>
 * 探索は、model が一番良いと見た手を選ぶ。そのため、実際より良く見えている手ほど選ばれやすい。
 * その手を指した後の局面は、ほとんどが棋譜に無いので、棋譜の局面だけを学習しても見誤りは直らない。
 * そこで、中盤の局面 (app.db.middle) ごとに次のことをする。
 * </p>
 * <ol>
 * <li>全部の合法手の後の局面を今の model で評価し、手番側から見て一番良い 1 つを選ぶ</li>
 * <li>選んだ局面を app.db.overlook の DB に入れる (勝敗は分からないので、win と los には「回数なし」の印の 1 を入れる)</li>
 * <li>{@link A004DBSearch} で、選んだ局面を読み直す (app.db.overlook の名前_search.db)</li>
 * </ol>
 * <p>
 * A006DBWrite は、読み直した値だけを教師信号にして書き出す。
 * 設定に app.db.overlook が無ければ、何もしない。引数は A004DBSearch と同じ (db= を指定した場合は何もしない)。
 * </p>
 */
public class A005DBOverlook extends MyTimer {

    /** 「回数なし」の印 (勝敗が分からない局面の win と los) */
    static final int NO_RESULT = 1;

    /** 選んだ局面の保存 (別の局面から同じ局面に進むことがあるので、2 回目からは無視する) */
    static final String INSERT_OVERLOOK_SQL = """
        INSERT OR IGNORE INTO mytable (key1, key2, key3, key4, win, los) VALUES (?, ?, ?, ?, ?, ?);""";

    /** 選んだ局面の手数の保存 */
    static final String INSERT_OVERLOOK_TURN_SQL = """
        INSERT OR IGNORE INTO turntable (key1, key2, key3, key4, turn, max) VALUES (?, ?, ?, ?, ?, ?);""";

    /** 1 つの仕事で評価する元の局面の数 (合法手の後の局面を、まとめて推論するため) */
    private static final int TASK_ROWS = 16;

    /** 元の局面
     * @param key 局面のキー (4 つ)
     * @param turn 手数
     * @param max 総手数
     */
    record Row(long[] key, long turn, long max) {
    }

    /** 見誤りやすい局面を学習に足すか (設定に app.db.overlook と、元になる app.db.middle があるか)
     * @return 設定があれば true
     * @throws IOException 設定を読めない場合
     */
    static boolean isEnabled() throws IOException {
        // getString は、キーが無いとキーの名前をそのまま返す
        return A003DBDivide.isMiddleEnabled()
                && !PropertyDefine.APP_DB_OVERLOOK.equals(MyPropertiesAccess.getString(PropertyDefine.APP_DB_OVERLOOK));
    }

    /** 選んだ局面の DB
     * @return DB のファイル
     * @throws IOException 設定を読めない場合
     */
    static File overlookDb() throws IOException {
        return new File(MyPropertiesAccess.toLocalPath(MyPropertiesAccess.getString(PropertyDefine.APP_DB_OVERLOOK)));
    }

    /** 引数から値を取り出す
     * @param arg 「名前=値」の形の引数
     * @param name 名前
     * @return 値 (無ければ null)
     */
    static String argOf(String[] arg, String name) {
        for (String a : arg) {
            if (a.toLowerCase(Locale.ROOT).startsWith(name + "=")) {
                return a.substring(name.length() + 1).trim();
            }
        }
        return null;
    }

    /** WSL で動かすコマンドを作る (run_search.sh に、動かすクラスを環境変数で渡す)
     * @param arg 引数
     * @return コマンド
     */
    static List<String> buildWslCommand(String[] arg) {
        final List<String> command = new ArrayList<>(A004DBSearch.buildWslCommand(arg));
        command.addAll(command.indexOf("bash"), List.of("env", "SEARCH_CLASS=" + A005DBOverlook.class.getName()));
        return command;
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (A004DBSearch と同じ)
     * @throws SQLException SQL の例外
     * @throws IOException IO の例外
     * @throws InterruptedException 割り込まれた場合
     */
    public static void main(String[] arg) throws SQLException, IOException, InterruptedException {
        new A004DBSearch().parseArgs(arg);  // 引数を確かめる
        if (!isEnabled() || (argOf(arg, "db") != null)) {
            System.out.println("skip 見誤りやすい局面: 設定に app.db.overlook が無いか、db= が指定されています");
            return;
        }
        final String model = argOf(arg, "model");
        final String modelDir = (model != null) ? MyPropertiesAccess.toLocalPath(model)
                : TFLiteManagerLinux.defaultModelDir();
        if ((modelDir == null) || !A004DBSearch.savedModelFile(modelDir).exists()) {
            System.out.println("skip 見誤りやすい局面: model がまだありません (先に学習します): " + modelDir);
            return;
        }
        if (!MyPropertiesAccess.isLinux()) {
            runOnWsl(arg);
            return;
        }
        final File middle = new File(MyPropertiesAccess.toLocalPath(
                MyPropertiesAccess.getString(PropertyDefine.APP_DB_MIDDLE)));
        if (!middle.exists()) {
            System.out.println("skip 見誤りやすい局面: 中盤の局面の DB がありません: " + middle);
            return;
        }
        final File save = overlookDb();
        if (isUpToDate(save, List.of(middle))) {
            // model を学習した後に選び直すと、A000All を動かすたびに学習が続いてしまう。
            // 新しい model で選び直すのは B000All (この DB を .old にしてから呼ぶ)
            System.out.println("skip db=" + save + " : 新しい model で選び直すときは B000All を使ってね!");
        } else {
            try (TFLiteManagerLinux tenso = new TFLiteManagerLinux(modelDir)) {
                if (!tenso.isAvailable()) {
                    throw new IOException("モデルを読み込めません: " + modelDir);
                }
                new A005DBOverlook().select(middle, save, tenso, A004DBSearch.GPU_THREADS / 8);
            }
        }
        final List<String> searchArgs = new ArrayList<>(List.of(arg));
        searchArgs.add("db=" + PropertyDefine.APP_DB_OVERLOOK);
        final A004DBSearch search = new A004DBSearch();
        search.parseArgs(searchArgs.toArray(new String[0]));
        search.run();
    }

    /** Windows から WSL の run_search.sh を呼ぶ (A004DBSearch.runOnWsl() と同じ方法)
     * @param arg 引数
     * @throws IOException jar を作れなかった場合や、WSL での処理が失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private static void runOnWsl(String[] arg) throws IOException, InterruptedException {
        final File root = new File(".").getAbsoluteFile().getParentFile();
        final int gradleExit = A004DBSearch.runProcess(A004DBSearch.buildGradleCommand(root), root);
        if (gradleExit != 0) {
            throw new IOException("jar を作れませんでした: exit_code=" + gradleExit);
        }
        final List<String> command = buildWslCommand(arg);
        System.out.println("WSL で見誤りやすい局面を集めます: " + String.join(" ", command));
        final int exitCode = A004DBSearch.runProcess(command, root);
        if (exitCode != 0) {
            throw new IOException("見誤りやすい局面を集められませんでした: exit_code=" + exitCode);
        }
    }

    /**
     * 元の局面ごとに、model が一番良いと見た手の後の局面を選んで保存する。
     * 作りかけの名前で書き、最後まで終わってから本来の名前に変える
     * @param middle 元の局面の DB
     * @param save 保存先の DB
     * @param tenso 評価関数
     * @param threads スレッド数
     * @throws SQLException SQL の例外
     * @throws IOException IO の例外
     * @throws InterruptedException 割り込まれた場合
     */
    void select(File middle, File save, TensoInterface tenso, int threads)
            throws SQLException, IOException, InterruptedException {
        final File temp = tempDbOf(save);
        deleteTempDb(temp);
        System.out.println(getTime(System.currentTimeMillis()) + "見誤りやすい局面を選びます: " + middle + " -> " + save);
        final AtomicLong saved = new AtomicLong();
        final Semaphore inFlight = new Semaphore(threads * 2);  // 読み出しすぎないようにする
        final List<Throwable> errors = new ArrayList<>();
        long rows = 0;
        try (Connection read = DriverManager.getConnection(DBBase.toReadOnlyUrl(middle.getPath()),
                     DBBase.readOnlyConfig().toProperties());
             Statement st = read.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
             Connection write = DriverManager.getConnection("jdbc:sqlite:" + temp.getAbsolutePath(),
                     DBBase.bulkWriteConfig().toProperties());
             Statement create = write.createStatement()) {
            createSQL(create);
            write.setAutoCommit(false);
            try (PreparedStatement ps1 = write.prepareStatement(INSERT_OVERLOOK_SQL);
                 PreparedStatement ps2 = write.prepareStatement(INSERT_OVERLOOK_TURN_SQL)) {
                try (ResultSet rs = st.executeQuery(DBBase.COUNT_TABLE + ";")) {
                    setCountMax(rs.next() ? rs.getLong("total_count") : 0);
                }
                try (ExecutorService pool = Executors.newFixedThreadPool(threads);
                     ResultSet rs = st.executeQuery(SELECT_ALL_TABLE + ";")) {
                    boolean more = true;
                    while (more) {
                        final List<Row> task = new ArrayList<>(TASK_ROWS);
                        while ((task.size() < TASK_ROWS) && (more = rs.next())) {
                            task.add(new Row(new long[] {rs.getLong("key1"), rs.getLong("key2"),
                                    rs.getLong("key3"), rs.getLong("key4")}, rs.getLong("turn"), rs.getLong("max")));
                        }
                        synchronized (errors) {
                            if (!errors.isEmpty()) {
                                break;
                            }
                        }
                        if (task.isEmpty()) {
                            break;
                        }
                        rows += task.size();
                        inFlight.acquire();
                        pool.execute(() -> {
                            try {
                                final List<Row> best = selectBest(task, tenso);
                                synchronized (saved) {
                                    for (Row r : best) {
                                        save(ps1, ps2, r);
                                    }
                                    saved.addAndGet(best.size());
                                }
                            } catch (Throwable e) {
                                synchronized (errors) {
                                    errors.add(e);
                                }
                            } finally {
                                inFlight.release();
                            }
                        });
                        printTimer(rows, null, null, null, "overlook");
                    }
                }   // ここで close()。全部の仕事が終わるのを待つ
            }
            synchronized (errors) {
                if (!errors.isEmpty()) {
                    throw new IllegalStateException("見誤りやすい局面を選ぶ途中で例外が起きました", errors.getFirst());
                }
            }
            write.commit();
        }
        commitTempDb(temp, save);
        System.out.println(getTime(System.currentTimeMillis()) + "選び終わり: 元の局面="
                + String.format(Locale.JAPANESE, "%,d", rows)
                + " 選んだ局面=" + String.format(Locale.JAPANESE, "%,d", saved.get()) + " (重複を含む)");
    }

    /** 選んだ局面を 1 つ保存する
     * @param ps1 局面の保存
     * @param ps2 手数の保存
     * @param r 選んだ局面
     * @throws SQLException SQL の例外
     */
    private static void save(PreparedStatement ps1, PreparedStatement ps2, Row r) throws SQLException {
        for (int i = 0; i < 4; i++) {
            ps1.setLong(i + 1, r.key()[i]);
            ps2.setLong(i + 1, r.key()[i]);
        }
        ps1.setInt(5, NO_RESULT);
        ps1.setInt(6, NO_RESULT);
        ps1.executeUpdate();
        ps2.setLong(5, r.turn());
        ps2.setLong(6, r.max());
        ps2.executeUpdate();
    }

    /**
     * 元の局面ごとに、手番側から見て model が一番良いと見た手の後の局面を選ぶ。
     * 指せる手が無い局面と、すぐ勝てる局面は飛ばす
     * @param rows 元の局面
     * @param tenso 評価関数
     * @return 選んだ局面 (キーは学習データと同じ向き (先手番) にそろえる。手数は 1 つ進める)
     */
    static List<Row> selectBest(List<Row> rows, TensoInterface tenso) {
        final List<Table> all = new ArrayList<>();
        final List<Table> parents = new ArrayList<>();
        final int[] end = new int[rows.size()];
        for (int i = 0; i < end.length; i++) {
            final Table table = new TableKey(rows.get(i).key()).createTable();
            parents.add(table);
            final List<AbstractTable> children = table.createChild();
            // createChild() は、勝ちの局面では元の局面を 1 つだけ返す
            if ((children.size() != 1) || !table.equals(children.getFirst().table)) {
                for (AbstractTable child : children) {
                    all.add(child.table);
                }
            }
            end[i] = all.size();
        }
        final Float[] rates = all.isEmpty() ? new Float[0] : tenso.runCompiledModelBatch(all);
        final InputGen inputGen = new InputGen();  // 作業用の配列を持つので、スレッドの間で使い回さない
        final List<Row> result = new ArrayList<>(end.length);
        for (int i = 0, from = 0; i < end.length; from = end[i++]) {
            final boolean sente = parents.get(i).getSide() == 0;
            int best = -1;
            for (int c = from; c < end[i]; c++) {
                // 評価値は先手の勝率なので、後手番では一番小さいものを選ぶ
                if ((rates[c] != null) && ((best < 0)
                        || (sente ? (rates[best] < rates[c]) : (rates[c] < rates[best])))) {
                    best = c;
                }
            }
            if (0 <= best) {
                final Row row = rows.get(i);
                result.add(new Row(inputGen.createInputGenKey(new TableKey(all.get(best))).getKey(),
                        row.turn() + 1, Math.max(row.max(), row.turn() + 1)));
            }
        }
        return result;
    }
}
