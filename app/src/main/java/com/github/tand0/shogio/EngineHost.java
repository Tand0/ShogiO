package com.github.tand0.shogio;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.github.tand0.shogio.engin.MessageLowMemory;
import com.github.tand0.shogio.engin.StatusManager;
import com.github.tand0.shogio.litert.TFLiteManager;

/**
 * 状態管理 (将棋サーバとの通信)、推論エンジン、定跡のデータベースをまとめて持つ。
 * 画面 (Activity) に持たせると、回転や画面分割で画面が作り直されたときに、対局中でも将棋サーバとの接続が
 * 切れて負けになる。そこで、画面が作り直されても残る MainViewModel に置く
 */
public final class EngineHost implements AutoCloseable {

    /** モデルを読み込み終わって、接続やエンジンを使えるようになったことを GUI に知らせる */
    public record Ready() {
    }

    /** GUI への通知の中継役 */
    private final GuiRelay gui;

    /** 評価値用 (推論エンジン)。読み込みが終わるまでは null */
    private TFLiteManager tFLiteManager;

    /** UI スレッドで処理を動かすもの */
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** 端末のメモリの状態を調べるもの */
    private final ActivityManager activityManager;

    /** メモリ不足を知らせる時期を決めるもの */
    private final MemoryWatcher memoryWatcher = new MemoryWatcher();

    /** 端末のメモリの状態を調べる処理 (同じものを渡さないと、予約を取り消せない) */
    private final Runnable memoryCheck = this::checkMemory;

    /** 閉じたら true */
    private boolean closed;

    /** 定跡のデータベース */
    private final MainDatabaseHelper helper;

    /** 状態管理 */
    private final StatusManager statusManager = new StatusManager();

    /** 状態管理を動かすスレッド */
    private final Thread thread;

    /** コンストラクタ。推論エンジンの読み込みには時間がかかるので、画面を待たせないように別のスレッドで行い、
     * 終わったら状態管理のスレッドを起動する。それまでは、接続やエンジンのボタンを押せないようにする (Ready を参照)
     * @param context コンテキスト (画面を持ち続けないように、アプリケーションのコンテキストだけを使う)
     */
    public EngineHost(Context context) {
        final Context app = context.getApplicationContext();
        this.activityManager = app.getSystemService(ActivityManager.class);
        this.gui = new GuiRelay(handler::post);
        this.helper = new MainDatabaseHelper(app, gui);
        // スレッドの始めに使うので、起動する前に設定する
        this.statusManager.forGUI(gui);
        this.statusManager.setDatabase(helper);
        this.thread = new Thread(statusManager, "engine_StatusManager");
        new Thread(() -> start(app), "engine_start").start();
        handler.postDelayed(memoryCheck, MemoryWatcher.CHECK_MS);
    }

    /** 端末のメモリの状態を調べ、足りなければ状態管理に知らせて、次に調べる時刻を予約する (UI スレッドで呼ぶ) */
    private void checkMemory() {
        final ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        activityManager.getMemoryInfo(info);
        if (memoryWatcher.check(info.lowMemory, SystemClock.elapsedRealtime())) {
            try {
                statusManager.send(new MessageLowMemory());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        handler.postDelayed(memoryCheck, MemoryWatcher.CHECK_MS);
    }

    /** 推論エンジンを読み込んでから、状態管理のスレッドを起動する
     * @param app アプリケーションのコンテキスト
     */
    private void start(Context app) {
        gui.send("Loading model now ...");
        final TFLiteManager manager = new TFLiteManager(app.getAssets());
        synchronized (this) {
            this.tFLiteManager = manager;
            this.statusManager.setTFLiteManager(manager);
            this.thread.start();
            if (closed) {
                stop();  // 読み込んでいる間にアプリが閉じられた
                return;
            }
        }
        gui.send("Loading model complete!");
        gui.send(new Ready());
    }

    /** GUI への通知の中継役の取得
     * @return 中継役
     */
    public GuiRelay gui() {
        return this.gui;
    }

    /** 状態管理の取得
     * @return 状態管理
     */
    public StatusManager statusManager() {
        return this.statusManager;
    }

    /** 状態管理と推論エンジンを終わらせる */
    private void stop() {
        thread.interrupt(); // キューを終わらせる
        tFLiteManager.close();
    }

    /** 状態管理のスレッド、データベース、推論エンジンを終わらせる (ファイルのスレッドは、状態管理が終わらせる) */
    @Override
    public synchronized void close() {
        closed = true;
        handler.removeCallbacks(memoryCheck);
        helper.close();
        if (tFLiteManager != null) {  // まだ読み込んでいるときは、読み込みが終わった所で終わらせる
            stop();
        }
    }
}
