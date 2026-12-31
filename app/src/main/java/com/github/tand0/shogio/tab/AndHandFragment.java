package com.github.tand0.shogio.tab;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.KifuExporter;
import com.github.tand0.shogio.MainActivity;
import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;
import com.github.tand0.shogio.engin.HandGame;
import com.github.tand0.shogio.engin.HandMoves;
import com.github.tand0.shogio.engin.HandServer;
import com.github.tand0.shogio.engin.HandStart;
import com.github.tand0.shogio.engin.MessageFileRequest;
import com.github.tand0.shogio.util.OldNewTable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * 相手の指し手を人が入力する対局のタブ (対戦サーバが使えないとき用)。
 * 上に今の状態と時計とボタン、下に対局の条件を並べる。相手の手は、上の盤で駒を動かして入力する
 */
public class AndHandFragment extends Fragment {
    /** 画面を更新する間隔 (ミリ秒) */
    private static final long REFRESH_MS = 200L;

    /** 開始局面の選択肢: 平手 */
    private static final int START_HIRATE = 0;

    /** 開始局面の選択肢: 最後の対局の続き */
    private static final int START_LAST = 1;

    /** 開始局面の選択肢: CSA ファイル */
    private static final int START_FILE = 2;

    /** ビューモデル */
    private MainViewModel viewModel;

    /** 状態と AI の手を大きく出す View */
    private TextView status;

    /** 時計を出す View */
    private TextView clock;

    /** 終局ボタン */
    private Button endButton;

    /** 棋譜を保存するボタン */
    private Button saveButton;

    /** AI につなぎ直すボタン */
    private Button reconnectButton;

    /** 対局の条件をまとめた View (対局中は隠す) */
    private ViewGroup setup;

    /** 定期的に画面を更新する処理 */
    private final Runnable refresher = new Runnable() {
        /** 画面を更新して、次の更新を予約する */
        @Override
        public void run() {
            final View view = getView();
            if (view != null) {
                refresh(view);
                view.postDelayed(this, REFRESH_MS);
            }
        }
    };

    /** 途中から始める棋譜を選ぶ画面 */
    private final ActivityResultLauncher<String[]> fileLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument() {
                /** ファイルを選ぶ画面を開く Intent を作る (保存する画面と同じフォルダから始める)
                 * @param context コンテキスト
                 * @param input ファイルの種類
                 * @return Intent
                 */
                @NonNull
                @Override
                public Intent createIntent(@NonNull Context context, @NonNull String[] input) {
                    return super.createIntent(context, input)
                            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, KifuExporter.startFolder());
                }
            }, this::readFile);

    /** コンストラクタ */
    public AndHandFragment() {
        super(R.layout.fragment_hand);
    }

    /**
     * View の生成後の処理
     * @param view 生成された View
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        status = view.findViewById(R.id.hand_status);
        clock = view.findViewById(R.id.hand_clock);
        endButton = view.findViewById(R.id.hand_end);
        saveButton = view.findViewById(R.id.hand_save);
        reconnectButton = view.findViewById(R.id.hand_reconnect);
        setup = view.findViewById(R.id.hand_setup);
        endButton.setOnClickListener(v -> chooseEnd());
        saveButton.setOnClickListener(v -> save());
        reconnectButton.setOnClickListener(v -> activity().connectHand());
        view.findViewById(R.id.hand_file).setOnClickListener(v -> MainActivity.launch(fileLauncher, MainActivity.csaMimeTypes(), viewModel));
        view.findViewById(R.id.hand_start).setOnClickListener(v -> confirmStart(view));
        // モデルを読み込み終わるまでは、対局を始められないようにする
        viewModel.getReady().observe(getViewLifecycleOwner(), ready -> {
            view.findViewById(R.id.hand_start).setEnabled(ready);
            reconnectButton.setEnabled(ready);
        });
    }

    /** 表示されたら、画面の更新を始める */
    @Override
    public void onResume() {
        super.onResume();
        requireView().post(refresher);
    }

    /** 隠れたら、画面の更新を止める */
    @Override
    public void onPause() {
        requireView().removeCallbacks(refresher);
        super.onPause();
    }

    /** アクティビティの取得
     * @return アクティビティ
     */
    private MainActivity activity() {
        return (MainActivity) requireActivity();
    }

    /** 数字の入力を読む
     * @param view このタブの View
     * @param id 入力欄の ID
     * @param empty 空のときの値
     * @return 値
     */
    private static long number(View view, int id, long empty) {
        final String text = ((EditText) view.findViewById(id)).getText().toString().trim();
        return text.isEmpty() ? empty : Long.parseLong(text);
    }

    /** 名前の入力を読む
     * @param view このタブの View
     * @param id 入力欄の ID
     * @param empty 空のときの値
     * @return 名前
     */
    private static String name(View view, int id, String empty) {
        final String text = ((EditText) view.findViewById(id)).getText().toString().trim();
        return text.isEmpty() ? empty : text;
    }

    /** 選ばれている開始局面を作る
     * @param view このタブの View
     * @param csa 続きから始める棋譜 (棋譜から始めない場合や、棋譜が無い場合は null)
     * @return 開始局面
     */
    private HandStart readStart(View view, String csa) {
        final int kind = ((Spinner) view.findViewById(R.id.hand_from)).getSelectedItemPosition();
        final long ply = number(view, R.id.hand_ply, -1);
        final HandStart start;
        if (kind == START_HIRATE) {
            start = HandStart.hirate();
        } else if ((kind == START_LAST) || (kind == START_FILE)) {
            if (csa == null) {
                throw new IllegalArgumentException(getString(R.string.hand_no_record));
            }
            final HandStart all = HandStart.parse(csa);
            start = (ply < 0) ? all : all.until((int) ply);
        } else {
            final OldNewTable table = viewModel.getOldNewTable().getValue();
            if (table == null) {
                throw new IllegalArgumentException(getString(R.string.hand_no_record));
            }
            start = HandStart.of(table.newTable(), (int) Math.max(0, ply));
        }
        return start.withUsed(new long[]{
                number(view, R.id.hand_used_black, -1), number(view, R.id.hand_used_white, -1)});
    }

    /** 続きから始める棋譜を用意してから、対局の条件を確かめてもらう
     * @param view このタブの View
     */
    private void confirmStart(View view) {
        final int kind = ((Spinner) view.findViewById(R.id.hand_from)).getSelectedItemPosition();
        if (kind != START_LAST) {
            confirmStart(view, viewModel.getHandCsa());
            return;
        }
        final View start = view.findViewById(R.id.hand_start);
        start.setEnabled(false);  // 読んでいる間に、もう一度押されないようにする
        activity().readLastCsa(csa -> {
            start.setEnabled(true);
            if (getView() == view) {  // 読んでいる間に画面が作り直されていたら、何もしない
                confirmStart(view, csa);
            }
        }, e -> {
            start.setEnabled(true);
            if (getView() == view) {
                message(String.valueOf(e.getMessage()));
            }
        });
    }

    /** 対局の条件を確かめてもらってから始める
     * @param view このタブの View
     * @param csa 続きから始める棋譜 (無ければ null)
     */
    private void confirmStart(View view, String csa) {
        final HandGame.Config config;
        try {
            final HandStart start = readStart(view, csa);
            final int ai = ((Spinner) view.findViewById(R.id.hand_side)).getSelectedItemPosition();
            final String[] names = start.names().clone();
            final String aiName = getString(R.string.app_name);
            final String opponent = getString(R.string.hand_opponent);
            names[ai] = name(view, R.id.hand_name_ai, names[ai].isEmpty() ? aiName : names[ai]);
            names[1 - ai] = name(view, R.id.hand_name_opponent,
                    names[1 - ai].isEmpty() ? opponent : names[1 - ai]);
            config = new HandGame.Config(ai, names,
                    number(view, R.id.hand_total, 600), number(view, R.id.hand_increment, 5), start);
            HandMoves.legal(start.tables().getLast());  // 壊れた棋譜の局面では、ここで例外になる
        } catch (IllegalArgumentException e) {
            // 数字が大きすぎる場合 (NumberFormatException) もここに来る
            message(String.valueOf(e.getMessage()));
            return;
        } catch (RuntimeException e) {
            // 棋譜の行が途中で切れている場合など
            viewModel.appendLog(String.valueOf(e));
            message(getString(R.string.hand_broken_record));
            return;
        }
        final HandStart start = config.start();
        final int side = start.tables().getLast().getSide();
        // 始める局面を盤に出して、見て確かめられるようにする
        viewModel.setOldNewTable(new OldNewTable(null, start.tables().getLast()));
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.hand_start)
                .setMessage(getString(R.string.hand_confirm_start,
                        sideName(config.aiSide()), start.ply(), sideName(side),
                        time(start.used(0)), time(remain(config, 0, side)),
                        time(start.used(1)), time(remain(config, 1, side))))
                .setPositiveButton(R.string.hand_start, (d, w) -> activity().startHand(config))
                .setNegativeButton(R.string.hand_cancel, null)
                .show();
    }

    /** 始めるときの残り時間 (手番の側は、この手番の加算時間を含む)
     * @param config 対局の条件
     * @param target 0: 先手、1: 後手
     * @param side 手番
     * @return 秒
     */
    private static long remain(HandGame.Config config, int target, int side) {
        return config.remain(target) - ((target == side) ? 0 : config.increment());
    }

    /** 終局の理由を選んでもらう。間違えて押しても終わらないように、もう一度確かめる */
    private void chooseEnd() {
        final HandServer server = viewModel.getHandServer();
        if (server == null) {
            return;
        }
        final HandGame game = server.game();
        final int ai = game.aiSide();
        final String[] items = getResources().getStringArray(R.array.hand_end_items);
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.hand_end)
                .setItems(items, (dialog, which) -> new AlertDialog.Builder(requireContext())
                        .setMessage(getString(R.string.hand_confirm_end, items[which]))
                        .setPositiveButton(R.string.hand_ok, (d, w) -> {
                            // 相手の投了・宣言・反則は、相手の手番のときだけ
                            if ((which <= 2) && (game.view().table().getSide() == ai)) {
                                message(getString(R.string.hand_not_opponent_turn));
                                return;
                            }
                            switch (which) {
                                case 0 -> server.end(HandGame.End.RESIGN, 1 - ai);
                                case 1 -> server.end(HandGame.End.DECLARE, ai);
                                case 2 -> server.end(HandGame.End.ILLEGAL, 1 - ai);
                                case 3 -> server.end(HandGame.End.TIME_UP, 1 - ai);
                                case 4 -> server.end(HandGame.End.TIME_UP, ai);
                                case 5 -> server.end(HandGame.End.SENNICHITE, -1);
                                default -> server.end(HandGame.End.CHUDAN, -1);
                            }
                        })
                        .setNegativeButton(R.string.hand_cancel, null)
                        .show())
                .setNegativeButton(R.string.hand_cancel, null)
                .show();
    }

    /** 棋譜を CSA 形式のファイルに出力する */
    private void save() {
        final HandServer server = viewModel.getHandServer();
        if (server != null) {
            activity().saveCsaAs(server.game().fileName(), server.game().toCsa());
        }
    }

    /** 選ばれた棋譜を読む
     * @param uri 棋譜 (やめた場合は null)
     */
    private void readFile(Uri uri) {
        if (uri == null) {
            return;
        }
        final ContentResolver resolver = requireContext().getApplicationContext().getContentResolver();
        final MainViewModel model = viewModel;
        model.requestFile(new MessageFileRequest<>(true, () -> {
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("cannot open");
                }
                final String csa = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                return Map.entry(csa, HandStart.parse(csa));
            }
        }, kifu -> {
            model.setHandCsa(kifu.getKey());
            final View view = getView();
            if (view != null) {  // 読んでいる間に画面が作り直されていたら、棋譜だけを覚えておく
                ((Spinner) view.findViewById(R.id.hand_from)).setSelection(START_FILE);
                message(getString(R.string.hand_file_ok, kifu.getValue().ply()));
            }
        }, e -> {
            if (getView() != null) {
                message(String.valueOf(e.getMessage()));
            } else {
                model.appendLog(e.getMessage());
            }
        }));
    }

    /** お知らせを出す
     * @param text 内容
     */
    private void message(String text) {
        viewModel.appendLog(text);
        new AlertDialog.Builder(requireContext())
                .setMessage(text)
                .setPositiveButton(R.string.hand_ok, null)
                .show();
    }

    /** 先手か後手か
     * @param side 0: 先手、1: 後手
     * @return 名前
     */
    private String sideName(int side) {
        return getString((side == 0) ? R.string.hand_black : R.string.hand_white);
    }

    /** 時間を 分:秒 にする
     * @param seconds 秒
     * @return 9:59 など
     */
    private static String time(long seconds) {
        return String.format(Locale.ROOT, "%s%d:%02d",
                (seconds < 0) ? "-" : "", Math.abs(seconds) / 60, Math.abs(seconds) % 60);
    }

    /** 画面を更新する
     * @param view このタブの View
     */
    private void refresh(View view) {
        final HandServer server = viewModel.getHandServer();
        final HandGame.View now = (server == null) ? null : server.game().view();
        final boolean playing = (now != null) && (now.end() == null);
        setup.setVisibility(playing ? View.GONE : View.VISIBLE);
        endButton.setVisibility(playing ? View.VISIBLE : View.GONE);
        reconnectButton.setVisibility((playing && !now.connected()) ? View.VISIBLE : View.GONE);
        saveButton.setVisibility((now != null) ? View.VISIBLE : View.GONE);
        view.setKeepScreenOn(playing);  // 対局中は画面を消さない
        if (now == null) {
            status.setText(R.string.hand_help);
            clock.setText("");
            return;
        }
        status.setText(statusText(server.game().aiSide(), now));
        final int side = now.table().getSide();
        final StringBuilder text = new StringBuilder();
        for (int s = 0; s < 2; s++) {
            text.append(getString(R.string.hand_clock, sideName(s), time(now.used()[s]), time(now.remain()[s])));
            if (playing && (s == side)) {
                text.append(getString(R.string.hand_thinking, now.thinking()));
            }
            text.append('\n');
        }
        clock.setText(text.toString().trim());
        // 持ち時間が無くなった側があれば赤くする (負けの判定は審判がする)
        clock.setTextColor(((now.remain()[0] <= 0) || (now.remain()[1] <= 0))
                ? Color.RED : status.getCurrentTextColor());
    }

    /** 今の状態の文
     * @param ai AI の手番
     * @param now 対局の状態
     * @return 状態の文
     */
    private String statusText(int ai, HandGame.View now) {
        final Resources res = getResources();
        final StringBuilder text = new StringBuilder();
        if (now.lastSide() >= 0) {
            text.append(getString((now.lastSide() == ai) ? R.string.hand_ai_move : R.string.hand_opponent_move,
                    now.ply(), now.lastMove())).append('\n');
        }
        if (now.end() != null) {
            text.append(res.getStringArray(R.array.hand_end_reasons)[now.end().ordinal()]).append('\n');
            text.append(getString((now.loser() < 0) ? R.string.hand_result_none
                    : (now.loser() == ai) ? R.string.hand_result_lose : R.string.hand_result_win));
        } else if (!now.connected()) {
            text.append(getString(R.string.hand_waiting));
        } else if (now.table().getSide() == ai) {
            text.append(getString(R.string.hand_ai_turn));
        } else {
            text.append(getString(R.string.hand_opponent_turn));
        }
        if ((0 < now.repeatedPly()) && (now.end() == null)) {
            text.append('\n').append(getString(R.string.hand_repetition, now.repeatedPly()));
        }
        return text.toString();
    }
}
