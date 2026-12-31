package com.github.tand0.shogio.tab;

import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import java.util.function.Consumer;

/** 画面の中のボタンを探す */
final class ButtonFinder {

    /** コンストラクタ (インスタンスは作らない) */
    private ButtonFinder() {
    }

    /**
     * View がボタンなら処理を行い、ViewGroup なら子供を再帰的に調べる
     * @param view 調べる View
     * @param action ボタンごとの処理
     */
    static void forEach(View view, Consumer<View> action) {
        if (view instanceof Button) {
            action.accept(view);
        } else if (view instanceof ViewGroup vg) {
            for (int i = 0; i < vg.getChildCount(); i++) {
                forEach(vg.getChildAt(i), action);
            }
        }
    }
}
