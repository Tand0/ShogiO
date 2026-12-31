package com.github.tand0.shogio.tab;

import static com.github.tand0.shogio.util.TableDefine.B_MAX;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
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
import com.github.tand0.shogio.util.DatabaseInfo;
import com.github.tand0.shogio.util.EvalInfo;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.engin.HandMoves;
import com.github.tand0.shogio.engin.HandServer;
import com.github.tand0.shogio.R;

import java.util.List;

/**
 * 局面情報の view
 */
public class AndCanvasView extends View {

    /** 盤の色 */
    private final int colorBoard = getContext().getColor(R.color.board);

    /** 盤の線の色 */
    private final int colorLine = getContext().getColor(R.color.board_line);

    /** 筋と段の数字、手番などの文字の色 */
    private final int colorLabel = getContext().getColor(R.color.board_label);

    /** 駒の文字の色 */
    private final int colorKoma = getContext().getColor(R.color.koma);

    /** 成った駒の文字の色 */
    private final int colorNari = getContext().getColor(R.color.koma_nari);

    /** 移動先 (選んだ駒) の印の色 */
    private final int colorMarkTo = getContext().getColor(R.color.mark_to);

    /** 移動元の印の色 */
    private final int colorMarkFrom = getContext().getColor(R.color.mark_from);

    /** 盤の左端の列 (マスの大きさが単位。以下も同じ) */
    private static final int BOARD_LEFT = 2;

    /** 盤の上端の行 */
    private static final int BOARD_TOP = 1;

    /** 駒台の幅 (駒と枚数) */
    private static final int STAND_WIDTH = 2;

    /** 駒台の段の数 (歩から飛車まで) */
    private static final int STAND_KINDS = TableDefine.pK - TableDefine.pP;

    /** 先手の駒台の左端の列 */
    private static final int STAND_LEFT_SENTE = 12;

    /** 先手の駒台の上端の行 */
    private static final int STAND_TOP_SENTE = 3;

    /** 後手の駒台の左端の列 */
    private static final int STAND_LEFT_GOTE = 0;

    /** 後手の駒台の上端の行 */
    private static final int STAND_TOP_GOTE = 1;

    /** 先手の駒台を表す x 位置 */
    static final int HAND_X_SENTE = -2;

    /** 後手の駒台を表す x 位置 */
    static final int HAND_X_GOTE = 10;

    /** 駒の文字の大きさ */
    private static final float KOMA_SIZE = 0.86f;

    /** 筋と段の数字の大きさ */
    private static final float LABEL_SIZE = 0.45f;

    /** 手番、成るかどうかの文字の大きさ */
    private static final float STATE_SIZE = 0.7f;

    /** グラフの背景の色 (グラフの色は、ダークモードでは values-night の色になる) */
    private final int colorGraphBack = getContext().getColor(R.color.graph_back);

    /** グラフの線の色 */
    private final int colorGraphLine = getContext().getColor(R.color.graph_line);

    /** グラフの棒の色 (先手が良い) */
    private final int colorGraphSente = getContext().getColor(R.color.graph_sente);

    /** グラフの棒の色 (後手が良い) */
    private final int colorGraphGote = getContext().getColor(R.color.graph_gote);

    /** グラフの現在の位置の色 */
    private final int colorGraphPos = getContext().getColor(R.color.graph_pos);

    /** ペイント情報 */
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** 文字の高さを測る枠 (描くたびに作らないように持っておく) */
    private final Rect textBounds = new Rect();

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

    /** 盤と駒台を合わせた幅 (マスの大きさが単位) */
    private static final float BOARD_WIDTH = 14f;

    /** 盤の右にグラフを描くときの、全体の幅 */
    private static final float BOARD_AND_GRAPH_WIDTH = 18f;

    /** X 軸の最大値 */
    private float xRMax = BOARD_WIDTH;

    /** Y 軸の最大値 */
    private static final float yRMax = 10f;

    /** 成るかフラグ */
    private boolean isPromoteFlag = true;

    /** evalTeTable 情報 */
    private List<? extends TableInfo> displayResponse = null;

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
     * 評価値のグラフを出すか。評価の結果があれば、いつも出す
     * @return true: グラフを出す
     */
    private boolean hasGraph() {
        return (this.displayResponse != null) && !this.displayResponse.isEmpty();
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
     * 盤面を描き、評価の結果があればグラフも描く
     * @param canvas 描画先のキャンバス
     */
    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        //
        xMax = (float)getWidth();
        yMax = (float)getHeight();
        xRMax = (hasGraph() && !isGraphBelow()) ? BOARD_AND_GRAPH_WIDTH : BOARD_WIDTH;
        if (xMax / xRMax < yMax / yRMax) {
            yMax = xMax * yRMax / xRMax;
        } else {
            xMax = yMax * xRMax / yRMax;
        }
        //
        this.onDrawTable(canvas);
        //
        if (hasGraph()) {
            this.onDrawGraph(canvas);
        }
    }

    /**
     * メイン画面の表示
     * @param canvas 描画先のキャンバス
     */
    protected void onDrawTable(@NonNull Canvas canvas) {
        final float cell = xMax / xRMax;  // マスの大きさ (縦も横も同じ)
        //
        // 盤を塗る
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorBoard);
        canvas.drawRect(BOARD_LEFT * cell, BOARD_TOP * cell,
                (BOARD_LEFT + B_MAX) * cell, (BOARD_TOP + B_MAX) * cell, paint);
        //
        // 移動元と移動先に印を付ける (移動元を選んでいる途中は、選んだ駒に濃い方の印が付く)
        onDrawMark(canvas, oldX, oldY, colorMarkFrom, cell);
        onDrawMark(canvas, newX, newY, colorMarkTo, cell);
        //
        onDrawGrid(canvas, cell);
        //
        // 筋と段の数字
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorLabel);
        String[] num = {"９", "８", "７", "６", "５", "４", "３", "２", "１"};
        for (int x = 0 ; x < num.length ; x++) {
            // 盤のすぐ上に寄せる
            drawTextCenter(canvas, num[x], (BOARD_LEFT + x + 0.5f) * cell, 0.7f * cell, LABEL_SIZE * cell);
        }
        String[] kanStr = {"一", "二", "三", "四", "五", "六", "七", "八", "九"};
        for (int y = 0 ; y < kanStr.length ; y++) {
            // 盤のすぐ右に寄せる
            drawTextCenter(canvas, kanStr[y],
                    (BOARD_LEFT + B_MAX + 0.35f) * cell, (BOARD_TOP + y + 0.5f) * cell, LABEL_SIZE * cell);
        }
        //
        // 成るかどうか (触ると切り替わる)
        drawTextCenter(canvas, isPromoteFlag ? "成" : "不", 0.5f * cell, 9.5f * cell, STATE_SIZE * cell);
        //
        MainViewModel viewModel = this.getViewModel();
        if (viewModel == null) {
            return; // view モデルが無いので処理できない
        }
        OldNewTable oldNewTable = viewModel.getOldNewTable().getValue();
        if (oldNewTable == null) {
            return; // tableが無いので置かなくてよい
        }
        final Table table = oldNewTable.newTable();
        drawTextCenter(canvas, table.getSide() == 0 ? "先手" : "後手", cell, 8.5f * cell, STATE_SIZE * cell);
        //
        for (int senGo = 0 ; senGo < 2 ; senGo++) {
            onDrawTegoma(canvas, table, senGo, cell);
            onDrawTableOne(canvas, table, senGo, cell);
        }
    }

    /**
     * 盤の線と星を描く
     * @param canvas 描画先のキャンバス
     * @param cell マスの大きさ
     */
    private void onDrawGrid(Canvas canvas, float cell) {
        final float left = BOARD_LEFT * cell;
        final float top = BOARD_TOP * cell;
        final float right = left + (B_MAX * cell);
        final float bottom = top + (B_MAX * cell);
        paint.setColor(colorLine);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, cell * 0.02f));
        for (int i = 1 ; i < B_MAX ; i++) {
            canvas.drawLine(left + (i * cell), top, left + (i * cell), bottom, paint);
            canvas.drawLine(left, top + (i * cell), right, top + (i * cell), paint);
        }
        //
        // 外枠は太くする (盤の下端は画面の端なので、切れないように線の太さの半分だけ内側に描く)
        final float frame = Math.max(2f, cell * 0.05f);
        paint.setStrokeWidth(frame);
        canvas.drawRect(left + (frame / 2), top + (frame / 2), right - (frame / 2), bottom - (frame / 2), paint);
        //
        // 星
        paint.setStyle(Paint.Style.FILL);
        for (int x = 3 ; x < B_MAX ; x += 3) {
            for (int y = 3 ; y < B_MAX ; y += 3) {
                canvas.drawCircle(left + (x * cell), top + (y * cell), cell * 0.06f, paint);
            }
        }
    }

    /**
     * 移動元か移動先に印を付ける
     * @param canvas 描画先のキャンバス
     * @param x x 位置 (盤の外なら駒台。選んでいなければ -200)
     * @param y y 位置
     * @param color 印の色
     * @param cell マスの大きさ
     */
    private void onDrawMark(Canvas canvas, float x, float y, int color, float cell) {
        if ((x <= -100) || (y <= -100)) {
            return;
        }
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        final float top = (BOARD_TOP + y) * cell;
        if ((x == HAND_X_SENTE) || (x == HAND_X_GOTE)) {
            // 駒台は、駒と枚数を合わせた 1 段に付ける
            final float left = ((x == HAND_X_SENTE) ? STAND_LEFT_SENTE : STAND_LEFT_GOTE) * cell;
            canvas.drawRect(left + (0.05f * cell), top, left + ((STAND_WIDTH - 0.05f) * cell), top + cell, paint);
        } else {
            final float left = (BOARD_LEFT + (B_MAX - 1 - x)) * cell;
            canvas.drawRect(left, top, left + cell, top + cell, paint);
        }
    }

    /**
     * 持ち駒を描く。枚数は、駒の右に駒と同じ大きさで並べる。
     * 後手の持ち駒は、枚数も含めて 180 度回転する
     * @param canvas 描画先のキャンバス
     * @param table 局面テーブル
     * @param senGo 手番 (0:先手, 1:後手)
     * @param cell マスの大きさ
     */
    private void onDrawTegoma(Canvas canvas, Table table, int senGo, float cell) {
        final float left = (senGo == 0) ? STAND_LEFT_SENTE : STAND_LEFT_GOTE;
        final float top = (senGo == 0) ? STAND_TOP_SENTE : STAND_TOP_GOTE;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorKoma);
        for (byte koma = TableDefine.pP ; koma < TableDefine.pK ; koma++) {
            final int count = table.getTegoma(koma, senGo);
            if (count == 0) {
                continue;
            }
            // 1 段の中央を軸にして回す
            final float cx = (left + (STAND_WIDTH / 2f)) * cell;
            final float cy = (top + (koma - TableDefine.pP) + 0.5f) * cell;
            canvas.save();
            if (senGo != 0) {
                canvas.rotate(180f, cx, cy);
            }
            drawTextCenter(canvas, Table.getKomaToKanji(koma), cx - (0.5f * cell), cy, KOMA_SIZE * cell);
            // 枚数は左端をそろえる (文字の大きさは、駒を描いたときのまま)
            final String num = String.valueOf(count);
            drawTextCenter(canvas, num, cx + (paint.measureText(num) / 2), cy, KOMA_SIZE * cell);
            canvas.restore();
        }
    }

    /** テーブルを描く
     *
     * @param canvas 描画先のキャンバス
     * @param table 局面テーブル
     * @param senGo 手番 (0:先手, 1:後手)
     * @param cell マスの大きさ
     */
    protected void onDrawTableOne(Canvas canvas, Table table, int senGo, float cell) {
        paint.setStyle(Paint.Style.FILL);
        long[] board = new long[2];
        table.getBitboard(board, senGo);
        int pos = -1;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            final byte koma = table.getKoma(pos);
            if ((Table.isSideKoma(koma) == senGo) && (koma != 0)) { // 後手で空白除く
                paint.setColor(Table.isNariKoma(koma) ? colorNari : colorKoma);
                final int y = pos / TableDefine.B_MAX;
                final int x = pos % TableDefine.B_MAX;
                onDrawTableKoma(canvas, Table.getKomaToKanji(koma), senGo, x, y, cell);
            }
        }
    }

    /**
     * コマ１個分の描写 (マスの中央に描く)
     * @param canvas 描画先のキャンバス
     * @param kanji 出力する文字 (コマの漢字)
     * @param senGo 手番 (0:先手, 1:後手。後手は 180 度回転して描く)
     * @param x 盤面の x 位置
     * @param y 盤面の y 位置
     * @param cell マスの大きさ
     */
    private void onDrawTableKoma(Canvas canvas, String kanji, int senGo, int x, int y, float cell) {
        final float cx = (BOARD_LEFT + (B_MAX - 1 - x) + 0.5f) * cell;
        final float cy = (BOARD_TOP + y + 0.5f) * cell;
        canvas.save();
        if (senGo != 0) {
            canvas.rotate(180f, cx, cy);
        }
        if (kanji.length() == 2) {
            // 成香、成桂、成銀は、「成」を上にして縦に並べる
            final float half = cell * KOMA_SIZE / 4;
            drawTextCenter(canvas, kanji.substring(0, 1), cx, cy - half, cell * KOMA_SIZE / 2);
            drawTextCenter(canvas, kanji.substring(1), cx, cy + half, cell * KOMA_SIZE / 2);
        } else {
            drawTextCenter(canvas, kanji, cx, cy, KOMA_SIZE * cell);
        }
        canvas.restore();
    }

    /**
     * 文字を、指定した位置が中央になるように塗りつぶして描く。
     * 高さは、どの文字でも同じ位置にそろうように、「田」の高さで決める
     * @param canvas 描画先のキャンバス
     * @param text 文字
     * @param cx 中央の x 位置
     * @param cy 中央の y 位置
     * @param size 文字の大きさ
     */
    private void drawTextCenter(Canvas canvas, String text, float cx, float cy, float size) {
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(size);
        paint.getTextBounds("田", 0, 1, textBounds);
        canvas.drawText(text, cx, cy - textBounds.exactCenterY(), paint);
    }

    /** 評価値のグラフを、盤の下に描くか。縦に長いときは下、横に長いときは盤の右に描く
     * @return true: 盤の下に描く
     */
    private boolean isGraphBelow() {
        return getWidth() < getHeight();
    }

    /**
     * サブ画面の表示 (評価値のグラフ)。
     * 盤の右に描くときは、手を上から下に並べて、右を先手の勝ちにする。
     * 盤の下に描くときは、手を左から右に並べて、上を先手の勝ちにする
     * @param canvas 描画先のキャンバス
     */
    protected void onDrawGraph(@NonNull Canvas canvas) {
        final boolean below = isGraphBelow();
        final float cell = xMax / xRMax;
        final float left = below ? 0f : (BOARD_WIDTH * cell);
        final float top = below ? (yRMax * cell) : 0f;
        final float right = getWidth();
        final float bottom = getHeight();
        final float y0 = top + cell;  // ボタン部分の下
        //
        // グラフの背景を塗る
        paint.setColor(colorGraphBack); // 塗りつぶす色
        paint.setStyle(Paint.Style.FILL); // 塗りつぶしモードに設定
        canvas.drawRect(left, top, right, bottom, paint);
        //
        // 1 手分の棒の太さと、棒の間の隙間
        final int iMax = this.displayResponse.size();
        final float start = below ? left : y0;  // 最初の手の位置
        final float barSize = ((below ? right : bottom) - start) / iMax;
        final float gap = (barSize >= 3f) ? 1f : 0f;  // 棒が太いときだけ隙間を空けて見分けやすくする
        //
        // 現在の pos の位置に、棒と同じ太さの線を引く。
        // 棒は中央から片側にしか伸びないので、先に描いても反対側に残る
        final float pos = start + (getEvalTeTablePos() * barSize);
        paint.setColor(colorGraphPos);
        if (below) {
            canvas.drawRect(pos + gap, y0, pos + barSize - gap, bottom, paint);
        } else {
            canvas.drawRect(left, pos + gap, right, pos + barSize - gap, paint);
        }
        //
        // ボタン部分の線を引く
        paint.setStrokeWidth(2);
        paint.setColor(colorGraphLine);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(left, y0, right, y0, paint);
        //
        // 中央の線を引く (ボタン部分の中央は、前に戻るボタンと次に進むボタンの境目)
        final float xCenter = (left + right) / 2;
        final float yCenter = (y0 + bottom) / 2;
        canvas.drawLine(xCenter, top, xCenter, below ? y0 : bottom, paint);
        if (below) {
            canvas.drawLine(left, top, right, top, paint);  // 盤との境目
            canvas.drawLine(left, yCenter, right, yCenter, paint);
        }
        //
        // 評価値を棒グラフで表示する (1 手ごとに、中央の線から評価値まで棒を描く)
        paint.setStyle(Paint.Style.FILL);
        float eval = 0.5f;
        for (int i = 0 ; i < iMax; i++) {
            TableInfo addTable = this.displayResponse.get(i);
            if (addTable instanceof DatabaseInfo x) {
                eval = DatabaseInfo.getWinLosToRate(x.win, x.los);
            } else if (addTable instanceof EvalInfo x) {
                eval = x.eval;
            }
            // 詰みの値 (±10) などが来ても、グラフの外にはみ出さないようにする
            final float rate = Math.clamp(eval, 0f, 1f);
            // 先手が良い (中央より右か上) は青、後手が良い (中央より左か下) は赤
            paint.setColor((0.5f <= rate) ? colorGraphSente : colorGraphGote);
            final float from = start + (i * barSize) + gap;
            final float to = start + ((i + 1) * barSize) - gap;
            if (below) {
                final float y = bottom - (rate * (bottom - y0));
                canvas.drawRect(from, Math.min(yCenter, y), to, Math.max(yCenter, y), paint);
            } else {
                final float x = left + (rate * (right - left));
                canvas.drawRect(Math.min(xCenter, x), from, Math.max(xCenter, x), to, paint);
            }
        }
    }

    /**
     * グラフに触ったときの、新しい位置を求める
     * @param x タッチした x (ピクセル)
     * @param y タッチした y (ピクセル)
     * @param width view の幅
     * @param height view の高さ
     * @param cell マスの大きさ
     * @param below true: グラフが盤の下にある、false: 盤の右にある
     * @param now 今の位置
     * @param max 手の数 (1 以上)
     * @return 新しい位置 (0 から max - 1)。グラフの外に触ったときは -1
     */
    static int touchGraph(float x, float y, float width, float height, float cell, boolean below, int now, int max) {
        final float left = below ? 0f : (BOARD_WIDTH * cell);
        final float top = below ? (yRMax * cell) : 0f;
        final float y0 = top + cell;  // ボタン部分の下
        if ((x < left) || (y < top)) {
            return -1;
        }
        final int pos;
        if (y < y0) {
            // ボタンを押した
            pos = (x < (left + width) / 2) ? (now - 1) : (now + 1);
        } else if (below) {
            // グラフに触った
            pos = (int) (max * x / width);
        } else {
            pos = (int) (max * (y - y0) / (height - y0));
        }
        return Math.clamp(pos, 0, max - 1);  // 端より先には進まない
    }

    /**
     * 駒台の 2 列目 (先手は枚数、後手は駒の列) に触ったときも、持ち駒を選べるようにする
     * @param x タッチした x 位置
     * @param y タッチした y 位置
     * @return 駒台の 2 列目なら駒台を表す x 位置。それ以外は x のまま
     */
    static int toHandX(int x, int y) {
        final int row = y + BOARD_TOP;
        if ((x == HAND_X_SENTE - 1) && (STAND_TOP_SENTE <= row) && (row < STAND_TOP_SENTE + STAND_KINDS)) {
            return HAND_X_SENTE;
        }
        if ((x == HAND_X_GOTE - 1) && (STAND_TOP_GOTE <= row) && (row < STAND_TOP_GOTE + STAND_KINDS)) {
            return HAND_X_GOTE;
        }
        return x;
    }

    /**
     * 盤のマスか。盤の周りの余白や駒台の位置をマスの番号に直すと、別のマスや範囲外の番号になる
     * @param x x 位置
     * @param y y 位置
     * @return true: 盤のマス
     */
    static boolean isOnBoard(float x, float y) {
        return (0 <= x) && (x < B_MAX) && (0 <= y) && (y < B_MAX);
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
     * グラフに触ったらその局面を表示し、それ以外は移動元と移動先を選んでコマを指す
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
        if (viewModel == null) {
            return super.onTouchEvent(event); // view モデルが無いので処理できない
        }
        if (hasGraph()) {
            final int max = this.displayResponse.size();
            final int evalTeTablePos = touchGraph(event.getX(), event.getY(), getWidth(), getHeight(),
                    xMax / xRMax, isGraphBelow(), getEvalTeTablePos(), max);
            if (0 <= evalTeTablePos) {
                viewModel.appendLog("pos=" + evalTeTablePos + " max=" + max);
                setEvalTeTablePos(evalTeTablePos);
                TableInfo newTable = this.displayResponse.get(evalTeTablePos);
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
        List<? extends TableInfo> x = viewModel.getKifuList().getValue();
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
            newX = toHandX((int) newX, (int) newY);
            int newPos = ((int) newX) + ((int) newY) * B_MAX;
            //
            if ((newX == 10) && (newY == 8)) {
                isPromoteFlag = !isPromoteFlag;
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
                } else if (!isOnBoard(newX, newY)) {
                    clearXY(); // 盤の外に触った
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
                if (isOnBoard(newX, newY)) {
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
                        for (TableInfo child : oldNewTable.newTable().createChild()) {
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
                            final EngineRequest engineRequest = viewModel.getEngineRequest();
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
                                viewModel.setEngineRequest(null);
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
            if (!isOnBoard(newX, newY)) {
                clearXY(); // 続いていない局面に飛んだときは、移動先が見つからないことがある
            }
        }
        //
        // GUIを更新する
        this.invalidate();
    }

    /**
     * 評価関数のリストを取得する
     * @param displayResponse 評価表示用の手テーブルの応答
     */
    public void updateDisplayResponse(List<? extends TableInfo> displayResponse) {
        // 位置の初期化は MainViewModel.updateDisplayMessage() で行う
        // (ここで行うと、画面回転時の再通知でも先頭に戻ってしまう)
        this.displayResponse = displayResponse;
        //
        // GUIを更新する
        this.invalidate();
    }
}
