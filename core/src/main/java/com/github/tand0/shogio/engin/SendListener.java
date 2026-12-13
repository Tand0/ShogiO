package com.github.tand0.shogio.engin;

/**
 * スレッドに処理を行わせるためのリスナー
 */
public interface SendListener {
    /** スレッドへの要求を送る。
     * @param x 要求された処理内容
     * @throws InterruptedException 割り込まれた場合
     */
    void send(Object x) throws InterruptedException;
}
