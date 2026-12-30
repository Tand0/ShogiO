package com.github.tand0.shogio;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.AnyThread;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.github.tand0.shogio.engin.EngineRequest;
import com.github.tand0.shogio.engin.HandServer;
import com.github.tand0.shogio.engin.MessageFileRequest;
import com.github.tand0.shogio.engin.SendListener;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.AbstractTable;

import java.io.File;
import java.util.List;

/**
 * メインのビューモデル
 */
public class MainViewModel extends ViewModel {
    /** ログの最大文字数。これを超えたら LOG_TRIM_LENGTH 文字まで、行の単位で古い方を捨てる */
    static final int LOG_MAX_LENGTH = 20000;

    /** ログを捨てた後の文字数の目安 */
    static final int LOG_TRIM_LENGTH = 15000;

    /**
     * ログ (最大 LOG_MAX_LENGTH 文字)
     */
    private final MutableLiveData<String> log = new MutableLiveData<>();

    /** 通信と AI (画面が作られるまでは null)。画面が作り直されても対局を続けられるように、ここに置く */
    private EngineHost engineHost;

    /** 通信と AI の設定
     * @param engineHost 通信と AI
     */
    public void setEngineHost(EngineHost engineHost) {
        this.engineHost = engineHost;
    }

    /** 通信と AI の取得
     * @return 通信と AI (画面が作られるまでは null)
     */
    public EngineHost getEngineHost() {
        return this.engineHost;
    }

    /** モデルを読み込み終わって、接続やエンジンを使えるなら true */
    private final MutableLiveData<Boolean> ready = new MutableLiveData<>(false);

    /** 接続やエンジンを使えるようにする */
    public void setReady() {
        setOrPostValue(this.ready, true);
    }

    /** 接続やエンジンを使えるかの取得
     * @return モデルを読み込み終わっていれば true
     */
    public LiveData<Boolean> getReady() {
        return this.ready;
    }

    /** ファイルの読み書きを、状態管理のスレッドに頼む。終わるのは待たない
     * @param request 読み書きの要求
     */
    public void requestFile(MessageFileRequest<?> request) {
        try {
            getStatus().send(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            appendLog(e.getMessage());
        }
    }

    /** 対局中なら true */
    private final MutableLiveData<Boolean> playing = new MutableLiveData<>(false);

    /** 対局中かの設定
     * @param playing 対局中なら true
     */
    public void setPlaying(boolean playing) {
        setOrPostValue(this.playing, playing);
    }

    /** 対局中かの取得
     * @return 対局中なら true
     */
    public LiveData<Boolean> getPlaying() {
        return this.playing;
    }

    /** 人が指すのを待っている要求 (無ければ null)。画面が作り直されても指せるように、ここに置く */
    private EngineRequest engineRequest;

    /** 人が指すのを待っている要求の設定
     * @param engineRequest 将棋エンジンへの要求 (指し終わった、または待つのをやめた場合は null)
     */
    public void setEngineRequest(EngineRequest engineRequest) {
        this.engineRequest = engineRequest;
    }

    /** 人が指すのを待っている要求の取得
     * @return 将棋エンジンへの要求 (無ければ null)
     */
    public EngineRequest getEngineRequest() {
        return this.engineRequest;
    }

    /** 保存先を選んでもらっている間の棋譜 (無ければ null)。画面が作り直されても残すため、ここに置く */
    private String pendingCsa;

    /** 保存する棋譜の設定
     * @param csa CSA 形式の棋譜 (null なら消す)
     */
    public void setPendingCsa(String csa) {
        this.pendingCsa = csa;
    }

    /** 保存する棋譜の取得
     * @return CSA 形式の棋譜 (無ければ null)
     */
    public String getPendingCsa() {
        return this.pendingCsa;
    }

    /** コピー先のフォルダを選んでもらっている間の、選んだ棋譜 (無ければ null) */
    private List<File> pendingKifu;

    /** コピーする棋譜の設定
     * @param files 棋譜 (null なら消す)
     */
    public void setPendingKifu(List<File> files) {
        this.pendingKifu = files;
    }

    /** コピーする棋譜の取得
     * @return 棋譜 (無ければ null)
     */
    public List<File> getPendingKifu() {
        return this.pendingKifu;
    }

    /** 画面を点けたままにするか。画面が作り直されても続けられるように、ここに置く */
    private boolean keepScreenOn;

    /** 画面を点けたままにするかの設定
     * @param keepScreenOn true なら点けたままにする
     */
    public void setKeepScreenOn(boolean keepScreenOn) {
        this.keepScreenOn = keepScreenOn;
    }

    /** 画面を点けたままにするかの取得
     * @return true なら点けたままにする
     */
    public boolean isKeepScreenOn() {
        return this.keepScreenOn;
    }

    /** 相手の手を入力する対局 (無ければ null)。画面が作り直されても続けられるように、ここに置く */
    private HandServer handServer;

    /** 相手の手を入力する対局を途中から始めるための、CSA 形式の棋譜 (無ければ null) */
    private String handCsa;

    /** 探索の設定 (最大局面数、最大非変化許容、最大探索深さ、最小探索幅)。
     * 最初の値は fragment_setting.xml のスライダーの値と同じ (設定のタブを開かずに対局したとき用) */
    private int[] explorerSetting = {300_000, 25, 4, 20};

    /** 相手の手を入力する対局の設定
     * @param handServer 対局
     */
    public void setHandServer(HandServer handServer) {
        this.handServer = handServer;
    }

    /** 相手の手を入力する対局の取得
     * @return 対局 (無ければ null)
     */
    public HandServer getHandServer() {
        return this.handServer;
    }

    /** 途中から始める棋譜の設定
     * @param handCsa CSA 形式の棋譜
     */
    public void setHandCsa(String handCsa) {
        this.handCsa = handCsa;
    }

    /** 途中から始める棋譜の取得
     * @return CSA 形式の棋譜 (無ければ null)
     */
    public String getHandCsa() {
        return this.handCsa;
    }

    /** 探索の設定を覚える
     * @param explorerSetting 最大局面数、最大非変化許容、最大探索深さ、最小探索幅
     */
    public void setExplorerSetting(int... explorerSetting) {
        this.explorerSetting = explorerSetting;
    }

    /** 探索の設定の取得
     * @return 最大局面数、最大非変化許容、最大探索深さ、最小探索幅
     */
    public int[] getExplorerSetting() {
        return this.explorerSetting;
    }

    /** アプリの画面が終わったら、相手の手を入力する対局と、通信と AI も閉じる */
    @Override
    protected void onCleared() {
        if (handServer != null) {
            handServer.close();
        }
        if (engineHost != null) {
            engineHost.close();
        }
    }

    /**
     * コンストラクタ
     * キャンバス用の手テーブルに初期局面を設定する
     */
    public MainViewModel() {
        this.setOldNewTable(new OldNewTable(null, new Table(null, 0)));
    }
    /**
     * ログを追加する。どのスレッドから呼んでも良い (UIスレッドの外からの場合は UIスレッドに渡す)
     * @param message メッセージ
     */
    @SuppressLint("ThreadConstraint") // UIスレッドかどうかは中で確かめているが、lint には分からない
    @AnyThread
    public void appendLog(String message) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // UIスレッドの内から呼ばれた場合
            appendLogForInner(message);
        } else {
            // UIスレッドの外から呼ばれた場合
            Handler mainHandler = new Handler(Looper.getMainLooper());
            // UIスレッドに入れて無理やり呼ぶ
            mainHandler.post(() -> appendLogForInner(message));
        }
    }

    /**
     * UIスレッド内でログを追加する
     * @param message メッセージ
     */
    private void appendLogForInner(String message) {
        this.log.setValue(appendAndTrim(this.log.getValue(), message));
    }

    /**
     * ログの末尾にメッセージを足し、長すぎたら古い方を捨てる
     * <ul>
     * <li>行の途中では切らない (先頭の行が欠けると、折り返しが変わって表示が揺れる)</li>
     * <li>LOG_MAX_LENGTH 文字を超えたときだけ、LOG_TRIM_LENGTH 文字まで一度に捨てる。
     *     (以前は 1 行足すたびに先頭を少しずつ削っていたので、上限に達した後は
     *     毎回先頭が変わって、ログ画面が上下に振動していた)</li>
     * </ul>
     * @param log 今のログ (null なら空)
     * @param message 足すメッセージ
     * @return 新しいログ
     */
    static String appendAndTrim(String log, String message) {
        String work = ((log == null) ? "" : log) + "\n" + message;
        if (work.length() <= LOG_MAX_LENGTH) {
            return work;
        }
        int start = work.length() - LOG_TRIM_LENGTH;
        final int newLine = work.indexOf('\n', start);
        // 次の改行の後ろから残す。1 行が長すぎて改行が無い場合は、文字数で切る
        if (0 <= newLine) {
            start = newLine + 1;
        }
        return work.substring(start);
    }

    /**
     * ログの取得
     * @return ログ
     */
    public LiveData<String> getLog() {
        return this.log;
    }

    /**
     * 手テーブルのリスト
     */
    private final MutableLiveData<List<? extends AbstractTable>> kifuList = new MutableLiveData<>();

    /** 手テーブルのリストの取得
     * @return 手テーブルのリスト (棋譜)
     */
    public LiveData<List<? extends AbstractTable>> getKifuList() {
        return this.kifuList;
    }

    /** 手テーブルのリストの更新
     *
     * @param kifuList 手テーブルのリスト (棋譜)
     */
    public void updateKifuList(List<? extends AbstractTable> kifuList) {
        setOrPostValue(this.kifuList, kifuList);
    }

    /**
     * 学習結果の手テーブルのリスト
     */
    private final MutableLiveData<List<? extends AbstractTable>> displayMessage = new MutableLiveData<>();

    /** 学習結果の手テーブルのリストの取得
     * @return 評価表示用の手テーブルの応答
     */
    public LiveData<List<? extends AbstractTable>> getDisplayMessage() {
        return this.displayMessage;
    }

    /** 学習結果の手テーブルのリストの更新
     * キャンバスを評価表示モードにして、選択位置を先頭に戻す
     *
     * @param displayMessage 評価表示用の手テーブルの応答
     */
    public void updateDisplayMessage(List<? extends AbstractTable> displayMessage) {
        // 新しい評価リストが来たときだけ評価表示モードにする
        // (オブザーバ側で切り替えると、画面回転時の再通知でも切り替わってしまう)
        this.canvasDisplayMode = 1;
        this.evalTeTablePos = 0;
        setOrPostValue(this.displayMessage, displayMessage);
    }

    /**
     * グラフの現在の位置を、評価の一覧で選んだ局面に合わせる。グラフに無い局面なら動かさない
     * @param table 選んだ局面
     * @param position 一覧の行の位置
     */
    public void selectEvalTeTable(Table table, int position) {
        final int index = findTable(this.displayMessage.getValue(), table, position);
        if (0 <= index) {
            this.evalTeTablePos = index;
        }
    }

    /**
     * リストから局面を探す
     * @param list 手テーブルのリスト (null でもよい)
     * @param table 探す局面
     * @param position 先に確かめる位置 (同じ局面が何度も出るときは、この位置を優先する)
     * @return 見つかった位置 (無ければ -1)
     */
    static int findTable(List<? extends AbstractTable> list, Table table, int position) {
        if (list == null) {
            return -1;
        }
        if ((0 <= position) && (position < list.size()) && list.get(position).table.equals(table)) {
            return position;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).table.equals(table)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 盤に表示している局面から指す手が、棋譜の何手目になるかを求める
     * @param kifu 棋譜の手テーブルのリスト (null でもよい)
     * @param shown 盤に表示している局面 (null でもよい)
     * @return 何手目か (1～)。棋譜に無い局面なら -1
     */
    static int findTurn(List<? extends AbstractTable> kifu, OldNewTable shown) {
        if ((kifu == null) || (shown == null)) {
            return -1;
        }
        // 同じ局面が何度も出るときは、1 つ前の局面も同じ所を優先する
        for (int i = 1; i < kifu.size(); i++) {
            if (kifu.get(i).table.equals(shown.newTable())
                    && kifu.get(i - 1).table.equals(shown.oldTable())) {
                return i + 1;
            }
        }
        final int index = findTable(kifu, shown.newTable(), -1);
        return (index < 0) ? -1 : (index + 1);
    }

    /**
     * リストの最後の局面を盤に表示する (最後の 1 手の移動元と移動先に印が付く)。リストが空なら何もしない
     * @param list 指した順の手テーブルのリスト
     */
    public void showLastTable(List<? extends AbstractTable> list) {
        if (list.isEmpty()) {
            return;
        }
        final Table old = (2 <= list.size()) ? list.get(list.size() - 2).table : null;
        setOldNewTable(new OldNewTable(old, list.getLast().table));
    }

    /** キャンバスの表示モード (0:通常, 1:評価表示) */
    private int canvasDisplayMode = 0;

    /** 評価表示で選択している位置 */
    private int evalTeTablePos = 0;

    /** キャンバスの表示モードの取得
     * @return 表示モード (0:通常, 1:評価表示)
     */
    public int getCanvasDisplayMode() {
        return this.canvasDisplayMode;
    }

    /** キャンバスの表示モードの設定
     * @param canvasDisplayMode 表示モード (0:通常, 1:評価表示)
     */
    public void setCanvasDisplayMode(int canvasDisplayMode) {
        this.canvasDisplayMode = canvasDisplayMode;
    }

    /** 評価表示で選択している位置の取得
     * @return 評価表示で選択している位置 (手テーブルのリストの添字)
     */
    public int getEvalTeTablePos() {
        return this.evalTeTablePos;
    }

    /** 評価表示で選択している位置の設定
     * @param evalTeTablePos 評価表示で選択している位置 (手テーブルのリストの添字)
     */
    public void setEvalTeTablePos(int evalTeTablePos) {
        this.evalTeTablePos = evalTeTablePos;
    }

    /** キャンバス用の手テーブル */
    private final MutableLiveData<OldNewTable> oldNewTable = new MutableLiveData<>();

    /**
     * キャンバス用の手テーブルの設定
     * @param canvasTable 移動前と移動後の局面テーブル
     */
    public void setOldNewTable(OldNewTable canvasTable) {
        setOrPostValue(this.oldNewTable, canvasTable);
    }

    /**
     * LiveData に値を設定する
     * UIスレッドからは setValue() ですぐ反映し、それ以外からは postValue() で UIスレッドに渡す
     * (postValue() は反映が遅れ、連続で呼ぶと最後の値しか届かないため)
     * @param liveData 設定先
     * @param value 値
     * @param <T> 値の型
     */
    private static <T> void setOrPostValue(MutableLiveData<T> liveData, T value) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            liveData.setValue(value);
        } else {
            liveData.postValue(value);
        }
    }

    /**
     * キャンバス用の手テーブルの取得
     * @return 移動前と移動後の局面テーブル
     */
    public LiveData<OldNewTable> getOldNewTable() {
        return this.oldNewTable;
    }

    /** ステータスの取得
     * @return 状態管理 (StatusManager) への要求先
     */
    public SendListener getStatus() {
        return this.engineHost.statusManager();
    }
}
