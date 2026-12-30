package com.github.tand0.shogio;

import com.github.tand0.shogio.engin.SendListener;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.function.Consumer;

/**
 * 状態管理やエンジンからの通知を、今の画面に渡す中継役。
 * 画面 (Activity) は、回転や画面分割のたびに作り直されるので、通知する側には画面そのものではなくこれを渡す。
 * 画面が無い間に届いた通知は貯めておき、次の画面に順番どおりに渡す
 */
public final class GuiRelay implements SendListener {

    /** 処理を UI スレッドで動かすもの */
    private final Consumer<Runnable> poster;

    /** 画面が無い間に届いた通知 (UI スレッドだけで使う) */
    private final Queue<Object> waiting = new ArrayDeque<>();

    /** 今の画面 (無ければ null。UI スレッドだけで使う) */
    private Consumer<Object> target;

    /** コンストラクタ
     * @param poster 処理を UI スレッドで動かすもの
     */
    public GuiRelay(Consumer<Runnable> poster) {
        this.poster = poster;
    }

    /** 通知を UI スレッドに渡す (どのスレッドから呼んでもよい)
     * @param x 通知の内容
     */
    @Override
    public void send(Object x) {
        Objects.requireNonNull(x);
        poster.accept(() -> {
            waiting.add(x);
            deliver();
        });
    }

    /** 画面をつなぐ。貯まっている通知があれば渡す (UI スレッドで呼ぶ)
     * @param newTarget 通知を受け取る画面
     */
    public void attach(Consumer<Object> newTarget) {
        this.target = newTarget;
        deliver();
    }

    /** 画面を外す。新しい画面が先につながっているときは何もしない (UI スレッドで呼ぶ)
     * @param oldTarget attach() で渡したもの
     */
    public void detach(Consumer<Object> oldTarget) {
        if (this.target == oldTarget) {
            this.target = null;
        }
    }

    /** 貯まっている通知を、画面があれば順番に渡す */
    private void deliver() {
        while ((target != null) && !waiting.isEmpty()) {
            target.accept(waiting.poll());
        }
    }
}
