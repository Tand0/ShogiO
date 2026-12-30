package com.github.tand0.shogio;

import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * 全画面表示 (edge-to-edge) で、画面の端にあるものに中身が隠れないようにする
 */
final class ScreenInsets {

    /** 避けるもの: ステータスバーとナビゲーションバー、カメラの切り欠き、キーボード。
     * 全画面表示では、キーボードが出ても画面の大きさは変わらない (adjustResize だけでは足りない) */
    static final int TYPES = WindowInsetsCompat.Type.systemBars()
            | WindowInsetsCompat.Type.displayCutout()
            | WindowInsetsCompat.Type.ime();

    /** インスタンスは作らない */
    private ScreenInsets() {
    }

    /** 避けるものの分だけ、View に余白を付ける
     * @param root 画面のいちばん外側の View
     */
    static void apply(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            final Insets insets = windowInsets.getInsets(TYPES);
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });
    }
}
