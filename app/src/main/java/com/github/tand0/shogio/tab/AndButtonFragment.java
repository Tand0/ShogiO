package com.github.tand0.shogio.tab;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.MainActivity;
import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;

/** ボタン設定用フラグメント
 */
public class AndButtonFragment extends Fragment {

    /** コンストラクタ */
    public AndButtonFragment() {
        super(R.layout.fragment_button);
    }

    /**
     * View の生成 (コンストラクタで指定したレイアウトを使う)
     * @param inflater レイアウトから View を作るためのインフレータ
     * @param container 親の View (null の場合もある)
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     * @return 生成した View
     */
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return super.onCreateView(inflater, container, savedInstanceState);
    }
    /**
     * フラグメントの生成
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    /**
     * View の生成後の処理
     * View の中にある全てのボタンにクリック時の処理を設定する
     * @param view onCreateView() で生成された View
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        ButtonFinder.forEach(view, button -> button.setOnClickListener(this::myAction));
        //
        // モデルを読み込んでいる間と、対局中は押せないようにする
        // (対局で使っているエンジンを、ボタンで同時に動かさないため)
        final MainViewModel viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        final Observer<Boolean> observer = ignored -> {
            final boolean enabled = Boolean.TRUE.equals(viewModel.getReady().getValue())
                    && !Boolean.TRUE.equals(viewModel.getPlaying().getValue());
            ButtonFinder.forEach(view, button -> button.setEnabled(enabled));
        };
        viewModel.getReady().observe(getViewLifecycleOwner(), observer);
        viewModel.getPlaying().observe(getViewLifecycleOwner(), observer);
    }

    /**
     * ボタンがクリックされた時の処理
     * ボタンのリソース ID を MainActivity.action() に渡す
     * @param v クリックされた View
     */
    public void myAction(View v) {
        if (!(v instanceof Button)) {
            return;
        }
        MainActivity act = (MainActivity) getActivity();
        if (act == null) {
            return;
        }
        int buttonId = v.getId();
        act.action(buttonId);
    }
    /**
     * フラグメントの再開 (何もしない)
     */
    @Override
    public void onResume() {
        super.onResume();
    }

    /**
     * フラグメントの一時停止 (何もしない)
     */
    @Override
    public void onPause() {
        super.onPause();
    }

}