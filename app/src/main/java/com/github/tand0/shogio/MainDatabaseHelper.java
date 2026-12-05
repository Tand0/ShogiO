package com.github.tand0.shogio;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.engin.SendListener;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * SQLiteOpenHelper を継承してDBアクセスできるようにする
 */
public class MainDatabaseHelper extends SQLiteOpenHelper implements MainDatabase {

    /** バージョンの定義 */
    private static final int DATABASE_VERSION = 21;

    /** ファイルの解凍を別スレッドで実施するためのクラス */
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    /** OK牧場フラグ
     * True: DBはあるので先に進めてよい
     * False: DBはないのでデータ読みに行ったときはエラー
     */
    private volatile boolean okFlag = false;

    /** GUI への通知先 */
    private final SendListener forGui;

    /** コンストラクタ
     * データベースの準備を別スレッドで開始する
     * @param context コンテキスト
     * @param forGui GUI への通知先
     */
    public MainDatabaseHelper(Context context, SendListener forGui) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        // 別スレッドで forGui を使うので、スレッドを開始する前に設定する
        this.forGui = forGui;
        this.getWritableDatabaseWithAssets(context);
    }
    /** バージョンを保存する SharedPreferences の名前 */
    private static final String PREF_NAME = "AppConfig";
    /** バージョンを保存するキー */
    private static final String KEY_VERSION = "version";

    /** データベースを利用可能にする（読み書き用に開く）
     * 内部ストレージに無い場合やバージョンが古い場合は、assets の zip から解凍してコピーする
     * @param context コンテキスト
     */
    @SuppressWarnings("ResultOfMethodCallIgnored")
    private void getWritableDatabaseWithAssets(Context context) {
        // 内部ストレージのデータベースファイルを特定
        final File dbFile = context.getDatabasePath(DATABASE_NAME);
        // バージョンが古いかどうかチェック
        boolean versionFlag = checkVersion(context);
        // アセットマネージャを取得しておく
        AssetManager assetManager = context.getAssets();
        //
        //
        // 重い処理なのでGUIスレッドの外側で実行
        executor.execute(() -> {
            try {
                //
                // 存在しない場合またはバージョンが古いのとき、 assets からコピーを実行
                if ((!dbFile.exists() || versionFlag)) {
                    forGui.send("Copy data base to inner storage");
                    // 親の databases フォルダを強制的に作成
                    File parentDir = dbFile.getParentFile();
                    if (parentDir != null && !parentDir.exists()) {
                        parentDir.mkdirs();
                    }
                    // ストリームコピーを実行
                    copyDatabaseFromAssets(assetManager, dbFile);
                } else {
                    forGui.send("Loading database now ...");
                }
                //
                // コピー完了後（または既存時）、親クラスのメソッドを呼んで安全にDBを開く
                // これにより、必要に応じて onUpgrade() なども正しく動作します
                // SQLiteDatabase db = super.getWritableDatabase();
                // ↑ 直前まで呼ばなくて良いのでは？
                //
                okFlag = true; // OK 牧場は true に変換して読み込みOKにする
                // OK 牧場はカウントより先にやらないと、カウント側がNGと見なされて失敗する
                //
                // いくつあるかカウントする
                forGui.send("Loading database complete!");
                //
            } catch (IOException|InterruptedException|android.database.sqlite.SQLiteException e) {
                dbFile.delete(); // 初期化失敗＝DB壊れているので削除する
                okFlag = false; // 初期処理中に例外が出たら定跡は使わない
                //
                try {
                    forGui.send("DB NG! // please re install");
                    forGui.send(e);
                } catch (InterruptedException ex) {
                    // EMPTY
                }
            }
        });

    }

    /**
     * InputStream と FileOutputStream によるストリームコピー
     * assets の zip を、コピー先ファイルと同じフォルダに解凍する
     * @param assetManager アセットマネージャ
     * @param destFile コピー先のデータベースファイル
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    private void copyDatabaseFromAssets(AssetManager assetManager, File destFile) throws IOException {
        Path destDir = Objects.requireNonNull(destFile.getParentFile()).toPath();
        try (InputStream fis = assetManager.open(DATABASE_ZIP_NAME);
             ZipInputStream zis = new ZipInputStream(fis)) {
            //
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path filePath = destDir.resolve(entry.getName());
                //
                if (entry.isDirectory()) {
                    // ディレクトリの場合は作成
                    Files.createDirectories(filePath);
                } else {
                    // 親ディレクトリが存在しない場合（念のため）作成
                    Files.createDirectories(filePath.getParent());
                    //
                    // ファイルを解凍して書き出し
                    try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(filePath.toFile()))) {
                        byte[] buffer = new byte[1024];
                        int length;
                        while ((length = zis.read(buffer)) > 0) {
                            bos.write(buffer, 0, length);
                        }
                    }
                }
                zis.closeEntry();
            }
        }
    }

    /**
     * バージョンのチェック
     * 過去に設定したバージョンと異なる場合、trueを返す
     * 合わせて、現在のバージョンを保存する
     *
     * @param context コンテキスト
     * @return 保存されていたバージョンが現在のバージョンより古い場合は true
     */
    private boolean checkVersion(Context context) {
        // MODE_PRIVATEで他のアプリからアクセスできないようにする
        SharedPreferences pref = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        //
        // 第2引数はデータが存在しなかった場合のデフォルト値
        int oldVersion = pref.getInt(KEY_VERSION, 0);
        //
        SharedPreferences.Editor editor = pref.edit();
        editor.putInt(KEY_VERSION, MainDatabaseHelper.DATABASE_VERSION);
        //
        // apply()は非同期で保存するため、UIスレッドを止めず推奨される
        editor.apply();
        //
        return oldVersion < MainDatabaseHelper.DATABASE_VERSION;
    }

    /** データベースが初めて作成される時に実行される
     *
     * @param db データベース
     */
    @Override
    public void onCreate(SQLiteDatabase db) {
        // onCreateでDBを消すとassetの内容が飛ぶのでやりません
    }

    /**データベースのバージョンが上がった時に実行される
     *
     * @param db データベース
     * @param oldVersion 古いデータベースのバージョン
     * @param newVersion 新しいデータベースのバージョン
     */
    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // onCreateでDBを消すとassetの内容が飛ぶのでやりません
    }

    /** データ読み込み (Select) のメソッド
     * @param key 主キー (key1～key4)
     * @return 戻り値 (先手勝数, 先手負数)。データが無い場合や準備ができていない場合は null
     */
    @Override
    public long[] getData(long[] key) {
        if (!okFlag) {
            return null; // 正常起動に失敗している
        }
        SQLiteDatabase db;
        // 読み込みモードでデータベースを開く
        try {
            db = this.getReadableDatabase();
        } catch (Exception e) {
            okFlag = false;
            return null; // なんらかの読み込み失敗が出た
        }

        // 取得したいカラムの指定
        String[] projection = {WIN, LOS};
        String selection = KEY1 + " = ? AND " + KEY2 + " = ? AND " + KEY3 + " = ? AND " + KEY4 + " = ?";
        String[] selectionArgs = {
            String.valueOf(key[0]),
            String.valueOf(key[1]),
            String.valueOf(key[2]),
            String.valueOf(key[3])
        };

        long win = 0L;
        long los = 0L;
        boolean hit = false;
        // データの検索 (SELECT * FROM users)
        try (Cursor cursor = db.query(
                TABLE_NAME,   // テーブル名
                projection,                  // 取得するカラム
                selection,                   // WHERE句
                selectionArgs,               // WHERE句の引数
                null,                        // GROUP BY
                null,                        // HAVING
                null)) {                     // ORDER BY

            // データの取り出し
            if (cursor.moveToFirst()) {
                win = cursor.getLong(cursor.getColumnIndexOrThrow(WIN));
                los = cursor.getLong(cursor.getColumnIndexOrThrow(LOS));
                hit = true;
            }
        }
        return hit ? new long[]{win, los} : null;
    }
}
