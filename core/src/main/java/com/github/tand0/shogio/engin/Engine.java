package com.github.tand0.shogio.engin;


import com.github.tand0.shogio.util.TableInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/** 将棋ソフトの思考エンジン。
 * 受信側は SendListener 側で行う。
 */
public abstract class Engine implements Runnable, SendListener {
    /** 待ちキュー (一杯になると、送る側の通信のスレッドが止まるので、上限を付けない) */
    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();

    /** 最善手情報 */
    private volatile EngineResponse now;

    /** engine 名を取得する
     * @return engine 名
     */
    public abstract String getEngineId();

    /** ターゲット時間。
     * 0の場合は無視する。
     * 1以上の場合はこの時間を過ぎたら isEnd を true にする
     */
    private long targetTime;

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
     * EngineQuit を受け取るか、割り込まれたら終了する。
     */
    @Override
    public final void run() {
        while (true) {
            int taken = 0;  // キューから取り出した数
            try {
                // キューが空ならデータが入るまで待機する
                Object data = this.queue.take();
                taken++;
                if (! this.queueIsEmpty()) {
                    // キューが isEmpty になるまで読む
                    data = this.queue.take();
                    taken++;
                }
                switch (data) {
                    case EngineRequest r -> {
                        this.targetTime = r.targetTime();
                        //
                        fail(r); // あらかじめ失敗を入れておく

                        //
                        try {
                            createNow(r); // 合法手から１手指させる
                        } catch (RuntimeException | OutOfMemoryError e) {
                            onFailure(e);
                            // このスレッドが止まると、以後ずっと応答が無くなり、毎回時間切れまで待つことになる。
                            // 知らせて、そこまでに見つけた手 (無ければ「手なし」) を打ち返す
                            r.forResult().send(new GUIMessage("engine error: " + getEngineId() + " e=" + e));
                        }

                        //
                        if (this.queueIsEmpty()) {
                            // キューに溜まってなければ打ち返す
                            // 溜まっていたら次の処理をするので打ち返す必要なし
                            r.forResult().send(this.getNow()); // 打ち返す
                        }
                        //
                    }
                    case EnginePonder p -> {
                        try {
                            runPonder(p);
                        } catch (RuntimeException | OutOfMemoryError e) {
                            onFailure(e);
                            // 先読みは無くても対局できるので、やめるだけ (同じ失敗は、自分の手番で考えるときに知らせる)
                            this.setNow(null);
                        }
                    }
                    case EngineQuit ignored -> {
                        onQuit();
                        return;  // スレッドを終わらせる
                    }
                    case EngineStop ignored ->
                        // 思考停止信号
                            this.setNow(null);
                    default -> {
                    }
                }
            } catch (InterruptedException e) {
                break;
            } finally {
                if ((0 < taken) && (pending.addAndGet(-taken) == 0)) {
                    onIdle.run();
                }
            }
        }
    }

    /** 頼まれて、まだ処理し終わっていないものの数 (キューの中と、処理中のもの) */
    private final AtomicInteger pending = new AtomicInteger();

    /** 頼まれたものを全部処理し終わったときに呼ぶもの */
    private volatile Runnable onIdle = () -> { };

    /** 頼まれたものを全部処理し終わったときに呼ぶものの設定
     * @param onIdle 呼ぶもの (エンジンのスレッドで呼ばれる)
     */
    final void onIdle(Runnable onIdle) {
        this.onIdle = onIdle;
    }

    /** 止まっているか
     * @return true: 頼まれたものを全部処理し終わった、false: 考えている途中、またはキューに残っている
     */
    final boolean isIdle() {
        return pending.get() == 0;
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
        pending.incrementAndGet();  // 積む前に数える (先に処理されて 0 より小さくならないように)
        queue.put(x);
    }

    /** 考えるのをやめさせる (割り込まれているスレッドから呼んでも、必ず届く) */
    final void stopThinking() {
        pending.incrementAndGet();
        queue.add(new EngineStop());
    }

    /** エンジンのスレッドを終わらせる。考えている途中なら、すぐにやめてから終わる。
     * 割り込みを使うと推論の途中で失敗することがあるので、キューで知らせる */
    final void quit() {
        pending.incrementAndGet();
        queue.add(new EngineQuit());
    }

    /** 考えている途中で失敗したときの処理 (書きかけのものを捨てるエンジンは、ここで捨てる)
     * @param e 原因
     */
    protected void onFailure(Throwable e) {
        // 何もしない
    }

    /** メモリが足りないときに、捨ててもよいものを捨てる (ほかのスレッドから呼ばれる) */
    protected void releaseMemory() {
        // 何もしない
    }

    /** エンジンのスレッドが終わるときの処理 (ほかのスレッドを使うエンジンは、ここで止める) */
    protected void onQuit() {
        // 何もしない
    }

    /** キューが空かチェックする
     * @return true:キューが空、 false:キューに要求が溜まっている
     */
    public final boolean queueIsEmpty() {
        return this.queue.isEmpty();
    }

    /** 思考を終える時刻の取得
     * @return 思考を終える時刻 (EngineClock.now() の値。0 の場合は時間制限なし)
     */
    protected final long targetTime() {
        return this.targetTime;
    }

    /** 思考を終える時刻の設定
     * @param targetTime 思考を終える時刻 (EngineClock.now() の値。0 の場合は時間制限なし)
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
            || (pondering && ponderCancel)  // 先読み中に、ほかのスレッドから止められた
            || ((0 < targetTime) && (targetTime <= EngineClock.now())); // 時間を過ぎた
    }

    /**
     * まだ結果が分からないときのデータを設定する
     * @param r 将棋エンジンへの要求 (null の場合は手数を -1 にする)
     */
    public final void fail(EngineRequest r) {
        //
        // displayするか否か設定する
        List<TableInfo> displayTable;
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

    /** 先読みと、ほかのスレッドからの createNow() を同時に動かさないためのロック */
    private final ReentrantLock ponderLock = new ReentrantLock();

    /** 先読み中なら true */
    private volatile boolean pondering;

    /** 先読みをやめる要求が来たら true */
    private volatile boolean ponderCancel;

    /**
     * 先読みを実行する (エンジンのスレッドで呼ばれる)。
     * 先読み中は ponderLock をロックするので、ほかのスレッドから createNow() を呼ぶときは
     * createNowExclusive() を使うこと
     * @param p 先読みの要求
     */
    private void runPonder(EnginePonder p) {
        ponderLock.lock();
        try {
            if (!ponderCancel) {
                final EngineResponse saved = getNow();  // 先読みの結果で応答を上書きしない
                final long savedTime = this.targetTime;
                pondering = true;
                try {
                    this.targetTime = 0;  // 時間制限なし (次の要求が来たらやめる)
                    ponder(p);
                } finally {
                    pondering = false;
                    this.targetTime = savedTime;
                    setNow(saved);
                }
            }
        } finally {
            ponderCancel = false;
            ponderLock.unlock();
        }
    }

    /**
     * 先読みをやめさせる (ほかのスレッドから呼ぶ)。
     * やめ終わるのを待ってから読むには createNowExclusive() を使う
     */
    public final void cancelPonder() {
        ponderCancel = true;
    }

    /**
     * ほかのスレッドから createNow() を呼ぶ。
     * 先読み中ならやめさせ、やめ終わるのを待ってから呼ぶ (同じエンジンを 2 つのスレッドで同時に動かさない)。
     * 前の結果は先に消す (結果を出さない局面で、前に調べた局面の結果が残らないように)
     * @param r 要求
     */
    public final void createNowExclusive(EngineRequest r) {
        cancelPonder();
        ponderLock.lock();
        try {
            ponderCancel = false;  // やめ終わった。残しておくと、次の先読みが 1 回飛ばされる
            fail(r);
            createNow(r);
        } finally {
            ponderLock.unlock();
        }
    }

    /**
     * 相手の手番の間に読む (先読み)。結果は返さない。
     * isInterruptOrTimeout() が true になったら、すぐにやめること。
     * 何もしないエンジンはそのまま
     * @param p 先読みの要求
     */
    protected void ponder(EnginePonder p) {
        // 何もしない
    }
}
