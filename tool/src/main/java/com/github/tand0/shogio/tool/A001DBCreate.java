package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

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
                }
                try (PreparedStatement ps1 = conn.prepareStatement(DBBase.STAGE_INSERT_SQL);
                     PreparedStatement ps2 = conn.prepareStatement(DBBase.STAGE_TURN_INSERT_SQL)) {
                    runTarget(targetZip, conn, ps1, ps2, rate);
                    // 最後に溜まっている分も書き込む (executeBatch しないで閉じると捨てられる)
                    commit(conn, ps1, ps2);
                }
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
     * skip 対象なら trueを返す
     * @param targetDir フォルダ名情報
     * @return true: skip対象、 false: skipしない
     */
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
        String url = "jdbc:sqlite:" + tempDb.getAbsolutePath();
        // 並べ替えの作業データは数 GB になるので、メモリではなく一時ファイルに置く (bulkWriteConfig の既定)
        try (Connection conn = DriverManager.getConnection(url,
                DBBase.bulkWriteConfig().toProperties())) {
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
