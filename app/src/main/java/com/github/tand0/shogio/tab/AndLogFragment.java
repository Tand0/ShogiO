package com.github.tand0.shogio.tab;
import android.os.Bundle;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;

/**
 * ログ用のフラグメント
 */
public class AndLogFragment extends Fragment {


    /**
     * コンストラクタ
     */
    public AndLogFragment() {
        super(R.layout.fragment_log);
    }

    /**
     * フラグメントの生成
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    /** ログオブザーバ */
    private Observer<String> logObserver;

    /**
     * View の生成後の処理
     * ログが更新されたら表示して、最下部までスクロールするオブザーバを登録する
     * @param view onCreateView() で生成された View
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        MainViewModel viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        final TextView textView = view.findViewById(R.id.text_log);
        final ScrollView scrollView = view.findViewById(R.id.scroll_view);
        this.logObserver = message -> {
            //
            // 書き換える前に、最下部を見ていたかを調べる (ログを遡って読んでいるときは動かさない)
            final boolean atBottom = isAtBottom(scrollView, textView);
            //
            // テキストを設定する
            textView.setText(message);
            //
            // 最下部を見ていたなら、最下部までスクロールさせる。
            // fullScroll(FOCUS_DOWN) はフォーカスも動かし、選択できる TextView では
            // スクロール位置が上下に行き来することがあるので、scrollTo() で位置だけ動かす
            if (atBottom) {
                scrollView.post(() -> scrollView.scrollTo(0,
                        Math.max(0, textView.getHeight() - scrollView.getHeight())));
            }
        };
        viewModel.getLog().observe(getViewLifecycleOwner(), logObserver);
    }

    /** 最下部付近を見ているとみなす余裕 (px) */
    private static final int BOTTOM_SLACK_PX = 200;

    /**
     * ScrollView が最下部付近を表示しているか
     * @param scrollView スクロールビュー
     * @param textView 中のテキスト
     * @return 最下部付近なら true (まだ配置されていない場合も true)
     */
    private static boolean isAtBottom(ScrollView scrollView, TextView textView) {
        final int bottom = textView.getHeight() - scrollView.getHeight();
        return (bottom <= 0) || (bottom - BOTTOM_SLACK_PX <= scrollView.getScrollY());
    }

    /**
     * View の破棄
     * ログオブザーバを解除する
     */
    @Override
    public void onDestroyView() {
        super.onDestroyView();
        //
        // 作ったオブザーバを解放する
        MainViewModel viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        viewModel.getLog().removeObserver(this.logObserver);
    }
}