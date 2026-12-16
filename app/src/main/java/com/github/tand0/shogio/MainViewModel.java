package com.github.tand0.shogio;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.github.tand0.shogio.engin.SendListener;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.AbstractTable;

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

    /** 状態管理 (StatusManager) への要求先 */
    private SendListener status;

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

    /** ステータスの設定
     * @param status 状態管理 (StatusManager) への要求先
     */
    public void setStatus(SendListener status) {
        this.status = status;
    }

    /** ステータスの取得
     * @return 状態管理 (StatusManager) への要求先
     */
    public SendListener getStatus() {
        return this.status;
    }
}
