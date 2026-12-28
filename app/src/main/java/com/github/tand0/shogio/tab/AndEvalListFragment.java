package com.github.tand0.shogio.tab;

import android.content.Context;

import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;

/** 指し手の一覧 (評価ディスプレイ用) */
public class AndEvalListFragment extends AndListFragment {

    /** コンストラクタ */
    public AndEvalListFragment() {
        this(R.layout.fragment_eval);
    }

    /** コンストラクタ
     * @param contentLayoutId フラグメントのレイアウトのリソース ID
     */
    public AndEvalListFragment(int contentLayoutId) {
        super(contentLayoutId);
    }

    /** 検索用 view id の取得
     *
     * @return 一覧用の ListView のリソース ID
     */
    @Override
    public int getFindViewById() {
        return R.id.listview_eval;
    }

    /** オブザーバの登録 (評価表示用の手テーブルの応答を監視する)
     * getViewLifecycleOwner() に紐づけるので、View 破棄時に自動で解除される
     * @param viewModel ビューモデル
     */
    @Override
    public void setObserver(MainViewModel viewModel) {
        viewModel.getDisplayMessage()
                .observe(getViewLifecycleOwner(), this::updateTeTableList);
    }

    @Override
    public void onResume() {
        super.onResume();
        MainViewModel viewModel =
                new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        List<? extends AbstractTable> v = viewModel.getDisplayMessage().getValue();
        if (v != null) {
            updateTeTableList(v);
        }
    }

    /**
     * アダプタ生成
     * @return アダプタ
     */
    @Override
    public AndTurnAdapter createAndTurnAdapter() {
        Context context = requireContext();
        MainViewModel viewModel =
                new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        return new AndEvalAdapter(context, R.layout.item_turn, viewModel::selectEvalTeTable);
    }
}
