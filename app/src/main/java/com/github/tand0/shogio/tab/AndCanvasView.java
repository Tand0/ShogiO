package com.github.tand0.shogio.tab;

import static com.github.tand0.shogio.util.TableDefine.B_MAX;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStoreOwner;
import androidx.lifecycle.ViewTreeLifecycleOwner;
import androidx.lifecycle.ViewTreeViewModelStoreOwner;

import com.github.tand0.shogio.MainViewModel;
import com.github.tand0.shogio.engin.EngineManual;
import com.github.tand0.shogio.engin.EngineRequest;
import com.github.tand0.shogio.engin.EngineResponse;
import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.engin.HandMoves;
import com.github.tand0.shogio.engin.HandServer;
import com.github.tand0.shogio.R;

import java.util.List;

/**
 * 局面情報の view
 */
public class AndCanvasView extends View {

    /** ペイント情報 */
    private final Paint paint = new Paint();

    /** 移動前の X 位置 */
    private float newX = -200.0f;

    /** 移動前の Y 位置 */
    private float newY = -200.0f;

    /** 移動後の X 位置 */
    private float oldX = -200.0f;

    /** 移動後の Y 位置 */
    private float oldY = -200.0f;

    /** 画面の大きさの最大値：x軸 */
    private float xMax;

    /** 画面の大きさの最大値：y軸 */
    private float yMax;

    /** X 軸の最大値 */
    private static float xRMax = 14f;

    /** Y 軸の最大値 */
    private static final float yRMax = 10f;

    /** 成るかフラグ */
    private boolean isPromoteFlag = true;

    /** エンジンへの要求 */
    private EngineRequest engineRequest = null;

    /** evalTeTable 情報 */
    private List<? extends AbstractTable> displayResponse = null;

    /**
     * コンストラクタ
     * @param context コンテキスト
     */
    public AndCanvasView(Context context) {
        this(context, null);
    }

    /** コンストラクタ
     *
     * @param context コンテキスト
     * @param attrs レイアウト XML で指定された属性
     */
    public AndCanvasView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * View がウィンドウに追加された時の処理 (最初の onDraw() より前に呼ばれる)
     * キャンバス用の手テーブルと、評価表示用の手テーブルの応答を監視する
     */
    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        //
        LifecycleOwner lifecycleOwner = ViewTreeLifecycleOwner.get(this);
        if (lifecycleOwner == null) {
            return;
        }
        // ここでUIの更新を行う（例: invalidate() や setText() など）
        // lifecycleOwner(Activity) に紐づけるので、破棄時に自動で解除される
        MainViewModel viewModel = getViewModel();
        if (viewModel != null) {
            viewModel.getOldNewTable().observe(lifecycleOwner, this::updateCanvasTeTable);
            viewModel.getDisplayMessage().observe(lifecycleOwner, this::updateDisplayResponse);
        }
    }

    /**
     * View Modelの取得
     * @return ビューモデル (取得できない場合は null)
     */
    protected MainViewModel getViewModel() {
        MainViewModel viewModel = null;
        // 親のActivityやFragmentのOwnerを取得
        ViewModelStoreOwner owner = ViewTreeViewModelStoreOwner.get(this);
        if (owner != null) {
            // ViewModelを取得
            viewModel = new ViewModelProvider(owner).get(MainViewModel.class);
        }
        return viewModel;
    }

    /**
     * 表示モードの取得 (画面回転でも保持するため ViewModel に持たせる)
     * @return 表示モード (0:通常, 1:評価表示)
     */
    private int getDisplayMode() {
        MainViewModel viewModel = getViewModel();
        return (viewModel == null) ? 0 : viewModel.getCanvasDisplayMode();
    }

    /**
     * 表示モードの設定
     * @param displayMode 表示モード (0:通常, 1:評価表示)
     */
    private void setDisplayMode(int displayMode) {
        MainViewModel viewModel = getViewModel();
        if (viewModel != null) {
            viewModel.setCanvasDisplayMode(displayMode);
        }
    }

    /**
     * evalTeTable の指定位置の取得 (画面回転でも保持するため ViewModel に持たせる)
     * @return 評価表示で選択している位置 (手テーブルのリストの添字)
     */
    private int getEvalTeTablePos() {
        MainViewModel viewModel = getViewModel();
        return (viewModel == null) ? 0 : viewModel.getEvalTeTablePos();
    }

    /**
     * evalTeTable の指定位置の設定
     * @param evalTeTablePos 評価表示で選択している位置 (手テーブルのリストの添字)
     */
    private void setEvalTeTablePos(int evalTeTablePos) {
        MainViewModel viewModel = getViewModel();
        if (viewModel != null) {
            viewModel.setEvalTeTablePos(evalTeTablePos);
        }
    }

    /**
     * 描画
     * 盤面を描き、評価表示モードの場合はグラフも描く
     * @param canvas 描画先のキャンバス
     */
    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        //
        xMax = (float)getWidth();
        yMax = (float)getHeight();
        int displayMode = getDisplayMode();
        xRMax = (displayMode != 1) ? 14.0f : 18.0f;
        if (xMax / xRMax < yMax / yRMax) {
            yMax = xMax * yRMax / xRMax;
        } else {
            xMax = yMax * xRMax / yRMax;
        }
        //
        this.onDrawTable(canvas);
        //
        if ((displayMode == 1)
                && (this.displayResponse != null)) {
            this.onDrawGraph(canvas);
        }
    }
    /**
     * メイン画面の表示
     * @param canvas 描画先のキャンバス
     */
    protected void onDrawTable(@NonNull Canvas canvas) {
        paint.setStrokeWidth(2);
        //
        if ((-100 <= newX) && (-100 <= newY)) {
            // 打つ元を決める
            paint.setColor(Color.CYAN);
            paint.setStyle(Paint.Style.FILL);
            float xPos = xMax * (2 + (8 - newX)) / xRMax;
            float yPos = yMax * (1 + newY) / yRMax;
            canvas.drawRect(
                    xPos, yPos,
                    xPos + xMax / xRMax, yPos + yMax / yRMax, paint);
        }
        if ((-100 <= oldX) && (-100 <= oldY)) {
            // 打つ先を決める
            paint.setColor(Color.LTGRAY);
            paint.setStyle(Paint.Style.FILL);
            float xPos = xMax * (2 + (8 - oldX)) / xRMax;
            float yPos = yMax * (1 + oldY) / yRMax;
            canvas.drawRect(
                    xPos, yPos,
                    xPos + xMax / xRMax, yPos + yMax / yRMax, paint);
        }
        //
        // 枠線を引く
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        for (int x = 2 ; x < 12 ; x++) {
            canvas.drawLine(
                    xMax * x / xRMax, yMax / yRMax,
                    xMax * x / xRMax, yMax, paint);
        }
        for (int y = 1 ; y < 11 ; y++) {
            canvas.drawLine(
                    xMax * 2 / xRMax, yMax * y / yRMax,
                    xMax * 11 / xRMax, yMax * y / yRMax, paint);
        }
        //
        float size = Math.min(xMax /xRMax , yMax /yRMax);
        paint.setColor(Color.BLACK);
        paint.setTextSize(size - 4);
        String[] num = {"９", "８", "７", "６", "５", "４", "３", "２", "１"};
        for (int x = 0 ; x < num.length ; x++) {
            canvas.drawText(num[x], (xMax * (x + 2)) / xRMax, yMax * 1 / yRMax -8, paint);
        }
        String[] kanStr = {"一", "二", "三", "四", "五", "六", "七", "八", "九"};
        for (int y = 0 ; y < kanStr.length ; y++) {
            canvas.drawText(kanStr[y], (xMax * 11) / xRMax, yMax * (2+y) / yRMax -8, paint);
        }
        //
        canvas.drawText(isPromoteFlag ? "成" : "不", 0, yMax * 10 / yRMax -8, paint);
        //
        canvas.drawText("" + getDisplayMode(), xMax / xRMax, yMax * 10 / yRMax -8, paint);
        //
        MainViewModel viewModel = this.getViewModel();
        if (viewModel == null) {
            return; // view モデルが無いので処理できない
        }
        OldNewTable oldNewTable = viewModel.getOldNewTable().getValue();
        if (oldNewTable == null) {
            return; // tableが無いので置かなくてよい
        }
        canvas.drawText(oldNewTable.newTable().getSide() == 0 ? "先手" : "後手", 0, yMax * 9 / yRMax -8, paint);
        //
        //
        paint.setColor(Color.BLACK);
        for (byte y = TableDefine.pP ; y < TableDefine.pK ; y++) {
            int piece0 = oldNewTable.newTable().getTegoma(y,0);
            int piece1 = oldNewTable.newTable().getTegoma(y,1);
            // 先手側
            if (piece0 != 0) {
                canvas.drawText(Table.getKomaToKanji(y) + piece0, (xMax * 12) / xRMax, yMax * (3 + y) / yRMax - 8, paint);
            }
            // 後手側
            if (piece1 != 0) {
                canvas.drawText(Table.getKomaToKanji(y) + piece1, 0, yMax * (1 + y) / yRMax - 8, paint);
            }
        }
        // 先手の局面描写
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        onDrawTableOne(canvas, oldNewTable.newTable(), 0, size, xMax, yMax);
        // 後手の局面描写
        canvas.save(); // 画面の反転の保存
        canvas.rotate(180f, xMax/2, yMax/2); // 反転
        onDrawTableOne(canvas, oldNewTable.newTable(), 1, size, xMax, yMax);
        canvas.restore(); // 反転戻し
    }

    /** テーブルを描く
     *
     * @param canvas 描画先のキャンバス
     * @param table 局面テーブル
     * @param senGo 手番 (0:先手, 1:後手)
     * @param size フォントサイズ
     * @param xMax 描画範囲の幅
     * @param yMax 描画範囲の高さ
     */
    protected void onDrawTableOne(Canvas canvas, Table table, int senGo, float size, float xMax, float yMax) {
        long[] board = new long[2];
        table.getBitboard(board, senGo);
        int pos = -1;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            final byte koma = table.getKoma(pos);
            if ((Table.isSideKoma(koma) == senGo) && (koma != 0)) { // 後手で空白除く
                if (!Table.isNariKoma(koma)) {
                    paint.setColor(Color.BLACK); // 成ってない
                } else {
                    paint.setColor(Color.RED); // 成っている
                }
                paint.setTextSize(size - 4);
                final int y = pos / TableDefine.B_MAX;
                final int x = pos % TableDefine.B_MAX;
                final String kanji = Table.getKomaToKanji(koma);
                onDrawTableKoma(canvas, kanji, senGo, x, y, size, xMax, yMax);
            }
        }
    }

    /**
     * コマ１個分の描写
     * @param canvas 描画先のキャンバス
     * @param kanji 出力する文字 (コマの漢字)
     * @param senGo 手番 (0:先手, 1:後手。後手は盤面を反転した位置に描く)
     * @param x 盤面の x 位置
     * @param y 盤面の y 位置
     * @param size フォントサイズ
     * @param xMax 描画範囲の幅
     * @param yMax 描画範囲の高さ
     */
    public void onDrawTableKoma(Canvas canvas, String kanji, int senGo, int x, int y, float size, float xMax, float yMax) {
        if (1 < kanji.length()) {
            paint.setTextSize((size / 2) - 4);
        } else {
            paint.setTextSize(size - 4);
        }
        if (senGo == 0) {
            canvas.drawText(kanji, xMax * (10 - x) / xRMax, yMax * (y + 2) / yRMax - 8, paint);
        } else {
            canvas.drawText(kanji, xMax * (x + xRMax - 11) / xRMax, yMax * (9 - y) / yRMax - 8, paint);
        }
    }

    /**
     * サブ画面の表示 (評価値のグラフ)
     * @param canvas 描画先のキャンバス
     */
    protected void onDrawGraph(@NonNull Canvas canvas) {
        paint.setStrokeWidth(2);
        paint.setColor(Color.WHITE); // 塗りつぶす色
        paint.setStyle(Paint.Style.FILL); // 塗りつぶしモードに設定
        float x0 = xMax * 14 / xRMax;
        float xMax = (float) getWidth();
        float y0 = yMax / yRMax;
        float yMax = (float) getHeight();
        //
        // グラフを白く塗る
        canvas.drawRect(x0, 0f, xMax, yMax, paint);
        //
        // ボタン部分の線を轢く
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x0, y0, xMax, y0, paint);
        //
        // 中央の線を引く
        float xCenter = ((xMax - x0)/2) + x0;
        canvas.drawLine(xCenter, 0f, xCenter, yMax, paint);
        //
        // 現在の pos の位置 (横線は棒の後に引く)
        int iMax = this.displayResponse.size();
        float yPos = (getEvalTeTablePos() * (yMax - y0) / iMax) + y0;
        //
        // 評価値を棒グラフで表示する (1 手ごとに、中央の線から評価値まで横向きの棒を描く)
        paint.setStyle(Paint.Style.FILL);
        final float barHeight = (yMax - y0) / iMax;
        final float gap = (barHeight >= 3f) ? 1f : 0f;  // 棒が太いときだけ隙間を空けて見分けやすくする
        float eval = 0.5f;
        for (int i = 0 ; i < iMax; i++) {
            AbstractTable addTable = this.displayResponse.get(i);
            if (addTable instanceof DatabaseTable x) {
                eval = DatabaseTable.getWinLosToRate(x.win, x.los);
            } else if (addTable instanceof MinMaxEvalTable x) {
                eval = x.eval;
            }
            // 詰みの値 (±10) などが来ても、グラフの外にはみ出さないようにする
            final float x1 = Math.clamp(eval, 0f, 1f) * (xMax - x0) + x0;
            final float top = (i * barHeight) + y0;
            // 先手が良い (中央より右) は赤、後手が良い (中央より左) は青
            paint.setColor((xCenter <= x1) ? Color.RED : Color.BLUE);
            canvas.drawRect(Math.min(xCenter, x1), top + gap,
                    Math.max(xCenter, x1), top + barHeight - gap, paint);
        }
        //
        // 現在の pos の横線を、棒に隠れないように最後にもう一度引く
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Color.GREEN);
        canvas.drawLine(x0, yPos, xMax, yPos, paint);
    }

    /**
     * クリック時の処理 (アクセシビリティ対応のために onTouchEvent() から呼ぶ)
     *
     * @return OnClickListener が設定されていて呼び出した場合は true
     */
    @Override
    public boolean performClick() {
        return super.performClick();
    }

    /**
     * タッチされた時の処理
     * 評価表示モードの場合はグラフの位置を選び、それ以外は移動元と移動先を選んでコマを指す
     *
     * @param event タッチイベント
     * @return 処理した場合は true
     */
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_DOWN) {
            return super.onTouchEvent(event);
        }
        MainViewModel viewModel = this.getViewModel();
        if (getDisplayMode() == 1) {
            float xL = ((int) (-event.getX() * xRMax / xMax)) + 2 + 8;
            float yL = ((int) (event.getY() * yRMax / yMax)) - 1;
            //
            if ((xL <= -4.0f)
                    && (this.displayResponse != null)
                    && (!this.displayResponse.isEmpty())) {
                int max = this.displayResponse.size();
                int evalTeTablePos = getEvalTeTablePos();
                if (yL <= -1.0f) {
                    // ボタンを押した
                    if (-5.0f <= xL) {
                        evalTeTablePos = Math.max(0, evalTeTablePos - 1);
                    } else {
                        evalTeTablePos = Math.clamp(evalTeTablePos + 1, 0, max);
                    }
                } else {
                    // テーブル線に手を入れた
                    evalTeTablePos = (int)
                            (max * (event.getY() - (yMax / yRMax))
                                    / (getHeight() - (yMax / yRMax)));
                }
                viewModel.appendLog("pos=" + evalTeTablePos + " max=" + max);
                evalTeTablePos = max <= evalTeTablePos ? max - 1 : evalTeTablePos;
                evalTeTablePos = evalTeTablePos -2;
                // 0 や 1 のときに -2 すると負になり get() で例外になるので 0 で止める
                evalTeTablePos = Math.max(0, evalTeTablePos);
                setEvalTeTablePos(evalTeTablePos);
                AbstractTable newTable = this.displayResponse.get(evalTeTablePos);
                OldNewTable oldNewTable = new OldNewTable(null, newTable.table);
                viewModel.setOldNewTable(oldNewTable);
                invalidate();
                return true;
            }
        }
        OldNewTable oldNewTable = viewModel.getOldNewTable().getValue();
        if (oldNewTable == null) {
            return false;
        }
        int tableTurn = -1;
        List<? extends AbstractTable> x = viewModel.getKifuList().getValue();
        if (x != null) {
            tableTurn = x.size();
        }
        performClick();
        //
        final HandServer hand = viewModel.getHandServer();
        final boolean isHand = (hand != null) && !hand.game().isFinished();
        if (isHand) {
            // 相手の手を入力する対局: 相手の手番のときだけ、今の局面で駒を動かせる
            // (AI の手番に触っても、AI の指し手には影響しない)
            final Table now = hand.game().table();
            if (!oldNewTable.newTable().equals(now)) {
                viewModel.setOldNewTable(new OldNewTable(null, now));  // 前の局面を見ていたら、今の局面に戻す
                clearXY();
                invalidate();
                return true;
            }
            if (!hand.game().isOpponentTurn()) {
                clearXY();
                invalidate();
                return true;
            }
            if ((-100 < newX) && (-100 < oldX)) {
                clearXY();  // 直前の手の色を消すだけで終わらせず、このタッチから駒を選べるようにする
            }
        }
        //
        if ((-100 < newX) && (-100 < oldX)) {
            clearXY(); // 両方に値が入っていたらクリアする
        } else {
            // 値を取得する
            oldX = newX;
            oldY = newY;
            newX = ((int) (-event.getX() * xRMax / xMax)) + 2 + 8;
            newY = ((int) (event.getY() * yRMax / yMax)) - 1;
            int newPos = ((int) newX) + ((int) newY) * B_MAX;
            //
            if ((newX == 10) && (newY == 8)) {
                isPromoteFlag = !isPromoteFlag;
                clearXY(); // クリアする
            } else if ((newX == 9) && (newY == 8)) {
                // 表示モードを替える
                setDisplayMode((getDisplayMode() + 1) % 2);
                clearXY(); // クリアする
            } else if (((oldX == newX) && (oldY == newY))
                    || (newX == -1)
                    || (newX == -3)
                    || (newX == 9)
                    || (newY == -1) ) {
                clearXY();
            } else if (oldX < -100) {
                // x0 のみ設定されているとき
                //
                int mySide = oldNewTable.newTable().getSide();
                if (newX == 10) { // 後手の手のコマ
                    byte piece = (byte)(newY + 1);
                    if ((mySide == 0) || (oldNewTable.newTable().getTegoma(piece,mySide) <= 0)) {
                        newX = -200.0f;
                        newY = -200.0f;
                    }
                } else if (newX == -2) { // 先手の手のコマ
                    byte piece = (byte)(newY - 1);
                    if ((mySide != 0) || (oldNewTable.newTable().getTegoma(piece,mySide) <= 0)) {
                        newX = -200.0f;
                        newY = -200.0f;
                    }
                } else {
                    // 局面上から選択する
                    byte piece = oldNewTable.newTable().getKoma(newPos);
                    if ((piece == TableDefine.pNull)
                            || (Table.isSideKoma(piece) != mySide)) {
                        // 空白 or 持ちコマでない
                        newX = -200.0f;
                        newY = -200.0f;
                    }
                }
            } else {
                // x0, x1 とも設定されているとき
                if ((0 <= newX) && (newX < 9) && (0 <= newY) && (newY <= 9)) {
                    // 局面上から選択する
                    int mySide = oldNewTable.newTable().getSide();
                    byte piece = oldNewTable.newTable().getKoma(newPos);
                    if ((piece != TableDefine.pNull)
                            && (Table.isSideKoma(piece) == mySide)) {
                        // 空白 or 持ちコマでない
                        newX = -200.0f;
                        newY = -200.0f;
                    } else {
                        //
                        int targetX1 = (int) oldX;
                        int targetY1 = (int) oldY;
                        if (oldX == 10) { // 後手の手のコマ
                            piece = (byte)(oldY + 1);
                            targetX1 = TableDefine.BEAT;
                            targetY1 = TableDefine.BEAT;
                        } else if (oldX == -2) { // 先手の手のコマ
                            piece = (byte) (oldY - 1);
                            targetX1 = TableDefine.BEAT;
                            targetY1 = TableDefine.BEAT;
                        } else {
                            piece = oldNewTable.newTable().getKoma(targetX1 + targetY1*B_MAX);
                        }
                        //
                        if (isHand) {
                            askHandMove(hand, oldNewTable.newTable(), piece, targetX1, targetY1,
                                    (int) newX, (int) newY);
                            clearXY();
                            invalidate();
                            return true;
                        }
                        //
                        // 成りを考えないとまずい……
                        boolean promoteYes = false;
                        boolean promoteNot = false;
                        //
                        for (AbstractTable child : oldNewTable.newTable().createChild()) {
                            int te = oldNewTable.newTable().getNewTe(child.table);
                            int oldY = Table.changeTeToOldY(te);
                            int oldX = Table.changeTeToOldX(te);
                            int newY = Table.changeTeToNewY(te) ;
                            int newX = Table.changeTeToNewX(te);
                            byte oldPiece = Table.changeTeToKoma(te);
                            if ((targetX1 == oldX)
                                    && (targetY1 == oldY)
                                    && ((int) this.newX == newX)
                                    && ((int) this.newY == newY)
                                    && (Table.getKomaOnly(oldPiece) == Table.getKomaOnly(piece))) {
                                if (!Table.isNariKoma(oldPiece)) {
                                    promoteNot = true;
                                } else {
                                    promoteYes = true;
                                }
                            }
                            if (promoteNot && promoteYes) {
                                break;
                            }
                        }
                        if (promoteNot || promoteYes) {
                            // ヒットした
                            if (promoteNot && promoteYes) {
                                // 不成も成りも選択できる場合は 成るか？フラグにする
                                promoteYes = isPromoteFlag;
                            }
                            piece = promoteYes ? Table.addNariKoma(piece) : piece;
                            piece = promoteYes ? Table.addNariKoma(piece) : piece;
                            int te = Table.changeTeToInt(
                                    piece, targetX1, targetY1, (int) newX, (int) newY);
                            Table nextTable = new Table(oldNewTable.newTable(), te);
                            if (engineRequest != null) {
                                EngineResponse res = new EngineResponse(
                                        tableTurn,
                                        oldNewTable.newTable(), nextTable, EngineManual.class,
                                        null, 0.5f);
                                try {
                                    engineRequest.forResult().send(res);
                                } catch (InterruptedException e) {
                                    // EMPTY
                                }
                                engineRequest = null;
                            } else {
                                // 手動でテーブル更新
                                viewModel.setOldNewTable(
                                        new OldNewTable(
                                            oldNewTable.newTable(),
                                            new Table(oldNewTable.newTable(), te)));
                            }
                        } else {
                            clearXY();
                        }
                    }
                } else {
                    clearXY();
                }
            }
        }
        //
        viewModel.appendLog("now x0=" + newX + " y0=" + newY + " x1=" + oldX + " y1=" + oldY);
        // 更新
        invalidate();
        //
        return true;
    }

    /** 相手の手を入力する対局で、選ばれた手を確かめてから指す。
     * 成りと不成の両方があれば、先に選んでもらう。確定した手は取り消せない
     * @param hand 対局
     * @param table 今の局面
     * @param piece 動かす駒
     * @param fromX 移動元の x 位置 (打つ場合は BEAT)
     * @param fromY 移動元の y 位置 (打つ場合は BEAT)
     * @param toX 移動先の x 位置
     * @param toY 移動先の y 位置
     */
    private void askHandMove(HandServer hand, Table table, byte piece, int fromX, int fromY, int toX, int toY) {
        final List<String> moves = HandMoves.legal(table).stream().filter(move -> {
            final int te = Table.changeTeStringToInt(move);
            return (Table.changeTeToOldX(te) == fromX) && (Table.changeTeToOldY(te) == fromY)
                    && (Table.changeTeToNewX(te) == toX) && (Table.changeTeToNewY(te) == toY)
                    && (Table.getKomaOnly(Table.changeTeToKoma(te)) == Table.getKomaOnly(piece));
        }).toList();
        if (moves.isEmpty()) {
            return;  // 指せない手
        }
        if (moves.size() == 1) {
            confirmHandMove(hand, table, moves.getFirst());
            return;
        }
        new AlertDialog.Builder(getContext())
                .setTitle(R.string.hand_choose_promote)
                .setItems(moves.stream().map(m -> HandMoves.describe(table, m)).toArray(String[]::new),
                        (dialog, which) -> confirmHandMove(hand, table, moves.get(which)))
                .setNegativeButton(R.string.hand_cancel, null)
                .show();
    }

    /** 相手の手を確定してもらう
     * @param hand 対局
     * @param table 今の局面
     * @param move CSA 形式の指し手
     */
    private void confirmHandMove(HandServer hand, Table table, String move) {
        new AlertDialog.Builder(getContext())
                .setMessage(getContext().getString(R.string.hand_confirm_move, HandMoves.describe(table, move)))
                .setPositiveButton(R.string.hand_confirm, (dialog, which) -> hand.opponentMove(move))
                .setNegativeButton(R.string.hand_cancel, null)
                .show();
    }

    /** クリアする (選んでいる移動元と移動先を消す) */
    public void clearXY() {
        newX = -200.0f;
        newY = -200.0f;
        oldX = -200.0f;
        oldY = -200.0f;
    }

    /** 将棋サーバからの局面情報の更新
     * @param oldNewTable 移動前と移動後の局面テーブル
     */
    public void updateCanvasTeTable(OldNewTable oldNewTable) {
        //
        clearXY();
        if (oldNewTable == null) {
            return;
        }
        int te;
        if (oldNewTable.oldTable() == null) {
            te = TableDefine.LOS;
        } else {
            te = oldNewTable.oldTable().getNewTe(oldNewTable.newTable());
        }
        if ((te == TableDefine.WIN) || (te == TableDefine.LOS)) {
            clearXY();
        } else {
            oldY = Table.changeTeToOldY(te);
            oldX = Table.changeTeToOldX(te);
            if (oldY == TableDefine.BEAT) { // 打った
                byte piece = Table.changeTeToKoma(te);
                int mySide = Table.isSideKoma(piece);
                byte komaOnly = Table.getKomaOnly(piece); // ENEMY/成り フラグも取る
                oldX = (mySide == 0) ? -2 : 10;
                oldY = (mySide == 0) ? komaOnly + 1: komaOnly - 1;
            }
            newY = Table.changeTeToNewY(te);
            newX = Table.changeTeToNewX(te);
        }
        //
        // GUIを更新する
        this.invalidate();
    }

    /**
     * 評価関数のリストを取得する
     * @param displayResponse 評価表示用の手テーブルの応答
     */
    public void updateDisplayResponse(List<? extends AbstractTable> displayResponse) {
        // 表示モードと位置の初期化は MainViewModel.updateDisplayMessage() で行う
        // (ここで行うと、画面回転時の再通知でも評価表示モードに戻ってしまう)
        this.displayResponse = displayResponse;
        //
        // GUIを更新する
        this.invalidate();
    }

    /** 手動指しの設定
     *
     * @param engineRequest 将棋エンジンへの要求 (手動指しを止める場合は null)
     */
    public void updateEngineRequest(EngineRequest engineRequest) {
        this.engineRequest = engineRequest;
    }
}
