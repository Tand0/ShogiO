package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import org.sqlite.SQLiteConfig;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.StreamSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;


/** 棋譜を参照してDBを作る
 */
public class A001DBCreate extends MyTimer {

    /** カウントの現在地 */
    private long fileCountSum = 0;

    /** コンストラクタ
     */
    public A001DBCreate() {
    }

    /**
     * メイン処理
     * @param ignoredArg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws SQLException,IOException {
        A001DBCreate db = new A001DBCreate();
        db.run();
    }

    /** ログフォルダにあるファイルを読み込んでDBに押し込む
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public void run() throws SQLException, IOException {
        System.out.println("run start!");
        //
        String targetDb = MyPropertiesAccess.getString(PropertyDefine.APP_DB_ALL);
        String folder = Paths.get(targetDb).getParent().toString();
        int rate = MyPropertiesAccess.getInt(PropertyDefine.APP_RATE_MIN);
        //
        Map<String, String> map = MyPropertiesAccess.getMap(PropertyDefine.APP_LOAD_TARGET);
        List<String> list = selectTargets(map.values());

        for (String targetZip : list) {
            String targetZipDB = getTargetZipDB(folder,targetZip);
            final File zipDb = new File(targetZipDB);
            if (isUpToDate(zipDb, List.of(new File(targetZip)))) {
                System.out.println("skipping f=" + targetZipDB);
                continue;
            }
            if (zipDb.exists()) {
                // 棋譜の zip や 7z が DB より新しい (棋譜を足して書き出し直した): DB を消して作り直す
                System.out.println("re-creating (source is newer) f=" + targetZipDB);
                deleteOldDb(zipDb);
            }
            // 作りかけの名前で書き、最後まで終わってから本来の名前に変える
            // (途中で止まっても本来の名前のファイルが残らないので、次の実行で作り直される)
            final File tempDb = tempDbOf(new File(targetZipDB));
            deleteTempDb(tempDb);
            //
            String url = "jdbc:sqlite:" + tempDb.getAbsolutePath();
            try (Connection conn = DriverManager.getConnection(url,
                    DBBase.bulkWriteConfig().toProperties())) {
                conn.setAutoCommit(false);
                //
                try (Statement stmt = conn.createStatement()) {
                    // テーブルがなければ生成する
                    this.createSQL(stmt);
                    // [高速化] 棋譜を読む間は索引の無い作業用の表に追記だけをして、最後に主キーの順に並べて書き込む。
                    // ばらばらの順のキーで主キーの B-tree に書き込むと、commit がとても遅い (時間の 8 割以上)
                    DBBase.createStageTables(stmt);
                    stmt.execute(CREATE_PAIR_STAGE_SQL);
                }
                try (PreparedStatement ps1 = conn.prepareStatement(PAIR_STAGE_INSERT_SQL);
                     PreparedStatement ps2 = conn.prepareStatement(DBBase.STAGE_TURN_INSERT_SQL)) {
                    runTarget(targetZip, conn, ps1, ps2, rate);
                    // 最後に溜まっている分も書き込む (executeBatch しないで閉じると捨てられる)
                    commit(conn, ps1, ps2);
                }
                mergePairs(conn);
                DBBase.writeSorted(conn, this);
            }
            commitTempDb(tempDb, new File(targetZipDB));
        }
        //
        // データベース同士を結合する
        this.attachDatabase(targetDb, list, folder);
    }

    /**
     * zip からファイル名を得る
     * @param folder db フォルダ
     * @param targetZip zip ファイル名
     * @return db ファイル名
     */
    private String getTargetZipDB(String folder, String targetZip) {
        Path path = Paths.get(targetZip);
        String filename = path.getFileName().toString();
        int dotIndex = filename.lastIndexOf('.');
        String name = filename.substring(0, dotIndex);
        return folder + "/" + name + ".db";
    }

    /**
     * 読み込む棋譜のファイルを選ぶ (設定の app.load.target.* の値)。
     * 空・none などの値と、まだ無いファイル (C000All で後から作る自己対局の棋譜など) は、知らせるだけで飛ばす (エラーにしない)
     * @param targets 設定の値
     * @return 読み込むファイル (設定の順)
     */
    static List<String> selectTargets(java.util.Collection<String> targets) {
        return targets.stream()
                .map(String::trim)
                .filter(targetZip -> {
                    if (checkSkipString(targetZip)) {
                        System.out.println("skipping f=" + targetZip);
                        return false;
                    }
                    if (!new File(MyPropertiesAccess.toLocalPath(targetZip)).exists()) {
                        System.out.println("not found (skip) f=" + targetZip);
                        return false;
                    }
                    return true;
                })
                .toList();
    }

    private static boolean checkSkipString(String targetDir) {
        String checkString = targetDir.toLowerCase(Locale.JAPANESE);
        //
        return checkString.isEmpty()
                || checkString.equals("null")
                || checkString.equals("false")
                || checkString.equals("none")
                || checkString.equals("nil");
    }

    /**
     * ログフォルダにあるファイルを読み込んでDBに押し込む(フォルダ別)
     * @param targetZipFile 対象フォルダ
     * @param conn データベースのコネクション
     * @param ps1 データベースのセッション
     * @param ps2 データベースのセッション
     * @param rate 0:レートは考慮しない、1以上:レート以下は無視する
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public void runTarget(
            String targetZipFile, Connection conn,
            PreparedStatement ps1, PreparedStatement ps2,
            int rate)
            throws SQLException, IOException {
        System.out.println("targetZipFile=" + targetZipFile);
        if (checkSkipString(targetZipFile)) {
            return;
        }
        String extension = TableDefine.getExtension(targetZipFile);
        if ("zip".equals(extension)) {
            runTargetZip(targetZipFile, conn, ps1, ps2, rate);
        } else if ("7z".equals(extension)) {
            runTarget7Z(targetZipFile, conn, ps1, ps2, rate);
        } else {
            throw new IOException("Unsupported extension ex=" + extension);
        }
    }

    /**
     * ログフォルダにあるファイルを読み込んでDBに押し込む(フォルダ別)
     * @param targetZipFile 対象フォルダ
     * @param conn データベースのコネクション
     * @param ps1 データベースのセッション
     * @param ps2 データベースのセッション
     * @param rate 0:レートは考慮しない、1以上:レート以下は無視する
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public void runTargetZip(
            String targetZipFile, Connection conn,
            PreparedStatement ps1,
            PreparedStatement ps2,
            int rate)
            throws SQLException, IOException {
        //
        File file = new File(targetZipFile);
        boolean learn = true; // 学習フラグを立てる
        try (ZipFile zipFile = new ZipFile(file)) {
            // ディレクトリも含めた総エントリ数
            super.setCountMax(zipFile.size()); // カウント設定
            fileCountSum = 0;
            //
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                fileCountSum++; // カウントアップ
                //
                // ディレクトリ（フォルダ）はスキップする
                if (entry.isDirectory()) {
                    continue;
                }
                String fileName = entry.getName();
                try (InputStream is = zipFile.getInputStream(entry)) {
                    //
                    // 学習のメイン部分
                    this.runFile(fileName, is, learn, conn, ps1, ps2, rate);
                }
            }
        }
    }

    /**
     * ログフォルダにあるファイルを読み込んでDBに押し込む(フォルダ別)
     * @param target7zFile 対象フォルダ
     * @param conn データベースのコネクション
     * @param ps1 データベースのセッション
     * @param ps2 データベースのセッション
     * @param rate 0:レートは考慮しない、1以上:レート以下は無視する
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public void runTarget7Z(
            String target7zFile, Connection conn,
            PreparedStatement ps1,
            PreparedStatement ps2,
            int rate)
            throws SQLException, IOException {
        //
        boolean learn = true; // 学習フラグを立てる
        File file = new File(target7zFile);
        try (SevenZFile sevenZFile = new SevenZFile.Builder().setFile(file)
                .get()) {
            long fileCount = StreamSupport.stream(sevenZFile.getEntries().spliterator(), false)
                    .count();
            super.setCountMax(fileCount); // カウント設定
            fileCountSum = 0;
            //
            SevenZArchiveEntry entry;
            while ((entry = sevenZFile.getNextEntry()) != null) {
                fileCountSum++; // カウントアップ
                if (entry.isDirectory()) continue;
                //
                ByteArrayOutputStream bStream = new ByteArrayOutputStream();
                byte[] tmp = new byte[8192];
                int n;
                while ((n = sevenZFile.read(tmp)) > 0) {
                    bStream.write(tmp, 0, n);
                }
                try (InputStream is = new ByteArrayInputStream(bStream.toByteArray())) {
                    // 学習のメイン部分
                    this.runFile(entry.getName(), is, learn, conn, ps1, ps2, rate);
                }
            }
        }
    }


    /** add batch のカウンターの最大値 */
    private static final int addBatchCounterMax = 300000;

    /** add batch のカウンター */
    private int addBatchCounter = 0;

    /** 作業用の表 (PAIR_STAGE_INSERT_SQL) の、対戦者の列の番号 (1 から) */
    static final int PAIR_COLUMN = 7;

    /** 対戦者付きの作業用の表を作る SQL (mytable の列の後ろに、対戦者の印を付ける) */
    static final String CREATE_PAIR_STAGE_SQL = "CREATE TEMP TABLE pair_stage (key1 INTEGER, key2 INTEGER,"
            + " key3 INTEGER, key4 INTEGER, win INTEGER, los INTEGER, pair INTEGER);";

    /** 対戦者付きの作業用の表に追記する SQL */
    static final String PAIR_STAGE_INSERT_SQL = "INSERT INTO temp.pair_stage VALUES (?, ?, ?, ?, ?, ?, ?);";

    /** 同じ対戦者の同じ局面を、勝率を保ったまま 1 局分にまとめて、mytable の作業用の表に入れる SQL。
     * 同じ 2 つのソフトが同じ将棋を何百回も指した棋譜があり、そのまま足すと、1 局の結果を何百局分の証拠として数えてしまう。
     * <ul>
     * <li>値は、勝敗が付いた局 (win か los が 1 より大きい行) の平均にする (90 勝 10 敗なら 9 と 2)。小さくても 1 にする</li>
     * <li>勝敗が付いた局が無ければ、小さい方 (0 があれば 0) を残す</li>
     * <li>平均が 1 で、0 の行 (詰みで勝敗が確定) があれば 0 にする (INSERT_SQL で足した場合と同じ扱い)</li>
     * </ul>
     */
    static final String MERGE_PAIR_SQL = "INSERT INTO temp.mytable_stage SELECT key1, key2, key3, key4, "
            + mergeColumn("win") + ", " + mergeColumn("los")
            + " FROM temp.pair_stage GROUP BY key1, key2, key3, key4, pair;";

    /** 同じ対戦者の値を 1 局分にまとめる式を作る
     * @param name 列の名前 (win か los)
     * @return SQL の式
     */
    private static String mergeColumn(String name) {
        final String average = "ROUND(AVG(CASE WHEN 1 < MAX(win, los) THEN " + name + " END))";
        return "CAST(CASE WHEN COALESCE(" + average + ", 1) <= 1 THEN MIN(MIN(" + name + "), 1) ELSE " + average
                + " END AS INTEGER)";
    }

    /** 対戦者の印。棋譜の名前 (wdoor+floodgate-300-10F+先手+後手+日時.csa) の、先手と後手の名前から決める。
     * 先後が逆の対局は、別の対戦者として扱う。名前の形が違う棋譜 (自己対局など) は、1 局ずつ別の対戦者にして、まとめない
     * @param fileName 棋譜の名前
     * @return 印
     */
    static long pairOf(String fileName) {
        final String[] names = fileName.substring(fileName.lastIndexOf('/') + 1).split("\\+");
        final String text = (names.length == 5) ? names[2] + "+" + names[3] : fileName;
        long h = 0xcbf29ce484222325L;  // FNV-1a (String.hashCode() は 32 ビットなので、別の対戦者が重なりやすい)
        for (int i = 0; i < text.length(); i++) {
            h = (h ^ text.charAt(i)) * 0x100000001b3L;
        }
        return h;
    }

    /** 棋譜ではない定跡の、行ごとの印 */
    private long bookRow = 0;

    /**
     * 対戦者付きの作業用の表を、同じ対戦者の同じ局面を 1 局分にまとめて、mytable の作業用の表に移す
     * @param conn 保存先のコネクション
     * @throws SQLException SQL Exception
     */
    void mergePairs(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            System.out.println(getTime(System.currentTimeMillis()) + "同じ対戦者の同じ局面をまとめる");
            final int rows = stmt.executeUpdate(MERGE_PAIR_SQL);
            stmt.execute("DROP TABLE temp.pair_stage;");
            conn.commit();
            System.out.println(getTime(System.currentTimeMillis()) + "まとめ終了 " + rows + " 行");
        }
    }

    /** 指定されたデータの出力
     *
     * @param fileName フォルダ
     * @param stream ファイルのストリーム
     * @param learn true:学習用にデータを読み込む場合 (時間切れ・反則 (STRING_NOT_LEARN) で終わった棋譜は読み込まない。
     *              勝敗が分からない棋譜は引き分けとして読み込む)、
     *              false:データをとにかく吸出したいとき (アプリで棋譜を開く場合)
     * @param conn コネクション
     * @param ps1 学習情報
     * @param ps2 学習情報
     * @param rate レート
     * @throws IOException 例外
     * @throws SQLException SQL例外
     */
    public void runFile(
            String fileName, InputStream stream, boolean learn, Connection conn,
            PreparedStatement ps1,
            PreparedStatement ps2,
            int rate)
            throws IOException,SQLException {
        //
        // ロードする
        final List<DatabaseTable> evalList = new ArrayList<>();
        final boolean isCsa = TableDefine.runFile(fileName, stream, evalList, learn, rate);
        if (evalList.isEmpty()) {
            return; // 空なら処理しない
        }
        //
        // 学習する
        final long max = isCsa ? evalList.size() : 1;
        long turn = -1;
        final boolean usePair = ps1.getParameterMetaData().getParameterCount() == PAIR_COLUMN;
        // 棋譜ではない定跡は、1 行ずつ別の対戦者として扱い、まとめない
        final long pair = isCsa ? pairOf(fileName) : 0;
        for (DatabaseTable eval : evalList) {
            turn = isCsa ? turn + 1: 0;
            //
            // テーブル更新
            final long[] key = (new TableKey(eval.table)).getKey();
            ps1.setLong(1, key[0]);
            ps1.setLong(2, key[1]);
            ps1.setLong(3, key[2]);
            ps1.setLong(4, key[3]);
            ps1.setLong(5, eval.win);
            ps1.setLong(6, eval.los);
            if (usePair) {
                ps1.setLong(PAIR_COLUMN, isCsa ? pair : bookRow++);
            }
            ps1.addBatch();
            //
            ps2.setLong(1, key[0]);
            ps2.setLong(2, key[1]);
            ps2.setLong(3, key[2]);
            ps2.setLong(4, key[3]);
            ps2.setLong(5, turn);
            ps2.setLong(6, max);
            ps2.addBatch();
            addBatchCounter++;
            if (addBatchCounterMax < addBatchCounter) {
                commit(conn, ps1, ps2); // ある程度いったらコミットする
                addBatchCounter = 0;
            }
        }
        //
        // 途中経過をx分おきに表示する
        printTimer(fileCountSum, conn, ps1, ps2, fileName);
    }

    /**
     * データベース同士を結合する
     * @param targetDb DB名
     * @param list 結合するデータベースのリスト
     * @param folder 配置するフォルダ
     * @throws SQLException 発生する例外
     * @throws IOException 作りかけの DB を消せない、または名前を変えられないとき
     */
    public void attachDatabase(
            String targetDb, List<String> list, String folder)
            throws SQLException, IOException {
        File dbFile = new File(targetDb);
        final List<File> sources = list.stream().map(z -> new File(getTargetZipDB(folder, z))).toList();
        if (isUpToDate(dbFile, sources)) {
            System.out.println("skipping f=" + dbFile.getAbsolutePath());
            return;
        }
        if (dbFile.exists()) {
            // 結合する元の DB を作り直した: 結合した DB も作り直す
            System.out.println("re-creating (a source db is newer) f=" + dbFile.getAbsolutePath());
            deleteOldDb(dbFile);
        }
        System.out.println("creating f=" + targetDb);
        // SQLを開いていく
        // 作りかけの名前で書き、最後まで終わってから本来の名前に変える
        final File tempDb = tempDbOf(dbFile);
        deleteTempDb(tempDb);
        System.out.println(dbFile.getAbsoluteFile());
        for (File source : sources) {
            System.out.println("merge f=" + source);
        }
        String url = "jdbc:sqlite:" + tempDb.getAbsolutePath();
        // [高速化] 年ごとの DB はどれも主キーの順に並んでいるので、前から一度だけ読んでまとめ (k-way マージ)、
        // キーの順に追記する。SQL で 1 つずつ結合すると、DB ごとに並べ替え、主キーの B-tree のあちこちを読み書きして遅い。
        // 作りかけの名前 (.tmp) に書き、失敗したら最初から作り直すので、ジャーナルは要らない
        // (WAL だと、書いたページを WAL と本体に 2 回書く)
        final SQLiteConfig config = DBBase.bulkWriteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.OFF);
        try (Connection conn = DriverManager.getConnection(url, config.toProperties())) {
            conn.setAutoCommit(false);
            try (Statement stmt = conn.createStatement()) {
                this.createSQL(stmt);
            }
            conn.commit();
            final long[] rows = SortedDbMerge.merge(conn, sources, this);
            System.out.println("merged mytable=" + rows[0] + " turntable=" + rows[1]);
        }
        commitTempDb(tempDb, dbFile);
    }
}
