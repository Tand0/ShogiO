package com.github.tand0.shogio.tab;


import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.github.tand0.shogio.R;

/**
 * フラグメントアダプタ
 */
public class AndFragmentAdapter extends FragmentStateAdapter {

    /**
     * コンストラクタ
     * @param fragmentManager フラグメントマネージャ
     * @param lifecycle ライフサイクル
     */
    public AndFragmentAdapter(FragmentManager fragmentManager, Lifecycle lifecycle) {
        super(fragmentManager, lifecycle);
    }
    /**
     * タブの位置に合わせたフラグメントを作る
     * (0:ログ, 1:設定, 2:指し手, 3:選択, 4:評価, 5:手入力)
     * @param position タブの位置
     * @return フラグメント
     * @throws UnsupportedOperationException タブの位置が範囲外の場合
     */
    @NonNull
    @Override
    public Fragment createFragment(int position) {
        if (position == 0) {
            return new AndLogFragment();
        } else if (position == 1) {
            return new AndSettingFragment();
        } else if (position == 2) {
            return new AndTurnListFragment();
        } else if (position == 3) {
            return new AndButtonFragment();
        } else if (position == 4) {
            return new AndEvalListFragment();
        } else if (position == 5) {
            return new AndHandFragment();
        }
        throw new java.lang.UnsupportedOperationException("createFragment");
    }

    /** タブに出力する文字のID
     *
     * @param position タブの位置
     * @return タブに出力する文字列のリソース ID
     */
    public int getText(int position) {
        if (position == 0) {
            return R.string.tab_log;
        } else if (position == 1) {
            return R.string.setting_login;
        } else if (position == 2) {
            return R.string.setting_turn;
        } else if (position == 3) {
            return R.string.select;
        } else if (position == 4) {
            return R.string.eval;
        } else {
            return R.string.hand_tab;
        }
    }
    /**
     * タブの数の取得
     * @return タブの数
     */
    @Override
    public int getItemCount() {
        return 6;
    }

}