package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.engin.EngineExplorerMinMax;
import com.github.tand0.shogio.engin.EngineRequest;
import com.github.tand0.shogio.engin.EngineResponse;
import com.github.tand0.shogio.linux.TFLiteManagerLinux;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.TensoInterface;

import org.sqlite.SQLiteConfig;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A003DBDivide で作った DB の局面を、今の評価関数 (model_saved_model) と探索エンジンで読み直し、
 * 探索値 (手番側の勝率) を保存する。
 * <p>
 * 保存先は元の DB と同じフォルダの「元の名前_search.db」の searchtable。
 * 元の DB は読み取り専用で開き、書き換えない。
 * すでに searchtable にある局面は飛ばすので、途中で止めても続きから再開できる。
 * </p>
 * <p>
 * TensorFlow Java には Windows 用のネイティブライブラリが無いので、Linux (WSL) で動かすこと
 * (tool/src/run_search.sh)。Windows で main() を呼んだ場合は、wsl.exe で run_search.sh を呼ぶ
 * (A006RunPython と同じ。A000All からそのまま呼べる)。
 * </p>
 * 引数は「名前=値」の形で指定する (省略した場合は標準値)。
 * <ul>
 * <li>db=読み込む DB (プロパティ名かパス。標準: app.db.total と、中盤の局面の app.db.middle の両方)</li>
 * <li>limit=新しく読む局面数の上限 (DB ごとの数。0 は全部。標準: 1000000)</li>
 * <li>depth=読みの深さ (標準: 1。この先は静止探索で駒の取り合いだけ読む。
 *     CPU 16 スレッドで 深さ 1 は約 6 局面/秒、深さ 2 は約 0.9 局面/秒)</li>
 * <li>son=静かな手 (駒を取らない・王手でない手) を読む数 (標準: 10)</li>
 * <li>factory=1 局面の探索で作る局面数の上限 (標準: 20000)</li>
 * <li>threads=スレッド数 (標準: GPU 版は 256、CPU 版は CPU 数の半分。GPU 版はスレッドが多いほど
 *     1 回の推論にまとまる局面が増えて速い)</li>
 * <li>model=SavedModel のフォルダ (標準: config.properties の app.model.dir の下の model_saved_model)</li>
 * </ul>
 */
public class A004DBSearch extends MyTimer {

    /** 探索値のテーブルの作成 */
    public static final String CREATE_SEARCH_TABLE_SQL = """
        CREATE TABLE IF NOT EXISTS searchtable (
            key1 INTEGER NOT NULL,
            key2 INTEGER NOT NULL,
            key3 INTEGER NOT NULL,
            key4 INTEGER NOT NULL,
            eval REAL NOT NULL,
            depth INTEGER NOT NULL,
            PRIMARY KEY (key1, key2, key3, key4)
        );""";

    /** 探索値の保存 (同じ局面は上書きする) */
    public static final String INSERT_SEARCH_SQL = """
        INSERT OR REPLACE INTO searchtable (key1, key2, key3, key4, eval, depth)
            VALUES (?, ?, ?, ?, ?, ?);""";

    /** 保存済みの局面のキーの取得 */
    public static final String SELECT_SEARCH_KEY_SQL = "SELECT key1, key2, key3, key4 FROM searchtable;";

    /** 探索する局面を読む SQL (ランダムな順番)。
     * win か los が 0 の局面 (棋譜の詰み手順で、勝敗が確定している局面) は、
     * A005DBWrite.mixTarget() が探索値を混ぜないので、探索しても無駄になる。最初から読まない
     */
    public static final String SELECT_TARGET_SQL = SELECT_ALL_TABLE
            + " WHERE (0 < m.win) AND (0 < m.los) ORDER BY RANDOM();";

    /** GPU 版のスレッド数の標準 (スレッドが多いほど 1 回の推論にまとまる局面が増える。
     * 計測用の 15,000 局面で 64 スレッド 62 秒、128 スレッド 50 秒、256 スレッド 45 秒) */
    static final int GPU_THREADS = 256;

    /** 何局面ごとに commit するか */
    private static final int COMMIT_INTERVAL = 1000;

    /** 局面のキー (HashSet で使う)
     * @param key1 キー1
     * @param key2 キー2
     * @param key3 キー3
     * @param key4 キー4
     */
    public record Key(long key1, long key2, long key3, long key4) {
    }

    /** 読み込む DB (プロパティ名かパス) */
    public final static String READ_DB = PropertyDefine.APP_DB_TOTAL;

    /** 読み込む DB (引数 db=。プロパティ名かパス。null は {@link #defaultDbs()} の全部) */
    private String readDb = null;

    /** 標準で読み込む DB (total と、設定があれば中盤の局面)
     * @return プロパティ名の一覧
     * @throws IOException 設定を読めない場合
     */
    static List<String> defaultDbs() throws IOException {
        return defaultDbs(A003DBDivide.isMiddleEnabled());
    }

    /** 標準で読み込む DB
     * @param middle true: 中盤の局面も読む
     * @return プロパティ名の一覧 (total が先)
     */
    static List<String> defaultDbs(boolean middle) {
        return middle ? List.of(READ_DB, PropertyDefine.APP_DB_MIDDLE) : List.of(READ_DB);
    }

    /** 探索値の DB に入れる局面数の上限 (0 は全部)。
     * 作りかけの DB の続きから探索する場合は、保存済みの局面も含めた数 */
    private long limit = 1000000;

    /** 読みの深さ */
    private int depth = 1;

    /** 静かな手を読む数 */
    private int son = 10;

    /** 1 局面の探索で作る局面数の上限 */
    private long factory = 20000;

    /** スレッド数 */
    private int threads = TFLiteManagerLinux.isGpuBuild()
            ? GPU_THREADS : Math.max(1, Runtime.getRuntime().availableProcessors() / 2);

    /** SavedModel のフォルダ (null は標準) */
    private String model = null;

    /** 保存用のステートメント */
    private PreparedStatement psSave;

    /** 保存用のコネクション */
    private Connection connSave;

    /** commit していない件数 */
    private int notCommitted = 0;

    /** 保存した件数 */
    private final AtomicLong savedCount = new AtomicLong();

    /** 探索値が得られなかった件数 */
    private final AtomicLong failCount = new AtomicLong();

    /** 終わった件数 */
    private final AtomicLong doneCount = new AtomicLong();

    /** 最初に起きた例外 (ワーカースレッドで起きたもの) */
    private volatile Throwable workerError = null;

    /** 評価関数 (統計の表示に使う) */
    private volatile TFLiteManagerLinux tensoForStats = null;

    /** 推論の統計 (表示用)
     * @return 推論の統計 (評価関数が無い場合は空文字)
     */
    private String statistics() {
        final TFLiteManagerLinux t = tensoForStats;
        return (t == null) ? "" : " " + t.getStatistics();
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数
     * @throws SQLException SQL の例外
     * @throws IOException IO の例外
     * @throws InterruptedException 割り込まれた場合
     */
    public static void main(String[] arg) throws SQLException, IOException, InterruptedException {
        A004DBSearch search = new A004DBSearch();
        search.parseArgs(arg);  // Windows で動かす場合も、WSL に渡す前に引数を確かめる
        if (!MyPropertiesAccess.isLinux()) {
            // TensorFlow Java には Windows 用のネイティブライブラリが無いので、WSL で動かす
            search.runOnWsl(arg);
            return;
        }
        if (search.readDb != null) {
            search.run();
            return;
        }
        for (String db : defaultDbs()) {
            final A004DBSearch one = new A004DBSearch();  // 件数などを引き継がないように、DB ごとに作り直す
            one.parseArgs(arg);
            one.readDb = db;
            one.run();
        }
    }

    /** WSL で実行するスクリプト (プロジェクトのルートからの相対パス) */
    public static final String WSL_SCRIPT = "./tool/src/run_search.sh";

    /** WSL で動かす前に jar とライブラリを作る Gradle のタスク */
    public static final String GRADLE_TASK = ":tool:copyRuntimeLibs";

    /** WSL で run_search.sh を動かすコマンドを作る
     * @param arg A004DBSearch の引数 (そのまま run_search.sh に渡す)
     * @return コマンド
     */
    public static List<String> buildWslCommand(String[] arg) {
        List<String> command = new ArrayList<>(List.of("wsl.exe", "-e", "bash", WSL_SCRIPT));
        command.addAll(List.of(arg));
        return command;
    }

    /** jar を作るコマンドを作る (Windows)。
     * gradlew.bat は絶対パスで指定する
     * (環境変数 NoDefaultCurrentDirectoryInExePath があると、cmd.exe はカレントフォルダのプログラムを探さないため)
     * @param root プロジェクトのルート
     * @return コマンド
     */
    public static List<String> buildGradleCommand(File root) {
        return List.of("cmd.exe", "/c", new File(root, "gradlew.bat").getAbsolutePath(), GRADLE_TASK, "-q");
    }

    /**
     * Windows から WSL の run_search.sh を呼んで探索する (A006RunPython と同じ方法)。
     * <ol>
     * <li>モデル (model_saved_model) が無い場合は、まだ学習していないので何もしない
     *     (A005DBWrite は探索値なしで教師信号を作る)</li>
     * <li>gradlew.bat :tool:copyRuntimeLibs で tool.jar を作り直す (古い jar で動かさないため)</li>
     * <li>wsl.exe -e bash ./tool/src/run_search.sh 引数 を実行する</li>
     * </ol>
     * @param arg A004DBSearch の引数
     * @throws IOException jar を作れなかった場合や、WSL での探索が失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void runOnWsl(String[] arg) throws IOException, InterruptedException {
        final String modelDir = (model != null) ? model : TFLiteManagerLinux.defaultModelDir();
        if ((modelDir == null) || !new File(modelDir).isDirectory()) {
            System.out.println("モデルが無いので探索を飛ばします (先に学習してください): " + modelDir);
            return;
        }
        final File root = new File(".").getAbsoluteFile().getParentFile();
        if (!new File(root, "gradlew.bat").exists()) {
            throw new IOException("プロジェクトのルートで動かしてください (gradlew.bat がありません): " + root);
        }
        //
        // jar とライブラリを作り直す
        final List<String> gradle = buildGradleCommand(root);
        System.out.println("jar を作ります: " + String.join(" ", gradle));
        final int gradleExit = runProcess(gradle, root);
        if (gradleExit != 0) {
            throw new IOException("jar を作れませんでした: exit_code=" + gradleExit);
        }
        //
        // WSL で探索する
        final List<String> command = buildWslCommand(arg);
        System.out.println("WSL で探索します: " + String.join(" ", command));
        final int exitCode = runProcess(command, root);
        System.out.println("exit_code: " + exitCode);
        if (exitCode != 0) {
            throw new IOException("WSL での探索に失敗しました: exit_code=" + exitCode);
        }
    }

    /** プロセスを実行して終わるまで待つ (出力はそのまま表示する)
     * @param command コマンド
     * @param dir カレントフォルダ
     * @return 終了コード
     * @throws IOException 起動できなかった場合
     * @throws InterruptedException 割り込まれた場合
     */
    static int runProcess(List<String> command, File dir) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);  // 標準エラーを標準出力に合流させる
        pb.inheritIO();                // 標準出力をそのまま表示する
        pb.directory(dir);             // config.properties を読むので、プロジェクトのルートで動かす
        return pb.start().waitFor();
    }

    /** 引数を解析する
     * @param arg 「名前=値」の形の引数
     */
    public void parseArgs(String[] arg) {
        Map<String, String> map = new HashMap<>();
        for (String a : arg) {
            final int pos = a.indexOf('=');
            if (pos <= 0) {
                throw new IllegalArgumentException("名前=値 の形で指定してください: " + a);
            }
            map.put(a.substring(0, pos).trim().toLowerCase(Locale.ROOT), a.substring(pos + 1).trim());
        }
        for (Map.Entry<String, String> e : map.entrySet()) {
            final String v = e.getValue();
            switch (e.getKey()) {
                case "db" -> readDb = v;
                case "limit" -> limit = Long.parseLong(v);
                case "depth" -> depth = Math.max(1, Integer.parseInt(v));
                case "son" -> son = Math.max(1, Integer.parseInt(v));
                case "factory" -> factory = Math.max(1000, Long.parseLong(v));
                case "threads" -> threads = Math.max(1, Integer.parseInt(v));
                case "model" -> model = v;
                default -> throw new IllegalArgumentException("知らない引数です: " + e.getKey());
            }
        }
    }

    /** このクラスのソースのパス (プロジェクトのルートから)。
     * 探索の処理を変えたら、探索値の DB を作り直すために使う
     */
    static final String SOURCE_FILE = "tool/src/main/java/com/github/tand0/shogio/tool/A004DBSearch.java";

    /** ソースが探索値の DB より新しいか (探索の処理を変えた後か)
     * @param searchDb 探索値の DB
     * @param source このクラスのソース
     * @return ソースの方が新しい場合は true。どちらかが無い場合は false
     */
    static boolean isSourceNewer(File searchDb, File source) {
        if (!searchDb.exists() || !source.exists()) {
            return false;
        }
        return searchDb.lastModified() < source.lastModified();
    }

    /** ファイルの名前を「元の名前.old」に変えて残す (前の .old は消す)
     * @param file 名前を変えるファイル
     * @return 名前を変えた後のファイル
     * @throws IOException 前の .old を消せない、または名前を変えられない場合
     */
    public static File moveToOld(File file) throws IOException {
        final File old = new File(file.getPath() + ".old");
        if (old.exists() && !old.delete()) {
            throw new IOException("古いファイルを消せません: " + old);
        }
        if (!file.renameTo(old)) {
            throw new IOException("名前を変えられません: " + file + " -> " + old);
        }
        return old;
    }

    /** できあがった探索値の DB を、作りかけの DB に戻す (続きから探索して、足された局面だけを探索するため)。
     * 前の作りかけの DB は消す。
     * 作りかけの DB は model より古いと消されてしまう ({@link #isStaleTemp}) ので、日付を今にする
     * (探索済みの局面は、探索したときの model の値のまま使う。今の model で探索し直すときは B000All を使う)
     * @param searchDb できあがった探索値の DB
     * @param tempDb 作りかけの DB
     * @throws IOException 名前を変えられない場合
     */
    static void reopenAsTemp(File searchDb, File tempDb) throws IOException {
        deleteTempDb(tempDb);
        if (!searchDb.renameTo(tempDb)) {
            throw new IOException("名前を変えられません: " + searchDb + " -> " + tempDb);
        }
        if (!tempDb.setLastModified(System.currentTimeMillis())) {
            throw new IOException("日付を変えられません: " + tempDb);
        }
    }

    /** SavedModel の本体のファイル (更新時刻で model が新しくなったかを見る)
     * @param modelDir SavedModel のフォルダ
     * @return saved_model.pb
     */
    static File savedModelFile(String modelDir) {
        return new File(modelDir, "saved_model.pb");
    }

    /** 作りかけの DB が、今と違う処理か model で探索したものか
     * (その場合は続きから探索せずに作り直す)
     * @param tempDb 作りかけの DB
     * @param source このクラスのソース
     * @param savedModel SavedModel の本体のファイル
     * @return ソースか model が作りかけの DB より新しい場合は true
     */
    static boolean isStaleTemp(File tempDb, File source, File savedModel) {
        return isSourceNewer(tempDb, source) || isSourceNewer(tempDb, savedModel);
    }

    /** 探索値を保存する DB のパスを求める (元の名前_search.db)
     * @param sourceDb 元の DB のパス
     * @return 探索値を保存する DB のパス
     */
    public static String toSearchDbPath(String sourceDb) {
        final String base = sourceDb.endsWith(".db") ? sourceDb.substring(0, sourceDb.length() - 3) : sourceDb;
        return base + "_search.db";
    }

    /** 探索エンジンの評価値 (先手勝率。詰みは ±10) を、手番側の勝率 (0.0～1.0) にする
     * @param eval 探索エンジンの評価値
     * @param table 探索した局面
     * @return 手番側の勝率
     */
    public static float toSideToMoveRate(float eval, Table table) {
        final float sente = Math.clamp(eval, 0.0f, 1.0f);
        return (table.getSide() == 0) ? sente : 1.0f - sente;
    }

    /** 探索エンジンを作る
     * @param tenso 評価関数
     * @param depth 読みの深さ
     * @param son 静かな手を読む数
     * @param factory 1 局面の探索で作る局面数の上限
     * @return 探索エンジン
     */
    public static EngineExplorerMinMax createEngine(TensoInterface tenso, int depth, int son, long factory) {
        EngineExplorerMinMax engine = new EngineExplorerMinMax(tenso, new HashSet<>());
        engine.maxLevel(depth);
        engine.maxSon(son);
        engine.maxTableFactory(factory);
        // 推論の結果を局面をまたいで残すキャッシュは、1 エンジンで数十 MB になる。
        // スレッドごとにエンジンを作る (GPU 版は 256) と Java heap space で止まるので使わない
        // (局面はランダムな順番に読むので、残しても役に立たない。探索値は変わらない)
        engine.maxEvalCache(0);
        return engine;
    }

    /** 1 局面を探索する
     * @param engine 探索エンジン
     * @param table 局面
     * @param turn 手数
     * @return 手番側の勝率 (指し手が無い場合や評価できなかった場合は null)
     */
    public static Float searchOne(EngineExplorerMinMax engine, Table table, int turn) {
        // 探索エンジンは、手番側がもう詰んでいる局面と、すぐ勝てる (相手の玉を取れる、入玉宣言できる) 局面では
        // 指し手を返さない。勝敗は決まっているので、探索せずに手番側の勝率を返す (以前はここが fail になっていた)
        final List<AbstractTable> children = table.createChild();
        if (children.isEmpty()) {
            return 0.0f;  // 指せる手が無い (詰み)
        }
        if ((children.size() == 1) && table.equals(children.getFirst().table)) {
            return 1.0f;  // すぐ勝てる (createChild() は勝ちのとき元の局面を 1 つだけ返す)
        }
        EngineRequest r = new EngineRequest(x -> { }, turn,
                List.of(new AbstractTable(table)), false, 0);
        engine.fail(r);
        engine.createNow(r);
        EngineResponse res = engine.getNow();
        if ((res == null) || (res.newTable() == null)) {
            return null;
        }
        return toSideToMoveRate(res.eval(), table);
    }

    /**
     * 探索して保存する
     * @throws SQLException SQL の例外
     * @throws IOException IO の例外
     * @throws InterruptedException 割り込まれた場合
     */
    public void run() throws SQLException, IOException, InterruptedException {
        final String sourceDb = MyPropertiesAccess.toLocalPath(
                MyPropertiesAccess.getString((readDb != null) ? readDb : READ_DB));
        if (!(new File(sourceDb)).exists()) {
            System.out.println("skip db=" + sourceDb + " : DB not found!");
            return;
        }
        final String searchDb = toSearchDbPath(sourceDb);
        final File searchDbFile = new File(searchDb);
        // 探索は作りかけの名前 (.tmp) の DB に書き、最後まで終わってから本来の名前に変える
        // (途中で止まっても本来の名前の DB は残らないので、次の実行で作りかけの続きから探索する)
        final File tempDbFile = tempDbOf(searchDbFile);
        final String modelDir = (model != null) ? MyPropertiesAccess.toLocalPath(model)
                : TFLiteManagerLinux.defaultModelDir();
        if ((modelDir == null) || !savedModelFile(modelDir).exists()) {
            // app.model.kind で新しい種類の model を選んだ直後は、まだ学習していないので model が無い。
            // 探索せずに進み、今ある探索値の DB (前の model で探索したもの) をそのまま使う
            // (A006 で学習した後に B000All を動かすと、新しい model で探索し直す)
            System.out.println("skip db=" + searchDb + " : model がまだありません (先に学習します): " + modelDir);
            return;
        }
        if (searchDbFile.exists() && !isSourceNewer(searchDbFile, new File(SOURCE_FILE))
                && isSourceNewer(searchDbFile, new File(sourceDb))) {
            // 元の DB (棋譜を足して作り直した total) の方が新しい: 探索済みの局面は残し、足された局面だけを探索する
            reopenAsTemp(searchDbFile, tempDbFile);
            System.out.println(sourceDb + " が " + searchDb + " より新しいので、足された局面を探索します"
                    + " (探索済みの局面はそのまま使います)");
        } else if (searchDbFile.exists()) {
            if (!isSourceNewer(searchDbFile, new File(SOURCE_FILE))) {
                System.out.println("skip db=" + searchDb
                        + " : 新しい model で探索し直すときは B000All を使ってね!");
                return;
            }
            // 探索の処理を変えた後なので、古い探索値は使わない (消さずに名前を変えて残す)
            final File old = moveToOld(searchDbFile);
            System.out.println(SOURCE_FILE + " が " + searchDb + " より新しいので、探索し直します (古い DB は "
                    + old + " に残しました)");
        }
        if (tempDbFile.exists()) {
            if (isStaleTemp(tempDbFile, new File(SOURCE_FILE), savedModelFile(modelDir))) {
                deleteTempDb(tempDbFile);
                System.out.println("作りかけの DB は、古い処理か古い model で探索したものなので消しました: " + tempDbFile);
            } else {
                System.out.println("作りかけの DB の続きから探索します: " + tempDbFile);
            }
        }
        System.out.println(getTime(System.currentTimeMillis()) + " load=" + sourceDb);
        System.out.println(getTime(System.currentTimeMillis()) + " save=" + searchDb);
        System.out.println(getTime(System.currentTimeMillis()) + " model=" + modelDir);
        System.out.println(getTime(System.currentTimeMillis()) + " limit=" + limit);
        System.out.println(getTime(System.currentTimeMillis()) + " depth=" + depth);
        System.out.println(getTime(System.currentTimeMillis()) + " son=" + son);
        System.out.println(getTime(System.currentTimeMillis()) + " factory=" + factory);
        System.out.println(getTime(System.currentTimeMillis()) + " threads=" + threads);
        //
        try (TFLiteManagerLinux tenso = new TFLiteManagerLinux(modelDir)) {
            this.tensoForStats = tenso;
            if (!tenso.isAvailable()) {
                throw new IOException("モデルを読み込めません: " + modelDir);
            }
            SQLiteConfig readConfig = DBBase.readOnlyConfig();
            // ORDER BY RANDOM() の並べ替えの一時ファイルも、app.db.tmp のフォルダに置く
            final String tempDir = DBBase.tempDir();
            if (tempDir != null) {
                readConfig.setTempStoreDirectory(tempDir);
            }
            try (Connection connRead = DriverManager.getConnection(DBBase.toReadOnlyUrl(sourceDb),
                    readConfig.toProperties());
                 Connection save = DriverManager.getConnection("jdbc:sqlite:" + tempDbFile.getAbsolutePath(),
                         DBBase.bulkWriteConfig().toProperties())) {
                this.connSave = save;
                try (Statement st = save.createStatement()) {
                    st.execute(CREATE_SEARCH_TABLE_SQL);
                }
                save.setAutoCommit(false);
                final Set<Key> done = loadDoneKeys(save);
                System.out.println("保存済みの局面: " + String.format(Locale.JAPANESE, "%,d", done.size()));
                //
                try (PreparedStatement ps = save.prepareStatement(INSERT_SEARCH_SQL);
                     Statement stRead = connRead.createStatement(
                             ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                    this.psSave = ps;
                    long total;
                    try (ResultSet rs = stRead.executeQuery(COUNT_TABLE + ";")) {
                        total = rs.next() ? rs.getLong("total_count") : 0;
                    }
                    final long target = Math.max(0, total - done.size());
                    setCountMax((limit <= 0) ? target : Math.clamp(limit - done.size(), 0, target));
                    searchAll(stRead, tenso, done);
                    synchronized (this) {
                        ps.executeBatch();
                        save.commit();
                    }
                }
            }
        }
        System.out.println(getTime(System.currentTimeMillis()) + "search end saved="
                + String.format(Locale.JAPANESE, "%,d", savedCount.get())
                + " fail=" + String.format(Locale.JAPANESE, "%,d", failCount.get())
                + " save=" + searchDb + statistics());
        if (workerError != null) {
            throw new IllegalStateException("探索中に例外が起きました", workerError);
        }
        commitTempDb(tempDbFile, searchDbFile);  // 最後まで終わったので本来の名前にする
    }

    /** 保存済みの局面のキーを読み込む
     * @param save 保存先のコネクション
     * @return 保存済みの局面のキー
     * @throws SQLException SQL の例外
     */
    private static Set<Key> loadDoneKeys(Connection save) throws SQLException {
        Set<Key> done = new HashSet<>();
        try (Statement st = save.createStatement();
             ResultSet rs = st.executeQuery(SELECT_SEARCH_KEY_SQL)) {
            while (rs.next()) {
                done.add(new Key(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)));
            }
        }
        return done;
    }

    /** 局面を読み出し、スレッドで探索して保存する
     * @param stRead 元の DB のステートメント
     * @param tenso 評価関数
     * @param done 保存済みの局面のキー
     * @throws SQLException SQL の例外
     * @throws InterruptedException 割り込まれた場合
     */
    private void searchAll(Statement stRead, TensoInterface tenso, Set<Key> done)
            throws SQLException, InterruptedException {
        final ThreadLocal<EngineExplorerMinMax> engines =
                ThreadLocal.withInitial(() -> createEngine(tenso, depth, son, factory));
        final Semaphore inFlight = new Semaphore(threads * 4);  // 読み出しすぎないようにする
        long submitted = 0;
        // try-with-resources にして、割り込まれた場合も close() でワーカーを止めて終了を待つ
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            System.out.println(
                    getTime(System.currentTimeMillis()) + "局面の読み出し (ORDER BY RANDOM) start");
            try (ResultSet rs = stRead.executeQuery(SELECT_TARGET_SQL)) {
                boolean first = true;
                while (rs.next() && (workerError == null)) {
                    if ((0 < limit) && (limit <= submitted + done.size())) {  // 保存済みも含めて数える
                        break;
                    }
                    final Key key = new Key(rs.getLong("key1"), rs.getLong("key2"),
                            rs.getLong("key3"), rs.getLong("key4"));
                    if (first) {
                        first = false;
                        System.out.println(getTime(System.currentTimeMillis()) + "局面の読み出し 1 件目");
                    }
                    if (done.contains(key)) {
                        continue;  // 保存済み
                    }
                    final int turn = (int) rs.getLong("turn");
                    submitted++;
                    inFlight.acquire();
                    pool.execute(() -> {
                        try {
                            final Table table = new TableKey(
                                    new long[] {key.key1(), key.key2(), key.key3(), key.key4()}).createTable();
                            final Float rate = searchOne(engines.get(), table, turn);
                            if (rate == null) {
                                failCount.incrementAndGet();
                            } else {
                                save(key, rate);
                            }
                        } catch (Throwable e) {
                            if (workerError == null) {
                                workerError = e;
                            }
                        } finally {
                            doneCount.incrementAndGet();
                            inFlight.release();
                        }
                    });
                    printProgress();
                }
            } finally {
                // 途中経過を表示しながら終了を待つ (close() だけだと何も表示せずに待つため)
                pool.shutdown();
                while (!pool.awaitTermination(1, TimeUnit.MINUTES)) {
                    printProgress();
                }
            }
        }   // ここで close()。上で終了済みなのですぐ戻る
    }

    /** 途中経過を表示する (1 件も終わっていないと printTimer() が 0 で割るので表示しない)
     * @throws SQLException SQL の例外
     */
    private void printProgress() throws SQLException {
        final long now = doneCount.get();
        if (0 < now) {
            printTimer(now, null, null, null,
                    "search saved=" + savedCount.get() + " fail=" + failCount.get() + statistics());
        }
    }

    /** 探索値を保存する (一定件数ごとに commit する)
     * @param key 局面のキー
     * @param rate 手番側の勝率
     * @throws SQLException SQL の例外
     */
    private synchronized void save(Key key, float rate) throws SQLException {
        psSave.setLong(1, key.key1());
        psSave.setLong(2, key.key2());
        psSave.setLong(3, key.key3());
        psSave.setLong(4, key.key4());
        psSave.setDouble(5, rate);
        psSave.setInt(6, depth);
        psSave.addBatch();
        savedCount.incrementAndGet();
        if (COMMIT_INTERVAL <= ++notCommitted) {
            notCommitted = 0;
            psSave.executeBatch();
            connSave.commit();
        }
    }
}
