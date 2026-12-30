package com.github.tand0.shogio.engin;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * ファイルの読み書きを、頼まれた順に、専用の 1 つのスレッドで行う (StatusManager が持つ)。
 * 通信のスレッドや UI スレッドで読み書きすると、保存先が遅いとき (クラウドのファイルなど) に、
 * 手を送れなくなったり、画面が固まったりするため
 */
final class FileWorker {

    /** 専用のスレッド (最初に頼まれたときに作られる) */
    private final ExecutorService executor;

    /** コンストラクタ
     * @param name スレッドの名前
     */
    FileWorker(String name) {
        this.executor = Executors.newSingleThreadExecutor(r -> new Thread(r, name));
    }

    /** 専用のスレッドで処理する。終わるのは待たない
     * @param task 処理
     */
    void execute(Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            // 状態管理が終わった後に、対局の最後の棋譜が届いた。捨てずに、呼んだスレッドで保存する
            task.run();
        }
    }

    /** 新しい処理を受け付けるのをやめる。頼まれている処理が終わったら、スレッドも終わる */
    void close() {
        executor.shutdown();
    }
}
