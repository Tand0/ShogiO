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
     * @param arg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] arg) throws SQLException, IOException {
        A002DBSmall db = new A002DBSmall();
        int border = MyPropertiesAccess.getInt(PropertyDefine.APP_BORDER);
        //
        // 定跡として学習させる
        String where = " WHERE ("  + border + " < (win + los))";
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_ALL});
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_SMALL);
        db.run();
        //
        // zipとして保存する
        createZip(PropertyDefine.APP_DB_SMALL);
    }

    /** zipファイルを生成する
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
        if (zipFile.exists()) {
            System.out.println("skip zip=" + zipFile);
            return;
        }
        System.out.println("create zip=" + zipFile);
        //
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile));
             FileInputStream fis = new FileInputStream(sourceFile)) {

            // ZIP内のファイル名（エントリ）を設定
            ZipEntry zipEntry = new ZipEntry(sourceFile.getName());
            zos.putNextEntry(zipEntry);

            // データの書き込み
            byte[] buffer = new byte[1 << 16];  // 64 KB ずつ読む
            int length;
            while ((length = fis.read(buffer)) >= 0) {
                zos.write(buffer, 0, length);
            }
            zos.closeEntry();
        }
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
