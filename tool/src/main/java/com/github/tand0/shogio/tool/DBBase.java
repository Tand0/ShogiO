package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.TableKey;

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
import java.util.List;

/** DB生成の基底クラス */
public abstract class DBBase extends MyTimer {
    /** 標的とする SQL 文 */
    private String selectSql;

    /** 標的とする count sql 文 */
    private String countSql;

    /** 読み込み先DB名 */
    private String[] loadDB;

    /** 保存先DB名 */
    private String saveDB;

    /** 実際に書き込む DB 名 (作りかけの名前。run() の中で決まる) */
    private String writeDB;

    /** コンストラクタ
     */
    public DBBase() {
    }

    /** 保存先の取得
     * @return 保存先
     */
    final public String getSaveDb() {
        return this.saveDB;
    }

    /** 保存するDB名の設定
     *
     * @param saveDB 保存するDB名
     */
    final protected void setSaveDB(String saveDB) {
        this.saveDB = saveDB;
    }

    /** SQLをselect する文の取得
     *
     * @return  SQLをselect する文
     */
    final public String getSelectSql() {
        return this.selectSql;
    }

    /** SQLを count する文の取得
     *
     * @return  SQLを count する文
     */
    final public String getCountSql() {
        return countSql;
    }


    /** 標的とする count SQL 文の設定
     *
     * @param countSql 標的とする count SQL 文
     */
    final protected void setCountSql(String countSql) {
        this.countSql = countSql;
    }

    /** 標的とする SQL 文の設定
     *
     * @param selectSql 標的とする SQL 文
     */
    final protected void setSelectSql(String selectSql) {
        this.selectSql = selectSql;
    }

    /** 読み込みするDB名の設定
     *
     * @param loadDB ロードするDB名
     */
    final protected void setLoadDB(String[] loadDB) {
        this.loadDB = loadDB;
    }

    /** ターゲット DB の取得
     * @return 保存先
     */
    final public String[] getLoadDb() {
        return this.loadDB;
    }

    /**
     * メイン処理
     * @throws IOException IO Exception
     * @throws SQLException sql exception
     */
    public void run() throws IOException, SQLException {
        String saveDb = MyPropertiesAccess.getString(getSaveDb());
        if (this.fileExists(saveDb)) {
            if (!useTempDb() || isUpToDate(new File(saveDb), loadDbFiles())) {
                System.out.println("skip db=" + saveDb);
                return;
            }
            // 前の工程の DB の方が新しい (棋譜を足して作り直した): 消して作り直す
            System.out.println("re-creating (a load db is newer) db=" + saveDb);
            deleteOldDb(new File(saveDb));
        }
        //
        // 作りかけの名前で書き、最後まで終わってから本来の名前に変える
        // (途中で止まっても本来の名前のファイルが残らないので、次の実行で作り直される)
        final File tempDb = useTempDb() ? tempDbOf(new File(saveDb)) : null;
        if (tempDb != null) {
            deleteTempDb(tempDb);
            this.writeDB = tempDb.getPath();
        } else {
            this.writeDB = saveDb;
        }
        //
        // SQLを開いていく
        for (String targetDBString : getLoadDb()) {
            String targetDB = MyPropertiesAccess.getString(targetDBString);
            System.out.println("run start! load=" + targetDB + " save=" + saveDb);
            //
            SQLiteConfig config = readOnlyConfig();
            // 一時的な作業データを、ディスクではなくメモリ（RAM）上で処理する
            config.setTempStore(SQLiteConfig.TempStore.MEMORY);
            try (Connection connTarget = DriverManager.getConnection(toReadOnlyUrl(targetDB),
                    config.toProperties());
                 Statement stmtTarget = connTarget.createStatement(
                         ResultSet.TYPE_FORWARD_ONLY,
                         ResultSet.CONCUR_READ_ONLY)) {
                //
                // 最大値の取得
                long countMax = getCountMax(stmtTarget);
                //
                runSearch(stmtTarget, countMax);
            } catch (SQLException e) {
                System.out.println("f=" + targetDB);
                throw e;
            }
        }
        if (tempDb != null) {
            commitTempDb(tempDb, new File(saveDb));
        }
    }

    /**
     * 読み込む DB のファイル (前の工程で作った DB)
     * @return ファイルの一覧
     * @throws IOException 設定が読めないとき
     */
    List<File> loadDbFiles() throws IOException {
        final List<File> files = new ArrayList<>();
        for (String name : getLoadDb()) {
            files.add(new File(MyPropertiesAccess.getString(name)));
        }
        return files;
    }

    /**
     * 作りかけの名前で書いてから本来の名前に変えるなら true を返す。
     * 保存先が DB ファイルでないクラス (フォルダに書き出す A006DBWrite など) は false を返すように上書きする。
     * @return true: 作りかけの名前で書く、false: 保存先に直接書く
     */
    protected boolean useTempDb() {
        return true;
    }

    /** 実際に書き込む DB 名を返す (作りかけの名前のことがある)
     * @throws IOException 保存先の設定が読めないとき
     * @return 実際に書き込む DB 名
     */
    protected String getWriteDb() throws IOException {
        return this.writeDB != null ? this.writeDB : MyPropertiesAccess.getString(getSaveDb());
    }

    /**
     * カウント値の取得
     * @param stmtTarget Statement
     * @return カウント値
     * @throws SQLException 例外
     */
    public long getCountMax(Statement stmtTarget) throws SQLException {
        //
        // 最大値の取得
        long countMax;
        System.out.println("count start sql=" + this.getCountSql());
        try (ResultSet rs = stmtTarget.executeQuery(this.getCountSql())) {
            if (rs.next()) {
                countMax = rs.getLong("total_count");
            } else {
                throw new SQLException("rs.next() is false");
            }
        }
        System.out.println("count end count=" + countMax);
        return countMax;
    }

    /**
     * SQLite の一時ファイルを置くフォルダ (設定の app.db.tmp)。フォルダが無ければ作る。
     * @return フォルダの絶対パス (設定ファイルが読めない、または app.db.tmp が無い場合は null)
     * @throws java.io.UncheckedIOException フォルダを作れない場合
     */
    static String tempDir() {
        final String value;
        try {
            value = MyPropertiesAccess.getString(PropertyDefine.APP_DB_TMP);
        } catch (IOException e) {
            return null; // 設定ファイルが無い (テストなど)
        }
        // getString は、キーが無いとキーの名前をそのまま返す
        if ((value == null) || value.equals(PropertyDefine.APP_DB_TMP)) {
            return null;
        }
        return tempDirOf(value);
    }

    /**
     * SQLite の一時ファイルを置くフォルダを、設定の値から作る (フォルダが無ければ作る)。
     * @param value 設定の値 (Windows のパスでも良い。空なら null を返す)
     * @return フォルダの絶対パス (値が空なら null)
     * @throws java.io.UncheckedIOException フォルダを作れない場合
     */
    static String tempDirOf(String value) {
        if ((value == null) || value.isBlank()) {
            return null;
        }
        final java.nio.file.Path dir = java.nio.file.Paths.get(MyPropertiesAccess.toLocalPath(value.trim()));
        try {
            java.nio.file.Files.createDirectories(dir);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("app.db.tmp のフォルダを作れません: " + dir, e);
        }
        return dir.toAbsolutePath().toString();
    }

    /**
     * 読み取り専用の接続の設定 ({@link #toReadOnlyUrl(String)} の URL と一緒に使う)。
     * {@link #toReadOnlyUri(String)} を ATTACH することもできる
     * @return 設定 (DriverManager.getConnection(url, config.toProperties()) で使う)
     */
    public static SQLiteConfig readOnlyConfig() {
        final SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setOpenMode(org.sqlite.SQLiteOpenMode.OPEN_URI);
        return config;
    }

    /**
     * 読み取り専用の DB の URL を作る ({@link #readOnlyConfig()} の設定で開くこと)。
     * 注意は {@link #toReadOnlyUri(String)} を参照
     * @param path DB のパス
     * @return URL
     */
    public static String toReadOnlyUrl(String path) {
        return "jdbc:sqlite:" + toReadOnlyUri(path);
    }

    /**
     * 読み取り専用の DB の URI (file:...) を作る。ATTACH DATABASE にも使える。
     * immutable=1 にするので、
     * <ul>
     * <li>WAL モードの DB を読んでも、-wal と -shm のファイルを作らない
     *     (immutable=1 が無いと、読み取り専用の接続は、閉じてもこの 2 つを消せずに残す)</li>
     * <li>WSL から Windows のドライブの DB を読むときに、ロックを使わない</li>
     * </ul>
     * そのため、読んでいる間は元の DB を他のプログラムで書き換えないこと。
     * また、-wal に残っている (DB 本体に書き戻していない) データは読まない
     * @param path DB のパス
     * @return URI
     */
    static String toReadOnlyUri(String path) {
        // URI で特別な意味を持つ文字を置き換える (% を最初に置き換える)
        final String file = new java.io.File(path).getAbsolutePath().replace('\\', '/')
                .replace("%", "%25").replace("?", "%3f").replace("#", "%23");
        // Windows の C:/xxx は /C:/xxx にする
        return "file:" + (file.startsWith("/") ? "" : "/") + file + "?immutable=1";
    }

    /** 書き込み用の接続のキャッシュの大きさ (KiB。負の値は KiB 単位の指定) */
    public static final int WRITE_CACHE_KIB = 512 * 1024;

    /**
     * たくさん書き込む DB の接続の設定。
     * ここで作る DB は棋譜から作り直せるので、速さを優先する
     * (書き込みの完了を待たない。途中で PC が落ちると DB が壊れることがある)
     * @return 設定 (DriverManager.getConnection(url, config.toProperties()) で使う)
     */
    public static SQLiteConfig bulkWriteConfig() {
        return bulkWriteConfig(tempDir());
    }

    /**
     * たくさん書き込む DB の接続の設定 (SQLite の一時ファイルを置くフォルダを指定する)。
     * @param tempDir SQLite の一時ファイル (並べ替えや一時表) を置くフォルダ (null なら SQLite の既定の場所)
     * @return 設定 (DriverManager.getConnection(url, config.toProperties()) で使う)
     */
    static SQLiteConfig bulkWriteConfig(String tempDir) {
        SQLiteConfig config = new SQLiteConfig();
        if (tempDir != null) {
            // 一時ファイルを C: や /tmp ではなく、app.db.tmp のフォルダに置く
            config.setTempStoreDirectory(tempDir);
        }
        // WAL モードにする // ディスクへの書き込みを高速化
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        // OSのディスク書き込み完了を待たずに、次の処理へ進む
        config.setSynchronous(SQLiteConfig.SynchronousMode.OFF);
        // 主キーの B-tree をなるべくメモリに置く (ON CONFLICT の更新がランダムな位置に来るため)
        config.setCacheSize(-WRITE_CACHE_KIB);
        return config;
    }

    /** 読み込みの進み具合を数える SQL 関数の名前 */
    public static final String PROGRESS_FUNCTION = "shogio_progress";

    /**
     * select 文に、読み込みの進み具合を数える SQL 関数 (PROGRESS_FUNCTION) を入れる。
     * <p>
     * ORDER BY がある select 文は、SQLite が全行を読んで並べ替えるまで 1 行目を返さないので、
     * その間は Java 側で途中経過を出せない。そこで、WHERE 句に「常に真を返す関数」を入れ、
     * SQLiteで1行を読む毎に呼ばれるようにする (結果は変わらない)。
     * </p>
     * ORDER BY が無い場合 (1 行ずつ返ってくるので printTimer で途中経過が出る) と、
     * WHERE が既にある場合 (入れる場所を間違えないように) は、そのまま返す。
     * @param selectSql select 文 (FROM mytable m で始まる表を読むこと)
     * @return 関数を入れた select 文
     */
    public static String withProgress(String selectSql) {
        final String upper = selectSql.toUpperCase(java.util.Locale.ROOT);
        final int orderBy = upper.lastIndexOf(" ORDER BY ");
        if ((orderBy < 0) || upper.contains(" WHERE ") || !upper.contains(" MYTABLE M")) {
            return selectSql;
        }
        // 列 (m.key1) を引数にして、行ごとに呼ばれるようにする (引数が無いと定数として 1 回しか呼ばれない場合がある)
        return selectSql.substring(0, orderBy) + " WHERE " + PROGRESS_FUNCTION + "(m.key1)"
                + selectSql.substring(orderBy);
    }

    /**
     * SQLite が行を読むたびに呼ばれ、1 分ごとに読んだ行数 (全体に対する割合と残り時間) を表示する SQL 関数。
     * 常に 1 (真) を返すので、select の結果は変わらない。
     */
    public static class QueryProgress extends org.sqlite.Function {
        /** 途中経過の表示 */
        private final MyTimer timer = new MyTimer();
        /** 表示するメッセージ */
        private final String message;
        /** 読んだ行数 */
        private long count = 0;

        /** コンストラクタ
         * @param countMax 全体の行数 (count SQL の値)
         * @param message 表示するメッセージ
         */
        public QueryProgress(long countMax, String message) {
            this.message = message;
            timer.setCountMax(countMax);
        }

        /** @return 読んだ行数 */
        public long getCount() {
            return count;
        }

        @Override
        protected void xFunc() throws SQLException {
            count++;
            timer.printTimer(count, null, null, null, message);
            result(1);
        }
    }

    /**
     * select 文を実行する。ORDER BY がある場合は、並べ替え前の読み込みの途中経過も表示する。
     * 返した ResultSet を閉じたら、endQueryProgress() を呼ぶこと
     * @param stmtTarget 読み込む DB のステートメント
     * @param selectSql select 文
     * @param countMax 全体の行数 (count SQL の値)
     * @return 結果
     * @throws SQLException 実行できなかった場合
     */
    public ResultSet executeQueryWithProgress(Statement stmtTarget, String selectSql, long countMax)
            throws SQLException {
        final String sql = withProgress(selectSql);
        if (sql.equals(selectSql)) {
            return stmtTarget.executeQuery(selectSql);
        }
        final QueryProgress progress = new QueryProgress(countMax, "SQL 読み込み中 (読み終わると並べ替えて書き出しを始めます)");
        org.sqlite.Function.create(stmtTarget.getConnection(), PROGRESS_FUNCTION, progress);
        System.out.println(getTime(System.currentTimeMillis()) + "SQL 読み込み開始 (" + PROGRESS_FUNCTION + " で途中経過を表示)");
        final long start = System.currentTimeMillis();
        final ResultSet rs = stmtTarget.executeQuery(sql);
        System.out.println(getTime(System.currentTimeMillis()) + "SQL 読み込みと並べ替えが終わりました ["
                + getTimeDiff(System.currentTimeMillis() - start) + "] "
                + String.format(java.util.Locale.JAPANESE, "%,d", progress.getCount()) + " 行");
        return rs;
    }

    /**
     * executeQueryWithProgress() で登録した SQL 関数を消す (登録していない場合は何もしない)。
     * sqlite-jdbc の版によっては消えずに残るが、次の登録で上書きされ、接続を閉じれば消えるので問題ない
     * @param stmtTarget 読み込む DB のステートメント
     */
    public void endQueryProgress(Statement stmtTarget) {
        try {
            org.sqlite.Function.destroy(stmtTarget.getConnection(), PROGRESS_FUNCTION);
        } catch (SQLException e) {
            // EMPTY (登録していない場合)
        }
    }

    /** 並べ替え用の作業用の表 (mytable と同じ列。索引は無い) */
    private static final String STAGE_TABLE = "temp.mytable_stage";

    /** 並べ替え用の作業用の表 (turntable と同じ列。索引は無い) */
    private static final String STAGE_TURN_TABLE = "temp.turntable_stage";

    /** 作業用の表 (mytable) に追記する SQL (列の順番は INSERT_SQL と同じ) */
    static final String STAGE_INSERT_SQL = "INSERT INTO " + STAGE_TABLE + " VALUES (?, ?, ?, ?, ?, ?);";

    /** 作業用の表 (turntable) に追記する SQL (列の順番は INSERT_TURN_SQL と同じ) */
    static final String STAGE_TURN_INSERT_SQL = "INSERT INTO " + STAGE_TURN_TABLE + " VALUES (?, ?, ?, ?, ?, ?);";

    /**
     * 主キーの順に並べ替えてから保存先に書き込むなら true を返す。
     * 保存する件数が多く、キーの順番がばらばらになるクラス (A003DBDivide) は true を返すように上書きする。
     * @return true: 作業用の表に入れてから、並べ替えて書き込む、false: 保存先に直接書き込む
     */
    protected boolean useSortedWrite() {
        return false;
    }

    /**
     * 並べ替え用の作業用の表を作る (一時 DB に作るので、接続を閉じると消える)
     * @param stmt 保存先のステートメント
     * @throws SQLException SQL Exception
     */
    static void createStageTables(Statement stmt) throws SQLException {
        stmt.execute("CREATE TEMP TABLE mytable_stage (key1 INTEGER, key2 INTEGER, key3 INTEGER, key4 INTEGER,"
                + " win INTEGER, los INTEGER);");
        stmt.execute("CREATE TEMP TABLE turntable_stage (key1 INTEGER, key2 INTEGER, key3 INTEGER, key4 INTEGER,"
                + " turn INTEGER, max INTEGER);");
    }

    /**
     * 作業用の表の中身を、主キーの順に並べて保存先に書き込む。
     * 同じ局面の加算の仕方は INSERT_SQL、INSERT_TURN_SQL と同じ (結果は直接書き込んだ場合と変わらない)
     * @param conn 保存先のコネクション (自動コミットなし)
     * @throws SQLException SQL Exception
     */
    void writeSorted(Connection conn) throws SQLException {
        writeSorted(conn, this);
    }

    /**
     * 作業用の表の中身を、主キーの順に並べて保存先に書き込む (DBBase を継いでいないクラスからも使う)。
     * 同じ局面の加算の仕方は INSERT_SQL、INSERT_TURN_SQL と同じ (結果は直接書き込んだ場合と変わらない)
     * @param conn 保存先のコネクション (自動コミットなし)
     * @param timer 時刻を表示するタイマー
     * @throws SQLException SQL Exception
     */
    static void writeSorted(Connection conn, MyTimer timer) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            System.out.println(timer.getTime(System.currentTimeMillis()) + "並べ替えて書き込み開始 mytable");
            stmt.executeUpdate(ATTACH_DATABASE.replace("a.mytable", STAGE_TABLE));
            conn.commit();  // WAL が大きくなりすぎないように、表ごとにコミットする
            System.out.println(timer.getTime(System.currentTimeMillis()) + "並べ替えて書き込み開始 turntable");
            stmt.executeUpdate(ATTACH_TURN_DATABASE.replace("a.turntable", STAGE_TURN_TABLE));
            conn.commit();
            System.out.println(timer.getTime(System.currentTimeMillis()) + "並べ替えて書き込み終了");
        }
    }

    /**
     * 表に存在する子供を抽出する
     * @param stmtTarget ターゲットとなる DB
     * @param countMax カウント最大値
     * @throws IOException IO Exception
     * @throws SQLException SQL Exception
     */
    public void runSearch(Statement stmtTarget, long countMax) throws IOException,SQLException {
        String saveDb = getWriteDb();
        try (Connection connSave = DriverManager.getConnection(fToU(saveDb),
                     bulkWriteConfig().toProperties())) {
            //
            // 保存一括用セッションの作成
            connSave.setAutoCommit(false);
            //
            // 処理数
            long countNow = 0;
            final boolean sorted = useSortedWrite();
            try (Statement stmtSave = connSave.createStatement()) {
                //
                //
                super.setCountMax(countMax); // カウント設定
                //
                // テーブルがなければ生成する
                System.out.println("create start f=" + saveDb);
                this.createSQL(stmtSave);
                if (sorted) {
                    createStageTables(stmtSave);
                }
                System.out.println("create end f=" + saveDb);
            }

                        try (PreparedStatement ps1 = connSave.prepareStatement(
                         sorted ? STAGE_INSERT_SQL : INSERT_SQL);
                 PreparedStatement ps2 = connSave.prepareStatement(
                         sorted ? STAGE_TURN_INSERT_SQL : INSERT_TURN_SQL)) {
                //
                // 初めから削ったDBで処理しているので where はいらない
                final String selectSql = getSelectSql();
                System.out.println(selectSql);
                try (ResultSet rs = executeQueryWithProgress(stmtTarget, selectSql, countMax)) {
                    while (rs.next()) {
                        //
                        // カウントアップ
                        countNow++;
                        //
                        long[] key = new long[4];
                        key[0] = rs.getLong("key1");
                        key[1] = rs.getLong("key2");
                        key[2] = rs.getLong("key3");
                        key[3] = rs.getLong("key4");
                        long win = rs.getLong("win");
                        long los = rs.getLong("los");
                        long turn = 0;
                        long max = 1;
                        try {
                            turn = rs.getLong("turn");
                            max = rs.getLong("max");
                        } catch (SQLException e) {
                            // EMPTY
                        }
                        TableKey tableKey = new TableKey(key);
                        //
                        createSaveData(ps1, ps2, tableKey, win, los, turn, max);
                        //
                        printTimer(countNow, connSave, ps1, ps2, getSaveDb());
                    }
                } finally {
                    endQueryProgress(stmtTarget);
                    ps1.executeBatch();
                    ps2.executeBatch();
                }
            } finally {
                connSave.commit();
            }
            if (sorted) {
                writeSorted(connSave);
            }
        }
        //
        System.out.println("run over! sum=" + countMax);
    }

    /**
     * ファイル名からURLに変換する
     * @param fileName ファイル
     * @return url
     */
    public String fToU(String fileName) {
        if (fileName == null) {
            return null;
        }
        return "jdbc:sqlite:" + (new File(fileName)).getAbsolutePath();
    }

    /**
     * INSERT で行追加し、
     * もしも行が既にあるのであれば(= ON CONFLICT ならば)、
     * winとlosの値を「上書」きする
     * @param key キー値
     * @param win 先手勝ち数
     * @param los 後手負け数
     * @param ps1 SQL のセッション
     * @param ps2 SQL のセッション
     * @param turn 先手勝ち数
     * @param max 後手負け数
     * @throws SQLException SQLの例外
     */
    public static void setSQL(long[] key,
                              PreparedStatement ps1, PreparedStatement ps2,
                              long win, long los, long turn, long max)
            throws SQLException {
        setRow(ps1, key, win, los);
        ps1.addBatch();
        setRow(ps2, key, turn, max);
        ps2.addBatch();
    }

    /** 1 行分の値 (キーと 2 つの値) を SQL に渡す。addBatch() は呼び出し側で行う
     * @param ps SQL のセッション
     * @param key キー値
     * @param value1 5 番目の値 (win か turn)
     * @param value2 6 番目の値 (los か max)
     * @throws SQLException SQLの例外
     */
    static void setRow(PreparedStatement ps, long[] key, long value1, long value2) throws SQLException {
        ps.setLong(1, key[0]);
        ps.setLong(2, key[1]);
        ps.setLong(3, key[2]);
        ps.setLong(4, key[3]);
        ps.setLong(5, value1);
        ps.setLong(6, value2);
    }

    /** 元データから何かを作って保存する
     * @param ps1 保存用のデータベース
     * @param ps2 保存用のデータベース
     * @param tableKey テーブルキー
     * @param win 先手勝ち数
     * @param los 先手負け数
     * @param turn 手数
     * @param max 局面最大値
     * @throws SQLException SQL Exception
     */
    public abstract void createSaveData(
            PreparedStatement ps1,
            PreparedStatement ps2,
            TableKey tableKey,
            long win, long los, long turn, long max) throws SQLException;
}
