package com.github.tand0.shogio;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.engin.SendListener;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SQLiteOpenHelper を継承してDBアクセスできるようにする
 */
public class MainDatabaseHelper extends SQLiteOpenHelper implements MainDatabase {

    /** バージョンの定義。定跡 (assets の zip) を差し替えたら、必ず 1 つ上げる。
     * 上げないと、アプリを更新した端末で古い定跡のままになる (DatabaseVersionTest で確かめている) */
    static final int DATABASE_VERSION = 25;

    /** ファイルの解凍を別スレッドで実施するためのクラス */
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    /** OK牧場フラグ
     * True: DBはあるので先に進めてよい
     * False: DBはないのでデータ読みに行ったときはエラー
     */
    private volatile boolean okFlag = false;

    /** 閉じたら true (閉じた後に読むと、データベースが開き直されてしまうため) */
    private volatile boolean closed = false;

    /** GUI への通知先 */
    private final SendListener forGui;

    /** 取り出した定跡のバージョンの保存先 */
    private final SharedPreferences pref;

    /** コンストラクタ
     * データベースの準備を別スレッドで開始する
     * @param context コンテキスト
     * @param forGui GUI への通知先
     */
    public MainDatabaseHelper(Context context, SendListener forGui) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        // 別スレッドで forGui を使うので、スレッドを開始する前に設定する
        this.forGui = forGui;
        this.pref = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.executor.execute(() -> prepare(context));
    }
    /** バージョンを保存する SharedPreferences の名前 */
    private static final String PREF_NAME = "AppConfig";
    /** バージョンを保存するキー */
    private static final String KEY_VERSION = "version";

    /** 取り出しを同時に行わないための鍵。アプリを閉じてすぐに開き直すと、前の取り出しが続いていることがある */
    private static final Object INSTALL_LOCK = new Object();

    /** データベースを利用可能にする。
     * 内部ストレージに無い場合やバージョンが古い場合は、assets の zip から取り出す。
     * 重い処理なので GUI スレッドの外側で行う
     * @param context コンテキスト
     */
    private void prepare(Context context) {
        try {
            synchronized (INSTALL_LOCK) {
                final File dbFile = context.getDatabasePath(DATABASE_NAME);
                if (!dbFile.exists() || (pref.getInt(KEY_VERSION, 0) < DATABASE_VERSION)) {
                    forGui.send("Copy data base to inner storage");
                    DatabaseInstaller.install(context.getAssets().open(DATABASE_ZIP_NAME), dbFile);
                    // バージョンは、取り出し終わってから保存する。
                    // 先に保存すると、途中で止まったときに、次からも壊れたデータベースを使ってしまう
                    pref.edit().putInt(KEY_VERSION, DATABASE_VERSION).apply();
                } else {
                    forGui.send("Loading database now ...");
                }
            }
            okFlag = true;
            forGui.send("Loading database complete!");
        } catch (IOException | RuntimeException e) {
            // 定跡は使わない。バージョンを保存していないので、次に起動したときに、もう一度取り出す
            notifyError(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** データベースを使えないことを GUI に知らせる
     * @param e 原因
     */
    private void notifyError(Exception e) {
        try {
            forGui.send("DB NG! // please restart");
            forGui.send(e);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** データベースを閉じ、準備用のスレッドも終わらせる。この後は getData() は null を返す */
    @Override
    public synchronized void close() {
        closed = true;
        executor.shutdown();  // 終わらせないと、アプリを開くたびにスレッドが 1 つずつ残る
        super.close();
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
     * 読んでいる途中で閉じられないように、close() と同じロックを使う
     * @return 戻り値 (先手勝数, 先手負数)。データが無い場合、準備ができていない場合、閉じた後は null
     */
    @Override
    public synchronized long[] getData(long[] key) {
        if (!okFlag || closed) {
            return null; // 正常起動に失敗している
        }
        SQLiteDatabase db;
        // 読み込みモードでデータベースを開く
        try {
            db = this.getReadableDatabase();
        } catch (RuntimeException e) {
            return fail(e); // なんらかの読み込み失敗が出た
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
        } catch (RuntimeException e) {
            return fail(e); // ファイルが壊れている、テーブルが無いなど
        }
        return hit ? new long[]{win, los} : null;
    }

    /** 読めなかったので、もう定跡を使わない。次に起動したときに、もう一度取り出す
     * @param e 例外
     * @return 常に null (定跡に無いのと同じ)
     */
    private long[] fail(RuntimeException e) {
        okFlag = false;
        pref.edit().remove(KEY_VERSION).apply();
        notifyError(e);
        return null;
    }
}
