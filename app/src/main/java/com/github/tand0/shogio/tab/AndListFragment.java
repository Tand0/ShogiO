package com.github.tand0.shogio.tab;

import android.os.Bundle;
import android.view.View;
import android.widget.ListView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.MainActivity;
import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;
import com.github.tand0.shogio.engin.SendListener;
import com.github.tand0.shogio.util.TableInfo;

import java.util.List;

public abstract class AndListFragment  extends Fragment {
    /** 一覧用の view */
    protected ListView listView;

    /** アダプタ */
    protected AndTurnAdapter adapter;

    /** コンストラクタ
     * @param contentLayoutId フラグメントのレイアウトのリソース ID
     */
    public AndListFragment(int contentLayoutId) {
        super(contentLayoutId);
    }

    /**
     * View の生成後の処理
     * 一覧用の ListView にアダプタを設定してから、オブザーバを登録する
     * @param view onCreateView() で生成された View
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        //
        listView = view.findViewById(getFindViewById());
        listView.setEmptyView(view.findViewById(R.id.list_empty));  // 一覧が空のときだけ、代わりに出す文
        adapter = createAndTurnAdapter();
        listView.setAdapter(adapter);
        //
        MainViewModel viewModel =
                new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        setObserver(viewModel);
    }

    /**
     * アダプタ生成
     * @return アダプタ
     */
    public abstract AndTurnAdapter createAndTurnAdapter();

    /** 検索用 view id の取得
     *
     * @return 一覧用の ListView のリソース ID
     */
    public abstract int getFindViewById();

    /** オブザーバの登録 (評価表示用の手テーブルの応答を監視する)
     * getViewLifecycleOwner() に紐づけるので、View 破棄時に自動で解除される
     * @param viewModel ビューモデル
     */
    public abstract void setObserver(MainViewModel viewModel);

    /** 評価表示用の手テーブルの更新
     *
     * @param displayResponse 評価表示用の手テーブルの応答
     */
    public void updateTeTableList(List<? extends TableInfo> displayResponse) {
        MainActivity act = (MainActivity)requireActivity();
        SendListener forGui = act.getForGui();
        //
        //
        // 出力結果をリストビューに表示
        adapter.update(displayResponse, forGui, listView);
    }
}
