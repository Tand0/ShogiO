package com.github.tand0.shogio.tab;

import android.content.Context;
import android.os.Bundle;

import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;

/** 指し手の一覧 */
public class AndTurnListFragment extends AndListFragment {

    /** コンストラクタ */
    public AndTurnListFragment() {
        this(R.layout.fragment_turn);
    }

    /** コンストラクタ
     * @param contentLayoutId フラグメントのレイアウトのリソース ID
     */
    public AndTurnListFragment(int contentLayoutId) {
        super(contentLayoutId);
    }

    /** 検索用 view id の取得
     *
     * @return 一覧用の ListView のリソース ID
     */
    @Override
    public int getFindViewById() {
        return R.id.listview_turn;
    }

    /**
     * フラグメントの生成
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }


    /** オブザーバの登録
     * getViewLifecycleOwner() に紐づけるので、View 破棄時に自動で解除される
     * @param viewModel ビューモデル
     */
    @Override
    public void setObserver(MainViewModel viewModel) {
        viewModel.getKifuList()
                .observe(getViewLifecycleOwner(), this::updateTeTableList);
    }

    @Override
    public void onResume() {
        super.onResume();
        MainViewModel viewModel =
                new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        List<? extends AbstractTable>  v = viewModel.getKifuList().getValue();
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
        return new AndTurnAdapter(context, R.layout.item_turn);
    }
}
