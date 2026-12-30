package com.github.tand0.shogio.engin;

import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * ファイルの読み書きの要求。状態管理が、専用のスレッドで頼まれた順に行う。
 * 対局の棋譜と、利用者が選んだファイルはスレッドを分ける
 * (クラウドのファイルなどで長くかかっても、対局の棋譜の保存を待たせないため)
 * @param document true: 利用者が選んだファイル、false: 対局の棋譜 (アプリの中のフォルダ)
 * @param work 読み書きする処理 (専用のスレッドで呼ぶ)
 * @param done 終わったときに、結果を受け取る処理 (GUI のスレッドで呼ぶ)
 * @param failed 失敗したときに、例外を受け取る処理 (GUI のスレッドで呼ぶ)
 * @param <T> 結果の型
 */
public record MessageFileRequest<T>(
        boolean document, Callable<T> work, Consumer<T> done, Consumer<Exception> failed) {

    /** 読み書きして、結果を GUI のスレッドに渡す
     * @param forGUI GUI への通知先
     */
    void run(SendListener forGUI) {
        Runnable result;
        try {
            final T value = work.call();
            result = () -> done.accept(value);
        } catch (Exception e) {  // 提供側のアプリの都合で RuntimeException にもなる
            result = () -> failed.accept(e);
        }
        try {
            forGUI.send(new GuiTask(result));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
