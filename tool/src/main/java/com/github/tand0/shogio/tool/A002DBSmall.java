package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.TableKey;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** smallテーブルを作る */
public class A002DBSmall extends DBBase {

    /** コンストラクタ
     */
    public A002DBSmall() {
    }

    /**
     * メイン処理
     * @param ignoredArg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws SQLException, IOException {
        A002DBSmall db = new A002DBSmall();
        int border = MyPropertiesAccess.getInt(PropertyDefine.APP_BORDER);
        int maxTurn = MyPropertiesAccess.getInt(PropertyDefine.APP_DB_SMALL_MAX_TURN);
        //
        // 定跡として学習させる
        String where = createWhere(border, maxTurn);
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_ALL});
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_SMALL);
        db.run();
        //
        // zipとして保存する
        createZip(PropertyDefine.APP_DB_SMALL);
    }

    /** 定跡に入れる局面の条件を作る
     * <ul>
     * <li>勝ちと負けの値の合計が border より大きい (たくさん指された) 局面</li>
     * <li>手数 (turntable の turn。初期局面が 0) が maxTurn 以下の局面。
     *     中盤の深いところまで定跡で指すと、強いソフトが勝ち切った筋に入っても
     *     探索で勝ち切れずに負けるので、序盤だけにする。
     *     棋譜ではない定跡ファイル (turn = 0) の局面は残る</li>
     * </ul>
     * @param border 値の合計の下限
     * @param maxTurn 手数の上限
     * @return WHERE 句
     */
    static String createWhere(int border, int maxTurn) {
        return " WHERE (" + border + " < (win + los)) AND (t.turn <= " + maxTurn + ")";
    }

    /** zipファイルを生成する
     * zip が DB より新しければ飛ばす (DB を作り直したときは zip も作り直す)。
     * zip は作りかけの名前で書き、最後まで終わってから本来の名前に変える。
     *
     * @param target プロパティ情報
     * @throws IOException 例外
     */
    public static void createZip(String target) throws IOException {
        String saveDb = MyPropertiesAccess.getString(target);
        File sourceFile = new File(saveDb);
        if (! sourceFile.exists()) {
            throw new IOException("File not found! f=" + sourceFile);
        }
        String absolutePath = sourceFile.getAbsolutePath();
        int dotIndex = absolutePath.lastIndexOf(".");
        String basePath = (dotIndex == -1) ? absolutePath : absolutePath.substring(0, dotIndex);
        File zipFile = new File(basePath + ".zip");
        if (zipFile.exists() && sourceFile.lastModified() <= zipFile.lastModified()) {
            System.out.println("skip zip=" + zipFile);
            return;
        }
        System.out.println("create zip=" + zipFile);
        //
        final File tempZip = tempDbOf(zipFile);
        deleteTempDb(tempZip);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tempZip));
             FileInputStream fis = new FileInputStream(sourceFile)) {

            // ZIP内のファイル名（エントリ）を設定
            ZipEntry zipEntry = new ZipEntry(sourceFile.getName());
            zos.putNextEntry(zipEntry);

            // データの書き込み
            byte[] buffer = new byte[1 << 16];  // 64 KB 読む
            int length;
            while ((length = fis.read(buffer)) >= 0) {
                zos.write(buffer, 0, length);
            }
            zos.closeEntry();
        }
        commitTempDb(tempZip, zipFile);
    }

    @Override
    public void createSaveData(
            MainDatabase base,
            PreparedStatement ps1,
            PreparedStatement ps2,
            TableKey tableKey,
            long win, long los,
            long turn, long max) throws SQLException {
        //
        // ps2をセーブするとデータ容量が大きくなるので保存しない
        long[] key = tableKey.getKey();
        ps1.setLong(1, key[0]);
        ps1.setLong(2, key[1]);
        ps1.setLong(3, key[2]);
        ps1.setLong(4, key[3]);
        ps1.setLong(5, win);
        ps1.setLong(6, los);
        ps1.addBatch();
    }
}
