package com.github.tand0.shogio.engin;


import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/** 将棋ソフトの思考エンジン。
 * 受信側は SendListener 側で行う。
 */
public abstract class Engine implements Runnable, SendListener {
    /** 待ちキュー */
    private final BlockingQueue<Object> queue = new ArrayBlockingQueue<>(100);

    /** 最善手情報 */
    private EngineResponse now = null;

    /** engine 名を取得する
     * @return engine 名
     */
    public abstract String getEngineId();

    /** ターゲット時間。
     * 0の場合は無視する。
     * 1以上の場合はこの時間を過ぎたら isEnd を true にする
     */
    private long targetTime = 0;

    /** コンストラクタ */
    public Engine() {
    }

    /**
     * 合法手から１手指す
     * 結果は setNow() で設定する
     * @param r 将棋エンジンへの要求
     */
    public abstract void createNow(EngineRequest r);

    /** スレッドの実装部
     * キューから要求を取り出して処理し、結果を要求元に打ち返す。
     * 割り込まれたら終了する。
     */
    @Override
    public final void run() {
        while (true) {
            try {
                // キューが空ならデータが入るまで待機する
                Object data = this.queue.take();
                if (! this.queueIsEmpty()) {
                    // キューが isEmpty になるまで読む
                    data = this.queue.take();
                }
                if (data instanceof EngineRequest r) {
                    this.targetTime = r.targetTime();
                    //
                    fail(r); // あらかじめ失敗を入れておく
                    //
                    createNow(r); // 合法手から１手指させる
                    //
                    if (this.queueIsEmpty()) {
                        // キューに溜まってなければ打ち返す
                        // 溜まっていたら次の処理をするので打ち返す必要なし
                        r.forResult().send(this.getNow()); // 打ち返す
                    }
                    //
                } else if (data instanceof EngineStop) {
                    // 思考停止信号
                    this.setNow(null);
                }
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    /** 手の情報を設定する(即値)
     * @param now 将棋エンジンの戻り値
     */
    public final void setNow(EngineResponse now) {
        this.now = now;
    }

    /** 手の情報を取得する(即値)
     * @return 将棋エンジンの戻り値
     */
    public final EngineResponse getNow() {
        return this.now;
    }

    /**
     * これを受けた時、ブロックキューに貯める
     * @param x 要求された処理内容 (EngineRequest または EngineStop)
     * @throws InterruptedException 割り込まれた場合
     */
    @Override
    public final void send(Object x) throws InterruptedException {
        queue.put(x);
    }

    /** キューが空かチェックする
     * @return true:キューが空、 false:キューに要求が溜まっている
     */
    public final boolean queueIsEmpty() {
        return this.queue.isEmpty();
    }

    /** 思考を終える時刻の取得
     * @return 思考を終える時刻 (System.currentTimeMillis() の値。0 の場合は時間制限なし)
     */
    protected final long targetTime() {
        return this.targetTime;
    }

    /** 思考を終える時刻の設定
     * @param targetTime 思考を終える時刻 (System.currentTimeMillis() の値。0 の場合は時間制限なし)
     */
    protected final void targetTime(long targetTime) {
        this.targetTime = targetTime;
    }

    /** 思考を中断するべきかチェックする
     * 要するに、キューになんか来たら。または時間に到達したら。
     * @return true:キューがemptyでない、または時間到達したら
     */
    public final boolean isInterruptOrTimeout() {
        return (! queueIsEmpty())
            || ((0 < targetTime) && (targetTime <= System.currentTimeMillis())); // 時間を過ぎた
    }

    /**
     * まだ結果が分からないときのデータを設定する
     * @param r 将棋エンジンへの要求 (null の場合は手数を -1 にする)
     */
    public final void fail(EngineRequest r) {
        //
        // displayするか否か設定する
        List<AbstractTable> displayTable;
        int turn;
        if (r == null) {
            turn = -1;
            displayTable = null;
        } else {
            turn = r.turn();
            if (r.display()) {
                displayTable = new ArrayList<>(); // display する
            } else {
                displayTable = null; // display しない
            }
        }
        //
        // 結果を出す
        this.setNow(new EngineResponse(
                turn,null,null, this.getClass(), // 自分のクラス (StatusManager が応答元の判定に使う)
                displayTable, 0.5f));
    }
}
