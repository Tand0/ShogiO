package com.github.tand0.shogio.engin;

/**
 * GUI のスレッドで動かしてほしい処理 (ファイルを読んだ結果の受け取りなど)
 * @param task 処理
 */
public record GuiTask(Runnable task) {
}
