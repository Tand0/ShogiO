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
     * @param arg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] arg) throws SQLException,IOException {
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
        List<String> list = map.values().stream()
                .map(String::trim)
                .filter(targetZip ->{
                    if (checkSkipString(targetZip)) {
                        System.out.println("skipping f=" + targetZip);
                        return false;
                    }
                    return true;
                })
                .toList();

        for (String targetZip : list) {
            String targetZipDB = getTargetZipDB(folder,targetZip);
            if ((new File(targetZipDB)).exists()) {
                System.out.println("skipping f=" + targetZipDB);
                continue;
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
                }
                try (PreparedStatement ps1 = conn.prepareStatement(INSERT_SQL);
                     PreparedStatement ps2 = conn.prepareStatement(INSERT_TURN_SQL)) {
                    runTarget(targetZip, conn, ps1, ps2, rate);
                }
                conn.commit();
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
     * skip 対象なら trueを返す
     * @param targetDir フォルダ名情報
     * @return true: skip対象、 false: skipしない
     */
    private boolean checkSkipString(String targetDir) {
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
        if (dbFile.exists()) {
            System.out.println("skipping f=" + dbFile.getAbsolutePath());
            return;
        }
        System.out.println("creating f=" + targetDb);
        // SQLを開いていく
        // 作りかけの名前で書き、最後まで終わってから本来の名前に変える
        final File tempDb = tempDbOf(dbFile);
        deleteTempDb(tempDb);
        System.out.println(dbFile.getAbsoluteFile());
        String url = "jdbc:sqlite:" + tempDb.getAbsolutePath();
        SQLiteConfig config = new SQLiteConfig();
        // WAL モードにする // ディスクへの書き込みを高速化
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        // OSのディスク書き込み完了を待たずに、次の処理へ進む
        config.setSynchronous(SQLiteConfig.SynchronousMode.OFF);
        // 一時的な作業データを、ディスクではなくメモリ（RAM）上で処理する
        config.setTempStore(SQLiteConfig.TempStore.MEMORY);
        try (Connection conn = DriverManager.getConnection(url,
                config.toProperties())) {
            conn.setAutoCommit(false);
            try (Statement stmt = conn.createStatement()) {
                this.createSQL(stmt);
                super.setCountMax(list.size()); // カウント設定
                fileCountSum = 0;
                for (String targetZip : list) {
                    fileCountSum++;
                    String targetZipDB = getTargetZipDB(folder,targetZip);
                    System.out.println("attach f=" + targetZipDB);
                    // テーブルがなければ生成する
                    // 統合元 DB を attach
                    stmt.executeUpdate("ATTACH DATABASE '" + targetZipDB + "' AS a");
                    // myTable を集約
                    stmt.executeUpdate(ATTACH_DATABASE);
                    // turnTable を集約
                    stmt.executeUpdate(ATTACH_TURN_DATABASE);
                    // 1回ごとにコミットする
                    conn.commit();
                    // detach
                    stmt.executeUpdate("DETACH DATABASE a");
                    //
                    printTimer(fileCountSum, null, null, null, targetZip);
                }
            }
            // 念押しで終了コミットを打つ
            conn.commit();
        }
        commitTempDb(tempDb, dbFile);
    }
}
