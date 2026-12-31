package com.github.tand0.shogio;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.DisplayMetrics;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.viewpager2.widget.ViewPager2;

import com.github.tand0.shogio.engin.EngineKifuResponse;
import com.github.tand0.shogio.engin.EngineRequest;
import com.github.tand0.shogio.engin.EngineStop;
import com.github.tand0.shogio.engin.GameRecordResponse;
import com.github.tand0.shogio.engin.GameStateResponse;
import com.github.tand0.shogio.engin.GuiTask;
import com.github.tand0.shogio.engin.HandGame;
import com.github.tand0.shogio.engin.HandServer;
import com.github.tand0.shogio.engin.ConnectionResponse;
import com.github.tand0.shogio.engin.MessageConnectRequest;
import com.github.tand0.shogio.engin.MessageFileRequest;
import com.github.tand0.shogio.engin.MessageManualRequest;
import com.github.tand0.shogio.engin.MessageDisplayResponse;
import com.github.tand0.shogio.engin.MessageRequest;
import com.github.tand0.shogio.engin.SendListener;
import com.github.tand0.shogio.engin.StatusManager;
import com.github.tand0.shogio.tab.AndFragmentAdapter;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableInfo;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Collectors;


/**
 * メインとなるアクティビティ
 */
public class MainActivity extends AppCompatActivity {
    /** ランタイム情報 */
    private final Runtime runtime = Runtime.getRuntime();

    /** ビューモデル */
    private MainViewModel viewModel;

    /** ページャ */
    private ViewPager2 viewPager;

    /** タブレイアウト用のメディエーター */
    private TabLayoutMediator mediator = null;

    /** CSA 取得 ボタン押した処理のランチャー */
    private ActivityResultLauncher<Intent> filePickerLauncher;

    /** 自動で保存した棋譜の取り出しと削除 */
    private KifuExporter kifuExporter;

    /** 棋譜の保存先を選ぶ画面のランチャー */
    private ActivityResultLauncher<String> csaSaveLauncher;

    /**
     * アクティビティの生成
     * 画面の向きに合わせたレイアウトを設定し、タブ、ビューモデル、推論エンジン、
     * データベース、状態管理のスレッドを準備する
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        //
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int layout = (dm.widthPixels < dm.heightPixels) ? R.layout.activity_main : R.layout.activity_main_land;
        //
        EdgeToEdge.enable(this);
        setContentView(layout);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }
        // システムUI、切り欠き、キーボードの分だけ、Viewに余白を設定する
        View mainView = findViewById(R.id.main);
        ScreenInsets.apply(mainView);
        //
        //
        final FragmentManager fragmentManager = getSupportFragmentManager();
        final AndFragmentAdapter adapter = new AndFragmentAdapter(fragmentManager, getLifecycle());
        viewPager = findViewById(R.id.view_pager);
        viewPager.setAdapter(adapter);
        viewPager.setUserInputEnabled(true);
        //
        TabLayout tabs = findViewById(R.id.tab_layout);
        // 新しく登録しなおす
        final TabLayoutMediator.TabConfigurationStrategy str =
                (tab, position) ->
                        tab.setText(this.getResources().getString(adapter.getText(position)));
        mediator = new TabLayoutMediator(tabs, viewPager, str);
        mediator.attach();
        //
        //
        if (viewModel == null) {
            viewModel = new ViewModelProvider(this).get(MainViewModel.class);
        }
        keepScreenOn(viewModel.isKeepScreenOn());  // 対局中に画面が作り直されたとき用
        //
        // 通信と AI は、画面が作り直されても (回転、画面分割など) 続けるため、ビューモデルに置く
        if (viewModel.getEngineHost() == null) {
            viewModel.setEngineHost(new EngineHost(this));
        }
        //
        try {
            // 起動バージョンを表示する
            String name = this.getPackageName();
            PackageManager pm = this.getPackageManager();
            PackageInfo info = pm.getPackageInfo(name, PackageManager.GET_META_DATA);
            viewModel.appendLog("Version:" + info.versionName);
        } catch (PackageManager.NameNotFoundException e) {
            viewModel.appendLog(e.getMessage());
        }
        // アプリケーションが動くかチェック
        MainApplication mainApp = (MainApplication) getApplication();
        int border = mainApp.getInt(PropertyDefine.APP_BORDER, 0);
        viewModel.appendLog("border=" + border);
        //
        // 棋譜の保存先が選ばれたら書き込む
        csaSaveLauncher = registerForActivityResult(new CreateCsaDocument(), this::writeCsa);
        kifuExporter = new KifuExporter(this, viewModel);
        //
        // 独自実装
        filePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        getFilePickerLauncherResult(result.getData()); // 独自実装
                    }
                }
        );
        //
        // 棋譜の共有で起動された場合 (画面の作り直しのときは、もう読んでいる)
        if (savedInstanceState == null) {
            receiveShare(getIntent());
        }
    }

    /** 起動した後で、ほかのアプリから棋譜を共有されたとき
     * @param intent 共有の内容
     */
    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receiveShare(intent);
    }

    /** ほかのアプリから共有された棋譜を読み込む (読んだ後は「CSAファイル読み込み」と同じ)
     * @param intent 共有の内容 (共有でなければ何もしない)
     */
    private void receiveShare(Intent intent) {
        if ((intent == null) || !Intent.ACTION_SEND.equals(intent.getAction())
                || ((intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0)) {
            return;  // 履歴から開き直したときに、前に共有された棋譜を読み直さない
        }
        final Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        if (uri == null) {
            viewModel.appendLog("share: no file");
            return;
        }
        loadCsa(uri);
    }

    /** 相手の手を入力する対局を始める
     * @param config 対局の条件
     */
    public void startHand(HandGame.Config config) {
        final HandServer old = viewModel.getHandServer();
        if (old != null) {
            old.close();
        }
        // 1 手ごとに棋譜を保存する (アプリが止まっても「最後の対局の続き」から始められるように)。
        // 画面が作り直されても使うので、アクティビティではなく ViewModel だけを渡す
        final File dir = getExternalFilesDir("kifu");
        final MainViewModel model = viewModel;
        final HandServer server = new HandServer(
                new HandGame(config, SystemClock::elapsedRealtime),
                game -> requestKifu(model, () -> writeHand(dir, game, model)));
        viewModel.setHandServer(server);
        final Handler handler = new Handler(Looper.getMainLooper());
        server.start(port -> handler.post(this::connectHand), viewModel::appendLog);
    }

    /** 棋譜の保存などを、状態管理のスレッドに頼む (結果は処理の中でログに出す)
     * @param model ビューモデル
     * @param task 処理
     */
    private static void requestKifu(MainViewModel model, Runnable task) {
        model.requestFile(new MessageFileRequest<>(false, Executors.callable(task),
                ignored -> { }, e -> model.appendLog("Save NG e=" + e.getMessage())));
    }

    /** 利用者が選んだファイルの読み書きを、状態管理のスレッドに頼む (結果は処理の中でログに出す)
     * @param model ビューモデル
     * @param task 処理
     */
    private static void requestDocument(MainViewModel model, Runnable task) {
        model.requestFile(new MessageFileRequest<>(true, Executors.callable(task),
                ignored -> { }, e -> model.appendLog("File NG e=" + e.getMessage())));
    }

    /** 相手の手を入力する対局の棋譜を保存する (棋譜のスレッドで呼ぶ)
     * @param dir 保存先のフォルダ (無ければ null)
     * @param game 対局
     * @param model ログの出力先
     */
    private static void writeHand(File dir, HandGame game, MainViewModel model) {
        if (dir == null) {
            model.appendLog("Save NG e=no external storage");
            return;
        }
        try {
            final File file = KifuFolder.save(dir, game.fileName(), game.toCsa());
            if (game.isFinished()) {
                model.appendLog("Save OK file=" + file);
            }
        } catch (IOException e) {
            model.appendLog("Save NG e=" + e.getMessage());
        }
    }

    /** 状態管理 (AI) を、相手の手を入力する対局につなぐ */
    public void connectHand() {
        final HandServer server = viewModel.getHandServer();
        if ((server == null) || (server.port() == 0)) {
            return;
        }
        final int[] setting = viewModel.getExplorerSetting();
        try {
            viewModel.getStatus().send(new MessageConnectRequest(
                    HandServer.HOST, server.port(), "shogio", "hand",
                    false, false, "", "*", false,
                    setting[0], setting[1], setting[2], setting[3]));
        } catch (InterruptedException e) {
            viewModel.appendLog(e.getMessage());
        }
    }

    /** 自動で保存した棋譜のうち、最後のものを読む。終わるのは待たない
     * @param done CSA 形式の棋譜を受け取る処理 (棋譜が無ければ null を渡す。UI スレッドで呼ぶ)
     * @param failed 読めなかったときに、例外を受け取る処理 (UI スレッドで呼ぶ)
     */
    public void readLastCsa(Consumer<String> done, Consumer<Exception> failed) {
        final File dir = getExternalFilesDir("kifu");
        final MainViewModel model = viewModel;
        model.requestFile(new MessageFileRequest<>(false, () -> {
            final File last = KifuFolder.last(dir);
            if (last == null) {
                return null;
            }
            model.appendLog("Load file=" + last);
            //noinspection ReadWriteStringCanBeUsed (Files.readString() は API 36.1 から。KifuFolder.save() と同じ)
            return new String(Files.readAllBytes(last.toPath()), StandardCharsets.UTF_8);
        }, done, failed));
    }

    /** 棋譜の保存先を選ぶ画面。いつも KifuExporter.startFolder() から始める */
    private static final class CreateCsaDocument extends ActivityResultContracts.CreateDocument {
        /** コンストラクタ */
        CreateCsaDocument() {
            super("application/octet-stream");
        }

        /** 保存先を選ぶ画面を開く Intent を作る
         * @param context コンテキスト
         * @param input ファイル名
         * @return Intent
         */
        @NonNull
        @Override
        public Intent createIntent(@NonNull Context context, @NonNull String input) {
            return super.createIntent(context, input)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, KifuExporter.startFolder());
        }
    }

    /** ファイルやフォルダを選ぶ画面を開く。開けるアプリが無い端末では、ログに出すだけにする
     * @param launcher 開く画面
     * @param input 開く画面に渡す値
     * @param model ビューモデル
     * @param <T> 渡す値の型
     */
    public static <T> void launch(ActivityResultLauncher<T> launcher, T input, MainViewModel model) {
        try {
            launcher.launch(input);
        } catch (ActivityNotFoundException e) {
            model.appendLog("File NG e=" + e.getMessage());
        }
    }

    /** 棋譜の保存先を選んでもらって書き込む
     * @param fileName ファイル名
     * @param csa CSA 形式の棋譜
     */
    public void saveCsaAs(String fileName, String csa) {
        viewModel.setPendingCsa(csa);
        launch(csaSaveLauncher, fileName, viewModel);
    }

    /**
     * アクティビティの一時停止 (何もしない)
     */
    @Override
    public void onPause() {
        super.onPause();
    }

    /** 画面が見えるようになったら、状態管理やエンジンからの通知を受け取る */
    @Override
    protected void onStart() {
        super.onStart();
        viewModel.getEngineHost().gui().attach(guiTarget);
    }

    /** 終了処理
     * 通知を受け取るのをやめて、タブのメディエーターを解放する。
     * 通信と AI は、画面を作り直すだけのときは止めない (画面を閉じたときに MainViewModel が止める)
     */
    @Override
    protected void onDestroy() {
        super.onDestroy();
        viewModel.getEngineHost().gui().detach(guiTarget);
        if (mediator != null) {
            mediator.detach();
            mediator = null;
        }
    }

    /**
     * GUIに対する要求を渡すためのリスナの取得
     * @return GUI への通知先
     */
    public SendListener getForGui() {
        return viewModel.getEngineHost().gui();
    }

    /** 状態管理やエンジンからの通知の受け取り口 */
    private final Consumer<Object> guiTarget = this::onGuiMessage;

    /** 状態管理やエンジンからの通知を処理する (UI スレッドで呼ばれる)
     * 要求の型に合わせて、ログ、盤、ビューモデルなどを更新する
     * @param x 要求された処理内容
     */
    private void onGuiMessage(Object x) {
        switch (x) {
            case String s -> {
                viewModel.appendLog(s);
                if (s.equals(StatusManager.NO_GAME_RECORD)) {
                    kifuExporter.showNone();
                }
            }
            case Exception exception -> viewModel.appendLog(exception.getMessage());
            case EngineRequest engineRequest ->
                    viewModel.setEngineRequest(engineRequest);
            case EngineStop ignored -> viewModel.setEngineRequest(null); // 削除
            case OldNewTable table -> viewModel.setOldNewTable(table);
            case Table ignore -> viewModel.appendLog("Got a Table!");
            case TableInfo ignore -> viewModel.appendLog("Got a TableInfo!");
            case List<?> e -> viewModel.appendLog("Got a " + e.getClass().getName());
            case EngineKifuResponse res -> {
                //
                // 移し替える
                List<TableInfo> addTableList =
                        res.displayList().stream().map(y->(TableInfo)y).toList();
                //
                // 対局の始め (1 局面だけ) も、前の対局の最後の局面が残らないように、開始局面を表示する
                viewModel.showLastTable(addTableList);
                //
                viewModel.updateKifuList(addTableList);
                //
            }
            case MessageRequest messageRequest -> {
                try {
                    viewModel.getStatus().send(messageRequest);
                } catch (InterruptedException e) {
                    viewModel.appendLog(
                            "(MessageRequest) Got a " + e.getClass().getName());
                }
            }
            case GameRecordResponse res -> {
                if (res.auto()) {
                    autoSaveCsa(res);
                } else {
                    saveCsaAs(res.fileName(), res.csa());
                }
            }
            case ConnectionResponse res -> keepScreenOn(res.connected());
            case GuiTask res -> res.task().run();
            case EngineHost.Ready ignored -> viewModel.setReady();
            case GameStateResponse res -> {
                if (res.playing()) {
                    viewModel.clearDisplayMessage();  // 新しい対局に、前に評価したグラフを残さない
                }
                viewModel.setPlaying(res.playing());
            }
            case MessageDisplayResponse res -> {
                viewModel.updateDisplayMessage(res.teTableList());
                viewPager.setCurrentItem(4);
            }
            default -> viewModel.appendLog("Got a " + x.getClass().getName());
        }
    }

    /** 画面を消さないようにする。
     * 画面が消えると、通信や思考が止まって対局に負けることがあるので、将棋サーバ
     * (相手の手を入力する対局では、アプリ内の代用サーバ) とつながっている間は点けたままにする
     * @param on true なら点けたままにする、false なら端末の設定に戻す
     */
    private void keepScreenOn(boolean on) {
        viewModel.setKeepScreenOn(on);
        if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /**
     * フラグメントから呼び出してページを切り替えるためのメソッド
     * @param pageIndex 遷移先のページ番号（0から始まるインデックス）
     */
    public void navigateToPage(int pageIndex) {
        if (viewPager != null) {
            // 第2引数を true にするとスライドのアニメーションが付きます。不要なら false にします。
            viewPager.setCurrentItem(pageIndex, true);
        }
    }

    /** オプションメニューの生成
     * @param menu メニュー
     * @return 常に true (メニューを表示する)
     */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }
    /** オプションメニューが選ばれた時の処理
     * @param menuButton 選ばれたメニュー
     * @return 処理した場合は true
     */
    @Override
    public boolean onOptionsItemSelected(MenuItem menuButton){
        int buttonId = menuButton.getItemId();
        return this.action(buttonId) || super.onOptionsItemSelected(menuButton);
    }

    /**
     * ボタンクリックの共通処理
     * @param id ボタンのリソース ID
     * @return 処理した場合は true
     */
    public boolean action(int id) {
        String idString = getIdString(id);
        viewModel.appendLog(idString);
        if (id == R.id.engine_top_of_bad) {
            // 最高に悪い手の表示
            SendListener status = viewModel.getStatus();
            MessageRequest req = new MessageRequest() {
                /** ダメな手の一覧を GUI に表示させる
                 * @param manager 状態管理
                 * @throws InterruptedException 割り込まれた場合
                 */
                @Override
                public void run(StatusManager manager) throws InterruptedException {
                    // ダメだった手の表示
                    MessageDisplayResponse x =
                            new MessageDisplayResponse(
                                    manager.topObBadTeTableSet().stream().toList());
                    manager.forGUI().
                    send(x);
                }
            };
            try {
                status.send(req);
            } catch (InterruptedException e) {
                viewModel.appendLog("action failed e=" + e.getMessage());
                return false;
            }
            return true;
        } else if (id == R.id.engine_clean) {
            viewModel.clearDisplayMessage();  // 前に評価したグラフも消す
            try {
                OldNewTable oldNewTable = new OldNewTable(
                        null, new Table(null,0));
                this.getForGui().send(oldNewTable);
            } catch (InterruptedException e) {
                viewModel.appendLog("Got the error myAction e=" + e.getMessage());
                return false;
            }
            return true;
        } else if (id == R.id.engine_read_csa) {
            return this.readCsa();
        } else if (id == R.id.engine_save_csa) {
            return this.saveCsa();
        } else if (id == R.id.kifu_save_old) {
            kifuExporter.showSave();
            return true;
        } else if (id == R.id.kifu_delete_all) {
            kifuExporter.showDeleteAll();
            return true;
        } else if (id == R.id.action_policy) {
            return jumpUrl(viewModel, PropertyDefine.URL_POLICY);
        } else if (id == R.id.action_report) {
            return jumpUrl(viewModel, PropertyDefine.URL_REPORT);
        } else if (id == R.id.action_oss_license) {
            // OSS ライセンス表示画面へ (ボタンとメニューの両方から来る)
            startActivity(new Intent(this, OssLicenseActivity.class));
            return true;
        } else if (id == R.id.action_show_thread) {
            showThreadStatus();
            viewPager.setCurrentItem(0); // logへ
            return true;
        } else if (id == R.id.action_flipping_horizontal) {
            try {
                OldNewTable oldNewTable = viewModel.getOldNewTable().getValue();
                if (oldNewTable != null) {
                    oldNewTable = new OldNewTable(
                            null, oldNewTable.newTable().flippingHorizontal());
                    this.getForGui().send(oldNewTable);
                } else {
                    return false;
                }
            } catch (InterruptedException e) {
                viewModel.appendLog("Got the error myAction e=" + e.getMessage());
                return false;
            }
            return true;
        } else if (id == R.id.action_flipping_vertical) {
            try {
                OldNewTable oldNewTable = viewModel.getOldNewTable().getValue();
                if (oldNewTable != null) {
                    oldNewTable = new OldNewTable(
                            null,
                            oldNewTable.newTable().flippingVertical());
                    this.getForGui().send(oldNewTable);
                } else {
                    return false;
                }
            } catch (InterruptedException e) {
                viewModel.appendLog("Got the error myAction e=" + e.getMessage());
                return false;
            }
            return true;
        } else if (id == android.R.id.home) {
            finish(); // ひとつ前に戻る
            return true;
        }
        //
        SendListener status = viewModel.getStatus();
        OldNewTable oldNewTableTable = viewModel.getOldNewTable().getValue();
        MessageManualRequest req = new MessageManualRequest(oldNewTableTable, idString,
                MainViewModel.findTurn(viewModel.getKifuList().getValue(), oldNewTableTable));
        try {
            status.send(req);
        } catch (InterruptedException e) {
            viewModel.appendLog("action failed e=" + e.getMessage());
            return false;
        }
        return true;
    }

    /** リソース ID の名前を取得する
     * @param id リソース ID
     * @return リソースの名前 ('/' より後ろ)。見つからない場合は例外のメッセージ
     */
    private String getIdString(int id) {
        String idString;
        try {
            idString = this.getResources().getResourceName(id);
            int index = idString.indexOf('/');
            if (0 <= index) {
                idString = idString.substring(index + 1);
            }
        } catch(android.content.res.Resources.NotFoundException e) {
            return e.getMessage();
        }
        return idString;
    }

    /**
     * URL によるジャンプ
     * @param viewModel ビューモデル
     * @param id URL を持つプロパティの名前 (PropertyDefine の値)
     * @return ブラウザを開けた場合は true
     */
    public boolean jumpUrl(MainViewModel viewModel, String id) {
        MainApplication mainApp = (MainApplication) getApplication();
        String url = mainApp.getString(id, "http://localhost:8080/");
        viewModel.appendLog("url=" + url);
        //
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            // ブラウザが開けない場合の代替処理
            viewModel.appendLog(e.getMessage());
            return false;
        }
        return true;
    }

    /** 棋譜の保存を頼む。状態管理のスレッドが棋譜を作り、GameRecordResponse で返す
     * @return 頼めた場合は true
     */
    private boolean saveCsa() {
        try {
            viewModel.getStatus().send(new MessageRequest() {
                /** 今の対局の棋譜を GUI に送らせる
                 * @param manager 状態管理
                 * @throws InterruptedException 割り込まれた場合
                 */
                @Override
                public void run(StatusManager manager) throws InterruptedException {
                    manager.sendGameRecord(false);
                }
            });
        } catch (InterruptedException e) {
            viewModel.appendLog("action failed e=" + e.getMessage());
            return false;
        }
        return true;
    }

    /** 選ばれた保存先に棋譜を書き込む
     * @param uri 保存先 (やめた場合は null)
     */
    private void writeCsa(Uri uri) {
        final String csa = viewModel.getPendingCsa();
        viewModel.setPendingCsa(null);
        if ((uri == null) || (csa == null)) {
            return;
        }
        final ContentResolver resolver = getApplicationContext().getContentResolver();
        final MainViewModel model = viewModel;
        requestDocument(model, () -> {
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    model.appendLog("Save NG e=cannot open uri=" + uri);
                    return;
                }
                out.write(csa.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {  // 提供側のアプリの都合で RuntimeException にもなる
                model.appendLog("Save NG e=" + e.getMessage());
                return;
            }
            model.appendLog("Save OK uri=" + uri);  // 閉じるときに失敗することもあるので、閉じてから知らせる
        });
    }

    /** 終わった (中断した) 対局の棋譜を、アプリ用のフォルダ (Android/data/.../files/kifu) に残す。
     * 続けて対局すると、「棋譜を保存」で取り出せるのは最後の対局だけになるため。
     * 古い棋譜は KifuFolder.trim() で消す
     * @param res 棋譜
     */
    private void autoSaveCsa(GameRecordResponse res) {
        if (res.csa().contains("\n$EVENT:hand-")) {
            return;  // 相手の手を入力する対局は、writeHand() で 1 手ごとに保存している
        }
        final File dir = getExternalFilesDir("kifu");
        if (dir == null) {
            viewModel.appendLog("Save NG e=no external storage");
            return;
        }
        final MainViewModel model = viewModel;
        requestKifu(model, () -> {
            try {
                model.appendLog("Save OK file=" + KifuFolder.save(dir, res.fileName(), res.csa()));
            } catch (IOException e) {
                model.appendLog("Save NG e=" + e.getMessage());
            }
        });
    }

    /** 棋譜のファイルを選ぶときに見せるファイルの種類 (AndroidManifest.xml の共有の受け付けと合わせること)。
     * 選択画面は拡張子では絞れず、.csa の種類は決まっていないので、付いていそうなものだけにして画像などを外す */
    private static final String[] CSA_MIME_TYPES = {"application/octet-stream", "application/x-csa", "text/*"};

    /** 棋譜のファイルを選ぶときに見せるファイルの種類の取得
     * @return ファイルの種類
     */
    public static String[] csaMimeTypes() {
        return CSA_MIME_TYPES.clone();
    }

    /** CSAファイルの読み込み
     * ファイル選択画面を開く (読み込みは選択後に行う)
     * @return 常に true
     */
    protected boolean readCsa() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, csaMimeTypes());  // 拡張子は loadKifu() で確かめる
        intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, KifuExporter.startFolder());
        //
        launch(filePickerLauncher, intent, viewModel);
        return true;
    }
    /** 棋譜を別スレッドで読み込む。終わるのは待たない。
     * 読み込んだ棋譜は指し手の一覧に表示し、盤は最後の局面にする
     * @param uri 棋譜のファイル (content://...)
     */
    private void loadCsa(Uri uri) {
        final Context context = getApplicationContext();
        final MainViewModel model = viewModel;
        model.appendLog("Loading file now ...");
        requestDocument(model, () -> {
            // ファイル名 (拡張子で csa か db かを判断する) も、提供側のアプリに問い合わせるので、ここで調べる
            final String fileName = getFileNameFromUri(context, uri, model);
            // 読み込みは core の TableDefine.loadKifu() で行う (UnitTest できるように)。
            // ここでは ContentResolver 経由で InputStream を開く関数 (SAF の必須手順) を渡すだけ
            final TableDefine.KifuLoadResult result = TableDefine.loadKifu(
                    fileName, String.valueOf(uri),
                    () -> context.getContentResolver().openInputStream(uri));
            if (result.isOk()) {
                model.updateKifuList(result.tables()); // 指し手側に出す
                if (TableDefine.EXTENSION_CSA.equals(TableDefine.getExtension(fileName))) {
                    // 定跡 (db) は対局の順に並んでいないので、棋譜のときだけ盤を最後の局面にする
                    model.showLastTable(result.tables());
                }
            }
            model.appendLog(result.message());
        });
    }

    /**
     * URIからファイル名（拡張子含む）を取得するメソッド
     *
     * @param context コンテキスト（ActivityやFragmentなど）
     * @param uri 対象のファイルURI (content://...)
     * @param model ログの出力先
     * @return ファイル名（取得失敗時はnull）
     */
    private static String getFileNameFromUri(Context context, Uri uri, MainViewModel model) {
        String fileName = null;

        // URIのスキームが content の場合のみ処理を行う
        if ("content".equals(uri.getScheme())) {

            // try-with-resources を使うことで、Cursor を自動的にクローズ（解放）します
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {

                // カーソルが正常に取得でき、かつ最初のデータに移動できた場合
                if (cursor != null && cursor.moveToFirst()) {

                    // OpenableColumns.DISPLAY_NAME を指定してファイル名が格納されている列のインデックスを取得
                    int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);

                    if (nameIndex != -1) {
                        // 列から文字列（ファイル名）を取り出す
                        fileName = cursor.getString(nameIndex);
                    }
                }
            } catch (Exception e) {
                model.appendLog("getFileNameFromUri error=" + e.getMessage());
            }
        }
        // スキームが file:// の場合のフォールバック（念のため）
        else if ("file".equals(uri.getScheme())) {
            fileName = uri.getLastPathSegment();
        }

        return fileName;
    }

    /**
     * ランチャーがOKだった時の処理を行う
     * @param intent ファイル選択の結果
     */
    protected void getFilePickerLauncherResult(Intent intent) {
        Uri uri = intent.getData();
        if (uri == null) {
            return;
        }
        loadCsa(uri);
    }

    /** メモリやスレッドの状態をログに表示する */
    protected void showThreadStatus() {
        try {
            // 使用中のメモリ量 (バイト)
            long usedMemory = runtime.totalMemory() - runtime.freeMemory();
            // MBに変換する場合
            long usedMemoryMb = usedMemory / 1024 / 1024;
            // JVMが使用可能な最大メモリ量 (これを超えるとOOMが発生)
            long maxMemory = runtime.maxMemory() / 1024 / 1024;
            // 現時点でJVMに割り当てられている総メモリ量
            long totalMemory = runtime.totalMemory() / 1024 / 1024;
            //
            String x = "usedMemory=" + usedMemoryMb + "M\n"
                    + "maxMemory=" + maxMemory + "M\n"
                    + "totalMemory=" + totalMemory + "M";
            getForGui().send(x);
            //
            String string = Thread.getAllStackTraces()
                    .keySet()
                    .stream()
                    .map(t ->
                            String.format(
                                    Locale.JAPAN,
                                    "TName=%s\n",
                                    t.getName()))
                    .sorted() // ソート
                    .collect(Collectors.joining());
            getForGui().send(string);
        } catch (InterruptedException e) {
            // TMPTY
        }
    }
}