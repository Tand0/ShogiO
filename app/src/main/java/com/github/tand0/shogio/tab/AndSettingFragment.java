package com.github.tand0.shogio.tab;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.github.tand0.shogio.MainActivity;
import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.R;
import com.github.tand0.shogio.engin.EngineExplorerMinMax;
import com.github.tand0.shogio.engin.MessageConnectRequest;
import com.github.tand0.shogio.engin.MessageConnectCloseRequest;
import com.github.tand0.shogio.engin.MessageRequest;
import com.github.tand0.shogio.engin.StatusManager;
import com.google.android.material.slider.Slider;

import java.util.List;
import java.util.Set;


/** 設定用のフラグメント
 */
public class AndSettingFragment extends Fragment {
    /** パラメータ保存用の固有文字指定
     * context.getSharedPreferences()で使う
     */
    public static final String APP_SETTING = "app_settings";

    /**
     * パスワードなど、バックアップしない設定の保存先の名前 (context.getSharedPreferences() で使う)。
     * res/xml/data_extraction_rules.xml で、このファイル (app_secret.xml) をバックアップから外している
     */
    public static final String APP_SECRET = "app_secret";

    /** APP_SECRET に保存する設定 (View の ID の名前) */
    public static final Set<String> SECRET_KEYS = Set.of("setting_pass");

    /** ビューモデル */
    private MainViewModel viewModel;

    /** 将棋サーバの IP address */
    private EditText settingIp;

    /** 将棋サーバの IP port */
    private EditText settingPort;

    /** CSA プロトコルのユーザ名を入れる View */
    private EditText settingUser;

    /** CSA プロトコルのパスワードを入れる View */
    private EditText settingPass;

    /** 手差しを許すか用のチェックを入れる View */
    private SwitchCompat settingManual;

    /** CSA拡張モードを使うかチェック View */
    private SwitchCompat settingExtension;

    /** 連続実行を行うための View */
    private SwitchCompat settingLooping;

    /** 学習する最大局面数を入れる View */
    private Slider explorerMaxTableFactory;

    /** 最善手が変わらなかったら終了する回数を入れる View */
    private Slider explorerMaxNoChange;

    /** 読みの深さを入れる View */
    private Slider explorerMaxLevel;

    /** 読みの最大幅を入れる View */
    private Slider explorerMinSon;

    /** IP address のデフォルト値 */
    private static final String IP_DEFAULT = "10.0.2.2";

    /** ゲーム名のデフォルト */
    private static final String GAME_NAME_DEFAULT = "default-1500-0";

    /** ゲーム名のデフォルト (floodgate用) */
    private static final String GAME_NAME_FLOOD_DEFAULT = "floodgate-300-10F";

    /** ゲーム名のデフォルト (ShogiZone 用)。CSA 拡張モードが OFF なので、サーバには送られない */
    private static final String GAME_NAME_SHOGI_ZONE_DEFAULT = "hayazashi-300-2F";


    /** ゲーム名の View */
    private EditText settingGameName;

    /** 先後の view */
    private Spinner settingSpinner;

    /** 将棋サーバの IP port の最小値 */
    static final int PORT_MIN = 1;

    /** 将棋サーバの IP port の最大値 */
    static final int PORT_MAX = 65_534;

    /** 将棋サーバの IP port のデフォルト */
    static final int PORT_DEFAULT = 4081;

    /** LAN 内の機器と通信するための権限 (Android 17 = API 37 で追加された実行時の権限) */
    static final String PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";

    /** ACCESS_LOCAL_NETWORK が必要になる API レベル (Android 17) */
    static final int API_LOCAL_NETWORK = 37;

    /** ACCESS_LOCAL_NETWORK の許可を求める画面の結果を受け取る。
     * 許可されなくても、インターネット上の将棋サーバ (floodgate など) にはつながるので接続は行う
     */
    private final ActivityResultLauncher<String> localNetworkPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    viewModel.appendLog("Local network permission denied (LAN servers are not reachable)");
                }
                connect();
            });

    /**
     * コンストラクタ
     */
    public AndSettingFragment() {
        super(R.layout.fragment_setting);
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
     * 設定用の View を取得し、保存されている設定を読み込む
     * @param view onCreateView() で生成された View
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        //
        ButtonFinder.forEach(view, button -> button.setOnClickListener(this::myAction));
        // モデルを読み込み終わるまでは、接続できないようにする
        viewModel.getReady().observe(getViewLifecycleOwner(),
                ready -> view.findViewById(R.id.setting_connect).setEnabled(ready));
        settingIp = view.findViewById(R.id.setting_ip);
        settingPort = view.findViewById(R.id.setting_port);
        settingUser = view.findViewById(R.id.setting_user);
        settingPass = view.findViewById(R.id.setting_pass);
        settingManual = view.findViewById(R.id.setting_manual);
        settingExtension = view.findViewById(R.id.setting_used_csa_extension);
        settingGameName = view.findViewById(R.id.setting_gamename);
        settingSpinner = view.findViewById(R.id.setting_spinner);
        settingLooping = view.findViewById(R.id.setting_looping);
        explorerMaxTableFactory = view.findViewById(R.id.explorer_max_table_factory);
        explorerMaxTableFactory.addOnChangeListener((x,y,z)->changeExplorer());
        explorerMaxNoChange = view.findViewById(R.id.explorer_max_no_change);
        explorerMaxNoChange.addOnChangeListener((x,y,z)->changeExplorer());
        explorerMaxLevel = view.findViewById(R.id.explorer_max_level);
        explorerMaxLevel.addOnChangeListener((x,y,z)->changeExplorer());
        explorerMinSon = view.findViewById(R.id.explorer_min_son);
        explorerMinSon.addOnChangeListener((x,y,z)->changeExplorer());
        //
        load();
    }

    /** 探索用に変化があるときに呼び出される
     * スライダーの値を探索エンジンに設定する
     */
    private void changeExplorer()  {
        int maxTableFactory = (int) this.explorerMaxTableFactory.getValue();
        int maxNoChange = (int) this.explorerMaxNoChange.getValue();
        int maxLevel = (int) this.explorerMaxLevel.getValue();
        int minSon = (int) this.explorerMinSon.getValue();
        viewModel.setExplorerSetting(maxTableFactory, maxNoChange, maxLevel, minSon);
        try {
            viewModel.getStatus().send(
                    new MessageRequest() {
                        /** 探索エンジンにスライダーの値を設定する
                         * @param manager 状態管理
                         */
                        @Override
                        public void run(StatusManager manager) {
                            // 対局と MCTS のボタンで使うエンジンと、MinMax のボタンで使うエンジンの両方に設定する
                            for (EngineExplorerMinMax e : List.of(manager.explorer(), manager.explorerMinMax())) {
                                e.maxTableFactory(maxTableFactory);
                                e.maxNoChange(maxNoChange);
                                e.maxLevel(maxLevel);
                                e.maxSon(minSon);
                            }
                        }
                    });
        } catch(InterruptedException e) {
            // EMPTY
        }
    }
    /**
     * ボタンがクリックされた時の処理
     * 保存、接続先の切り替え、接続、停止を行う
     * @param v クリックされた View
     */
    public void myAction(View v) {
        if (v instanceof Button) {
            String idString = getIdString(v);
            viewModel.appendLog("Action: " + idString);
            switch (idString) {
                case "setting_save":
                    save();
                    break;
                case "ip_10_0_2_2":
                    setServer(R.string.ip_10_0_2_2, GAME_NAME_DEFAULT, false);
                    break;
                case "ip_wdoor_c_u_tokyo_ac_jp":
                    // floodgate は、CSA 拡張モードの %%GAME でゲーム名を指定する
                    setServer(R.string.ip_wdoor_c_u_tokyo_ac_jp, GAME_NAME_FLOOD_DEFAULT, true);
                    break;
                case "ip_shogizone_com":
                    setServer(R.string.ip_shogizone_com, GAME_NAME_SHOGI_ZONE_DEFAULT, false);
                    this.settingPort.setText(String.valueOf(PORT_DEFAULT));
                    break;
                case "setting_connect":
                    Toast.makeText(requireContext(), idString, Toast.LENGTH_SHORT).show();
                    connectWithPermission();
                    break;
                case "setting_stop":
                    Toast.makeText(requireContext(), idString, Toast.LENGTH_SHORT).show();
                    stop();
                    break;
                case "setting_manual":
                    break; // なにもしない
                default:
                    Toast.makeText(requireContext(), idString, Toast.LENGTH_SHORT).show();
                    break;
            }
        }
    }

    /** 接続先のボタンで、将棋サーバに合わせた値を入れる
     * @param ip IP アドレスの文字列リソースの ID
     * @param gameName ゲーム名
     * @param extension CSA 拡張モードを使うなら true
     */
    private void setServer(@StringRes int ip, String gameName, boolean extension) {
        this.settingIp.setText(ip);
        this.settingGameName.setText(gameName);
        this.settingExtension.setChecked(extension);
    }

    /**
     * フラグメントの再開 (何もしない)
     */
    @Override
    public void onResume() {
        super.onResume();
    }

    /** 設定の画面と保存先
     * @param view 設定の View
     * @param preferences 設定の保存先
     * @param secret バックアップしない設定の保存先
     */
    private record Settings(View view, SharedPreferences preferences, SharedPreferences secret) {
    }

    /** 設定の画面と保存先を取り出す
     * @return 画面と保存先。どれかが使えない (画面が破棄された後など) 場合は null
     */
    private Settings getSettings() {
        final View view = getView();
        if (view == null) {
            return null;
        }
        final SharedPreferences preferences = getSharedPreferences();
        final SharedPreferences secret = getSecretPreferences();
        return ((preferences == null) || (secret == null))
                ? null : new Settings(view, preferences, secret);
    }

    /** ロードする
     * 保存されている設定を View に反映する
     */
    public void load() {
        final Settings settings = getSettings();
        if (settings == null) {
            return;
        }
        moveSecret(settings.preferences(), settings.secret());
        loadApply(settings.preferences(), settings.secret(), settings.view());
    }

    /** 再帰処理
     * View の ID をキーにして、保存されている値を View に設定する
     *
     * @param preferences 設定の保存先
     * @param secret バックアップしない設定の保存先 (SECRET_KEYS の設定に使う)
     * @param view 設定する View (ViewGroup の場合は子供も再帰的に設定する)
     */
    public void loadApply(SharedPreferences preferences, SharedPreferences secret, View view) {
        if (view instanceof EditText editText) {
            String idString = getIdString(view);
            if (idString == null) {
                return;
            }
            String text = editText.getText().toString();
            try {
                text = (isSecret(idString) ? secret : preferences).getString(idString, text);
                editText.setText(text);
                if (isSecret(idString)) {
                    text = "***";
                }
                viewModel.appendLog( "load:" + idString + ": " + text);
            } catch(ClassCastException e) {
                viewModel.appendLog( e.getMessage());
            }
        } else if (view instanceof SwitchCompat sm) {
            String idString = getIdString(view);
            if (idString == null) {
                return;
            }
            boolean checked = sm.isChecked();
            try {
                checked = preferences.getBoolean(idString, checked);
                sm.setChecked(checked);
                viewModel.appendLog( "load:" + idString + ": " + checked);
            } catch(ClassCastException e) {
                viewModel.appendLog( e.getMessage());
            }
        } else if (view instanceof Spinner sm) {
            String idString = getIdString(view);
            if (idString == null) {
                return;
            }
            Object item = sm.getSelectedItem();
            SpinnerAdapter sa = sm.getAdapter();
            if ((item == null) || (sa == null)) {
                return;
            }
            String preferencesText = preferences.getString(idString, item.toString());
            try {
                for (int i = 0 ; i < sa.getCount() ; i++) {
                    Object target = sa.getItem(i);
                    if (preferencesText.equals(target.toString())) {
                        sm.setSelection(i);
                        viewModel.appendLog( "load:" + idString + ": " + preferencesText);
                        break;
                    }
                }
            } catch(ClassCastException e) {
                viewModel.appendLog( e.getMessage());
            }
        } else if (view instanceof ViewGroup vg) {
            for (int i = 0 ; i < vg.getChildCount() ; i++) {
                loadApply(preferences, secret, vg.getChildAt(i));
            }
        }
    }
    /**
     * フラグメントの一時停止 (何もしない)
     */
    @Override
    public void onPause() {
        super.onPause();
    }
    /** 設定の保存先の取得
     * @return 設定の保存先 (コンテキストが無い場合は null)
     */
    protected SharedPreferences getSharedPreferences() {
        Context context = this.getContext();
        if (context == null) {
            viewModel.appendLog("context == null");
            return null;
        }
        return context.getSharedPreferences(APP_SETTING, Context.MODE_PRIVATE);
    }

    /** バックアップしない設定の保存先の取得
     * @return 保存先 (コンテキストが無い場合は null)
     */
    protected SharedPreferences getSecretPreferences() {
        Context context = this.getContext();
        if (context == null) {
            viewModel.appendLog("context == null");
            return null;
        }
        return context.getSharedPreferences(APP_SECRET, Context.MODE_PRIVATE);
    }

    /** バックアップしない設定か
     * @param idString View の ID の名前
     * @return SECRET_KEYS に入っていれば true
     */
    public static boolean isSecret(String idString) {
        return SECRET_KEYS.contains(idString);
    }

    /** 前の版で APP_SETTING に保存したパスワードなどを APP_SECRET に移す (APP_SETTING からは消す)
     * @param preferences 設定の保存先
     * @param secret バックアップしない設定の保存先
     */
    public static void moveSecret(SharedPreferences preferences, SharedPreferences secret) {
        final SharedPreferences.Editor from = preferences.edit();
        final SharedPreferences.Editor to = secret.edit();
        boolean moved = false;
        for (String key : SECRET_KEYS) {
            if (!preferences.contains(key)) {
                continue;
            }
            if (!secret.contains(key)) {
                to.putString(key, preferences.getString(key, ""));
            }
            from.remove(key);
            moved = true;
        }
        if (moved) {
            to.commit();  // 移してから消す (順番を守るため apply ではなく commit)
            from.commit();
        }
    }

    /** 保存する
     * View の値を設定の保存先に書き込む
     */
    public void save() {
        final Settings settings = getSettings();
        if (settings == null) {
            return;
        }
        final SharedPreferences.Editor editor = settings.preferences().edit();
        final SharedPreferences.Editor secretEditor = settings.secret().edit();
        saveApply(editor, secretEditor, settings.view());
        secretEditor.apply();
        editor.apply();
    }

    /** 保存する
     * View の ID をキーにして、View の値をエディタに書き込む
     *
     * @param editor 設定の保存先のエディタ
     * @param secretEditor バックアップしない設定の保存先のエディタ (SECRET_KEYS の設定に使う)
     * @param view 保存する View (ViewGroup の場合は子供も再帰的に保存する)
     */
    public void saveApply(SharedPreferences.Editor editor, SharedPreferences.Editor secretEditor, View view) {
        if (view instanceof EditText editText) {
            String idString = getIdString(view);
            if (idString == null) {
                return;
            }
            String text = editText.getText().toString();
            if (isSecret(idString)) {
                secretEditor.putString(idString, text);
                editor.remove(idString);  // バックアップされる側には残さない
            } else {
                editor.putString(idString, text);
            }
            if (isSecret(idString)) {
                text = "***";
            }
            viewModel.appendLog( "save:" + idString + ": " + text);
        } else if (view instanceof SwitchCompat sm) {
            String idString = getIdString(view);
            if (idString == null) {
                return;
            }
            boolean checked = sm.isChecked();
            editor.putBoolean(idString, checked);
            viewModel.appendLog("save:" + idString + ": " + checked);
        } else if (view instanceof Spinner sm) {
            String idString = getIdString(view);
            if (idString == null) {
                return;
            }
            Object item = sm.getSelectedItem();
            if (item == null) {
                return;
            }
            editor.putString(idString, item.toString());
            viewModel.appendLog("save:" + idString + ": " + item);
        } else if (view instanceof ViewGroup vg) {
            for (int i = 0 ; i < vg.getChildCount() ; i++) {
                saveApply(editor, secretEditor, vg.getChildAt(i));
            }
        }
    }

    /**
     * View から View の ID の文字列を取得する
     * @param view 対象の View
     * @return View の ID の名前 ('/' より後ろ)
     */
    private String getIdString(View view) {
        String idString = null;
        try {
            idString = view.getResources().getResourceName(view.getId());
            int index = idString.indexOf('/');
            if (0 <= index) {
                idString = idString.substring(index + 1);
            }
        } catch(android.content.res.Resources.NotFoundException e) {
            viewModel.appendLog(e.getMessage());
        }
        return idString;
    }

    /** LAN 内の機器と通信する権限 (ACCESS_LOCAL_NETWORK) を確認してから接続する。
     * Android 17 (API 37) 以降は、この権限が無いと 10.0.2.2 や 192.168.x.x などの
     * LAN 内の将棋サーバにつながらない (送信が Operation not permitted で止められる)。
     * まだ許可されていなければ許可を求め、結果を受け取ってから接続する
     */
    private void connectWithPermission() {
        if ((Build.VERSION.SDK_INT >= API_LOCAL_NETWORK)
                && (ContextCompat.checkSelfPermission(requireContext(), PERMISSION_ACCESS_LOCAL_NETWORK)
                        != PackageManager.PERMISSION_GRANTED)) {
            localNetworkPermissionLauncher.launch(PERMISSION_ACCESS_LOCAL_NETWORK);
            return; // 許可の結果を受け取ったところで接続する
        }
        connect();
    }

    /** 入力された IP port を数にする
     * @param text 入力された文字 (空なら PORT_DEFAULT)
     * @return IP port (PORT_MIN ～ PORT_MAX でない場合や、数でない場合は -1)
     */
    static int parsePort(String text) {
        final String value = text.trim();
        if (value.isEmpty()) {
            return PORT_DEFAULT;
        }
        try {
            final int port = Integer.parseInt(value);
            return ((PORT_MIN <= port) && (port <= PORT_MAX)) ? port : -1;
        } catch (NumberFormatException e) {
            return -1;  // int に入らない大きな数など
        }
    }

    /** 状態管理へ接続を要求する
     * 保存されている設定から接続用データを作って送る
     */
    private void connect() {
        SharedPreferences preferences = getSharedPreferences();
        if (preferences == null) {
            return;
        }
        final String defaultLogin = "tand0.shogio"; // ユーザー名とパスワードの既定値 (アプリ名)
        String ip = this.settingIp.getText().toString();
        ip = ip.isEmpty() ? IP_DEFAULT : ip;
        final int port = parsePort(this.settingPort.getText().toString());
        if (port < 0) {
            // 使えない番号のまま接続すると失敗するので、入力欄に知らせて接続しない
            final String error = getString(R.string.setting_port_error, PORT_MIN, PORT_MAX);
            this.settingPort.setError(error);
            this.settingPort.requestFocus();
            viewModel.appendLog(error);
            return;
        }
        this.settingPort.setError(null);
        String user = this.settingUser.getText().toString();
        user = user.isEmpty() ? defaultLogin : user;
        String pass = this.settingPass.getText().toString();
        pass = pass.isEmpty() ? defaultLogin : pass;
        boolean manualMode = this.settingManual.isChecked();
        boolean extensionMode = this.settingExtension.isChecked();
        boolean loopingMode = this.settingLooping.isChecked();
        int maxTableFactory = (int) this.explorerMaxTableFactory.getValue();
        int maxNoChange = (int) this.explorerMaxNoChange.getValue();
        int maxLevel = (int) this.explorerMaxLevel.getValue();
        int minSon = (int) this.explorerMinSon.getValue();
        String gameName = this.settingGameName.getText().toString();
        if (gameName.isEmpty()) {
            if (ip.equals(this.getResources().getString(R.string.ip_wdoor_c_u_tokyo_ac_jp))) {
                gameName = GAME_NAME_FLOOD_DEFAULT;
            } else {
                gameName = GAME_NAME_DEFAULT;
            }
        }
        String spinner;
        Object item = settingSpinner.getSelectedItem();
        if (item != null) {
            spinner = item.toString();
            if (spinner.isEmpty()) {
                spinner = "*";
            }
        } else {
            spinner = "*";
        }
        // スペースを取らないとエラーになる
        user = user.replaceAll("\\s", "");
        pass = pass.replaceAll("\\s", "");
        try {
            viewModel.getStatus().send(
                    new MessageConnectRequest(
                        ip,
                        port,
                        user,
                        pass,
                        manualMode,
                        extensionMode,
                        gameName,
                        spinner,
                        loopingMode,
                        maxTableFactory,
                        maxNoChange,
                        maxLevel,
                        minSon));
        } catch (InterruptedException e) {
            viewModel.appendLog(e.getMessage());
        }
        //
        // 親Activityを取得
        if (getActivity() instanceof MainActivity mainActivity) {

            // Log表示へ遷移させる
            mainActivity.navigateToPage(0);
        }
    }

    /** 状態管理へ切断を要求する
     * 切断後、ログのタブに切り替える
     */
    private void stop() {
        try {
            viewModel.getStatus().send(
                    new MessageConnectCloseRequest());
        } catch (InterruptedException e) {
            viewModel.appendLog(e.getMessage());
        }
        // 親Activityを取得
        if (getActivity() instanceof MainActivity mainActivity) {
            // Log表示へ遷移させる
            mainActivity.navigateToPage(0);
        }
    }
}