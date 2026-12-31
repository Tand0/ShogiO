package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.EvalInfo;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.TensoInterface;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.EndInfo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将棋サーバと接続するための状態管理用クラス
 */
public class StatusManager implements SendListener, Runnable {

    /** 1 手に使う時間の上限 (秒) */
    static final long SLEEP_MAX_TIME = 90;

    /** 1 手に使う時間の下限 (秒) */
    static final long SLEEP_MIN_TIME = 2;

    /** 時間制限が無い対局で 1 手に使う時間 (秒) */
    static final long SLEEP_NO_LIMIT_TIME = 10;

    /** 配分する手数の下限。長い対局になっても、残りの持ち時間をこの手数より速くは使わない */
    static final long MIN_MOVES_LEFT = 15;

    /** 最大手数が近いときの、配分する手数の下限。残りを一度に使い切らないようにする */
    static final long LAST_MOVES_LEFT = 5;

    /** 定跡を抜けてからこの手数 (自分の手の数) までは、持ち時間の配分を FOCUS_PERCENT に増やす (isFocus() を参照)。
     * 定跡の手には時間を使わないので、定跡を抜けた直後の、勝負が決まりやすい所で長く考える */
    static final int FOCUS_MOVES = 25;

    /** FOCUS_MOVES 手までの、持ち時間の配分の割合 (%)。
     * やねうら王との 5 局は、10 分のうち 30 ～ 85 秒を使った所で大差がつき、200 秒以上を余らせて負けた */
    static final long FOCUS_PERCENT = 180;

    /** 時間切れにならないように残しておく時間 (秒) */
    static final long SLEEP_SAFETY_TIME = 2;

    /** 切れ負け (加算時間も秒読みも無い) の対局で、配分に使わずに最後まで取っておく持ち時間 (秒)。
     * 終盤が長引いても、この時間で SLEEP_MIN_TIME 秒ずつ指し続けられるようにする */
    static final long SUDDEN_DEATH_RESERVE = 60;

    /** 評価が大きく動いた手で、配分した持ち時間の何倍まで追加して考えてよいか */
    static final long EXTEND_RATE = 2;

    /** データベース */
    private MainDatabase database;

    /** 評価値用 (TensorFlow のインタフェース) */
    private TensoInterface lInterface;

    /** 待ちキュー。
     * 将棋サーバから受信した行は、セレクターのスレッド自身が積んで、同じスレッドが取り出す。
     * 上限があると、1 回にたくさんの行を受信したときに積む側が待ち続けて止まるので、上限を付けない
     */
    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();

    /** 対局の棋譜 (アプリの中のフォルダ) を読み書きするスレッド */
    private final FileWorker kifuWorker = new FileWorker("kifu_file");

    /** 利用者が選んだファイルを読み書きするスレッド */
    private final FileWorker documentWorker = new FileWorker("document_file");

    /** GUI への通知先 */
    private SendListener forGUI = null;

    /** 将棋サーバ用のソケット */
    private SocketChannel socketChannel = null;

    /** 将棋サーバとの状態 */
    private ST serverState = ST.START;

    /** 指し手の情報 */
    private final List<TableInfo> allTableList = new ArrayList<>();

    /** true: 今の対局は投了 (#RESIGN) で終わった。投了した側が負け (createTopOpBad() で使う) */
    private boolean resigned;

    /** 最高にダメな手のリスト (このスレッドが追加し、エンジンのスレッドが読むので、同時に使えるものにする) */
    private final Set<TableInfo> topObBadAddTableSet = ConcurrentHashMap.newKeySet();

    /** true: 対局が終わり、エンジンが止まりきるのを待っている (エンジンのスレッドからも読む) */
    private volatile boolean waitingIdle;

    /** エンジンが止まったことを知らせる合図 */
    private record EngineIdle() {
    }

    /** エンジンの情報 (スレッドで動かして対局に使うエンジン) */
    private final List<EngineStatus> engineStatusList = new ArrayList<>();

    /** エンジンの情報 (スレッド化せず、GUI からの表示要求に使うエンジン) */
    private final List<Engine> engineEtcList = new ArrayList<>();

    /** 棋譜情報を eval化するためのエンジン */
    private EngineRecordEval engineRecordEval;

    /** 探索用のエンジン */
    private EngineExplorerPuct explorer;

    /** MinMax (αβ 法) の探索エンジン (対局では使わず、GUI からの表示要求だけに使う) */
    private EngineExplorerMinMax explorerMinMax;

    /** 手を考えさせている手番 (手数)。手を送った後や、考えさせていないときは -1。
     * 同じ手番で 2 回送らないように、invokeEngine() で確かめる */
    private int engineTurn = -1;

    /** 自分の手番になったが、まだ全エンジンに思考を要求し終えていないなら true。
     * 要求の途中で失敗したときに、やり直すため (手を送った後にやり直すと、2 回指したことになり反則負けになる) */
    private boolean needThinking = false;

    /** 自分のターン 先手:0 後手: 1 */
    private int yourTurn = 0;

    /** ターゲットとなる時間 */
    private long targetTime;

    /** 初期時間 */
    private long totalTime = 0;

    /** 秒読み時間 */
    private long byoyomiTime = 0;

    /** 遅延時間 */
    private long delayTime = 0;

    /** 加算時間 */
    private long incrementTime = 0;

    /** 自分が使った時間 (Time_Unit 単位。相手が使った時間は含めない) */
    private long sumTime = 0;

    /** 自分が指した手の数 (加算時間の計算に使う) */
    private int myMoveCount = 0;

    /** 最後に定跡で指したときの、自分が指した手の数 (その手を含む。定跡で指していなければ 0) */
    private int bookMoves = 0;

    /** 時間の単位 (ミリ秒)。Game_Summary の Time_Unit で決まる */
    private long timeUnitMs = 1000L;

    /** 最大手数。Game_Summary の Max_Moves で決まる (届かなければ MaxMoves.DEFAULT) */
    private int maxMoves = MaxMoves.DEFAULT;

    /** Game_Summary の BEGIN Position ～ END Position を読んでいる途中なら true */
    private boolean inPosition = false;

    /** Game_Summary で受け取った局面 (開始局面と、それまでに指された手の後の局面) */
    private final List<Table> summaryTables = new ArrayList<>();

    /** 将棋サーバへの接続を待つ時間 (ミリ秒) */
    static final long CONNECT_TIMEOUT_MS = 10_000L;

    /** 対局を待っている間に、接続を保つための空の行を送る間隔 (ミリ秒)。
     * 何も送らずに長く待つと、途中のルーターなどに接続を捨てられ、対局が始まっても気づけない。
     * CSA サーバプロトコルでは、前の送信から 30 秒以内に空の行を送ると反則負けになりうるので、それより長くする */
    static final long KEEP_ALIVE_MS = 60_000L;

    /** 空の行を送る間隔 (ミリ秒) */
    private long keepAliveMs = KEEP_ALIVE_MS;

    /** 次に空の行を送る時刻 (ミリ秒)。0 なら送らない (対局を待っているときだけ 0 以外になる) */
    private long keepAliveTime;

    /** 対局中に、GUI のボタンからエンジンを動かそうとしたときに GUI に送る文字列 */
    public static final String MANUAL_ENGINE_NG = "manual engine is not available during the game";

    /** 棋譜の保存を頼まれたが、まだ対局していないときに GUI に送る文字列 */
    public static final String NO_GAME_RECORD = "no game record";

    /** 接続を閉じる前に、送り残したメッセージを送るのを待つ時間 (ミリ秒) */
    static final long FLUSH_TIMEOUT_MS = 1_000L;

    /** 再接続を待つ時間 (ミリ秒)。1 回目はすぐに、断られるたびに次の値まで待つ (最後の値を繰り返す)。
     * サーバが止まっている間に、何度もつなぎに行かないようにするため */
    static final long[] RECONNECT_WAIT_MS = {0L, 5_000L, 10_000L, 20_000L};

    /** 再接続を待つ時間 (ミリ秒)。テストでは短くする */
    private long[] reconnectWaitMs = RECONNECT_WAIT_MS;

    /** 次に再接続する時刻 (ミリ秒)。0 なら再接続しない */
    private long reconnectTime;

    /** 続けて再接続した回数 (対局が始まったら 0 に戻す) */
    private int reconnectCount;

    /** 今の接続の要求で、1 度でもログインできたか。
     * 宛先の打ち間違いなどで、つながらない所へ何度もつなぎに行かないように、できたときだけ再接続する */
    private boolean loggedIn;

    /** 接続用データ */
    private MessageConnectRequest connectData;

    /** 今の (終わった後は最後の) 対局の棋譜と消費時間の記録 */
    private GameRecord gameRecord = new GameRecord();

    /** true: CSA 拡張モードでなくても、指し手に評価値のコメントを付ける (PC 版) */
    private boolean evalCommentAlways;

    /** エンジンをまとめて合議するための時間と、指し手がサーバに届くまでの時間。
     * 実機は推論を止めるのと Wi-Fi に時間がかかり、サーバは使った時間を秒単位で数えるので、1 秒見ておく。
     * 単位は milliseconds
     */
    private final static long AFTER_TRANSACTION_TIME = 1000L;

    /** 探索用のエンジンの取得
     * @return 探索用のエンジン
     */
    public EngineExplorerPuct explorer() {
        return this.explorer;
    }

    /** 表示用の MinMax (αβ 法) の探索エンジンの取得
     * @return MinMax の探索エンジン
     */
    public EngineExplorerMinMax explorerMinMax() {
        return this.explorerMinMax;
    }

    /** 通信とキューを待つためのセレクター (作れなかった場合は null) */
    final Selector selector;

    /** 1 手に使う時間 (秒) を決める
     * 残りの持ち時間を、この先に指す手の数の見込みで配分する (computeSleepTime() を参照)
     *
     * @return 1 手に使う時間 (秒)
     * @throws InterruptedException 割り込まれた場合
     */
    public long getSleepTime() throws InterruptedException {
        final long time = computeSleepTime(totalTime, incrementTime, byoyomiTime, delayTime,
                sumTime, myMoveCount, bookMoves, timeUnitMs, maxMoves);
        forGUI.send("st=" + time + " s=" + this.sumTime
                + " tt=" + totalTime + " it=" + incrementTime + " bt=" + byoyomiTime);
        return time;
    }

    /** 1 手に使う時間 (秒) を、持ち時間から計算する
     * <ul>
     * <li>持ち時間・加算時間・秒読みが全部無い (時間制限が無い) 場合は SLEEP_NO_LIMIT_TIME 秒</li>
     * <li>残りの持ち時間を、この先に指す手の数の見込み (computeMovesLeft() を参照) で割り、この手で使える加算時間と秒読みを足す。
     *     切れ負け (加算時間も秒読みも無い) の場合は、SUDDEN_DEATH_RESERVE 秒を配分に使わずに残す</li>
     * <li>定跡を抜けてから FOCUS_MOVES 手目までは (isFocus() を参照)、持ち時間の配分を FOCUS_PERCENT % に増やす。
     *     切れ負けでは、最大手数まで SLEEP_MIN_TIME 秒ずつ指せる時間を残せる分まで</li>
     * <li>SLEEP_MIN_TIME 秒以上、SLEEP_MAX_TIME 秒以下にする</li>
     * <li>使える時間 (残りの持ち時間 + 秒読み + 遅延時間) から SLEEP_SAFETY_TIME 秒を残す
     *     (下限より優先する。ただし 1 秒より短くはしない)</li>
     * </ul>
     * 例: 持ち時間 1500 秒・加算 0 の対局で、序盤の 15 手を定跡 (0 秒) で指すと、16 手目は
     * (1500 - 60) ÷ 30 × 1.8 = 86 秒。31 手目からは 1.8 倍をやめ、
     * 30 手を過ぎると、残りから 60 秒を除いた分の 1/15 ずつになって短くなっていく。
     * 最後の 60 秒は、終盤が長引いたときに 2 秒ずつ指すために取っておく。
     * (以前は 60 手で配分していたので、実戦では 1,500 秒のうち 473 秒しか使わずに負けていた)
     *
     * @param totalTime 持ち時間 (Time_Unit 単位)
     * @param incrementTime 1 手ごとの加算時間 (Time_Unit 単位)
     * @param byoyomiTime 秒読み (Time_Unit 単位)
     * @param delayTime 遅延時間 (Time_Unit 単位)
     * @param sumTime 自分が使った時間 (Time_Unit 単位)
     * @param myMoveCount 自分が指した手の数
     * @param bookMoves 最後に定跡で指したときの、自分が指した手の数
     * @param timeUnitMs Time_Unit (ミリ秒)
     * @param maxMoves 最大手数
     * @return 1 手に使う時間 (秒)
     */
    static long computeSleepTime(long totalTime, long incrementTime, long byoyomiTime, long delayTime,
                                 long sumTime, int myMoveCount, int bookMoves, long timeUnitMs, int maxMoves) {
        if ((totalTime == 0) && (incrementTime == 0) && (byoyomiTime == 0)) {
            return SLEEP_NO_LIMIT_TIME;
        }
        // 残りの持ち時間 (秒)。加算時間は自分が指した手の数だけ増えている。秒読みに入っていたら 0
        final long mainRemain = Math.max(0,
                (totalTime + (myMoveCount * incrementTime) - sumTime) * timeUnitMs / 1000L);
        final long byoyomi = byoyomiTime * timeUnitMs / 1000L;
        final long increment = incrementTime * timeUnitMs / 1000L;
        final long delay = delayTime * timeUnitMs / 1000L;
        //
        // 残りの持ち時間を配分し、この手で使える加算時間と秒読みは使い切る
        // (加算時間は指した後に足されるので、この手でも同じだけ使って良い)
        // 切れ負けの対局では、SUDDEN_DEATH_RESERVE 秒を配分に使わずに残しておく
        final long reserve = ((increment == 0) && (byoyomi == 0)) ? SUDDEN_DEATH_RESERVE : 0;
        final long share = computeShare(mainRemain, reserve, myMoveCount, bookMoves, maxMoves);
        long time = share + Math.min(increment, mainRemain) + byoyomi;
        time = Math.clamp(time, SLEEP_MIN_TIME, SLEEP_MAX_TIME);
        //
        // 時間切れにならないように、使える時間から少し残す。
        // 下限 (SLEEP_MIN_TIME) より優先する (残りがほとんど無いときに下限の時間を使うと時間切れになる)
        final long available = mainRemain + byoyomi + delay - SLEEP_SAFETY_TIME;
        time = Math.min(time, available);
        return Math.max(time, 1);
    }

    /** 持ち時間がほとんど無いとき (配分が 1 秒のとき) に考える時間 (ミリ秒)。
     * 将棋サーバは使った時間の 1 秒未満を切り捨てるので、1 秒以内に届けば持ち時間は減らない。
     * 残りの 600 ミリ秒は、推論を止める時間と、指し手がサーバに届くまでの時間に取っておく */
    static final long SHORT_THINK_MS = 400L;

    /** 時間を 1 秒より細かく数える対局で、持ち時間がほとんど無いときに、1 手に使ってよい割合 (残りの何分の 1 か) */
    static final long SHORT_THINK_DIVISOR = 20L;

    /** 1 手に使う時間 (秒) から、エンジンが考える時間 (ミリ秒) を計算する。
     * ふつうは、AFTER_TRANSACTION_TIME (指し手が届くまでの時間など) を引く。
     * ただし 1 秒のときに引くと 0 になり、読まずにランダムな手を指してしまうので、SHORT_THINK_MS だけ考える。
     * Time_Unit が 1 秒より細かい対局では、短く指しても時間が減るので、残りの SHORT_THINK_DIVISOR 分の 1 までにする
     * @param sleepTime computeSleepTime() で決めた時間 (秒)
     * @param remainMs この手で使える残り時間 (ミリ秒。秒読みを含む)
     * @param timeUnitMs Time_Unit (ミリ秒)
     * @return 考える時間 (ミリ秒)
     */
    static long computeThinkMs(long sleepTime, long remainMs, long timeUnitMs) {
        final long think = 1000L * sleepTime - AFTER_TRANSACTION_TIME;
        if (SHORT_THINK_MS <= think) {
            return think;
        }
        return (1000L <= timeUnitMs) ? SHORT_THINK_MS
                : Math.clamp(remainMs / SHORT_THINK_DIVISOR, 0L, SHORT_THINK_MS);
    }

    /** 残りの持ち時間から、この手に配分する時間 (秒) を計算する (computeSleepTime() から使う)。
     * 加算時間と秒読みは含めない。
     * <p>
     * 定跡を抜けてから FOCUS_MOVES 手目までは (isFocus() を参照) FOCUS_PERCENT % に増やす。ただし切れ負けで増やすのは、
     * 最大手数まで SLEEP_MIN_TIME 秒ずつ指せる時間を残せる分まで。
     * 増やした結果がふつうの配分より短くなる場合は、ふつうの配分を使う
     * (Math.clamp() にすると、下限が上限を超えたときに例外になるので使わない)
     *
     * @param mainRemain 残りの持ち時間 (秒)
     * @param reserve 配分に使わずに残す時間 (秒。切れ負けでなければ 0)
     * @param myMoveCount 自分が指した手の数
     * @param bookMoves 最後に定跡で指したときの、自分が指した手の数
     * @param maxMoves 最大手数
     * @return この手に配分する時間 (秒)
     */
    static long computeShare(long mainRemain, long reserve, int myMoveCount, int bookMoves, int maxMoves) {
        final long movesLeft = computeMovesLeft(myMoveCount, maxMoves);
        final long usable = Math.max(0, mainRemain - reserve);
        final long share = usable / movesLeft;
        if (!isFocus(myMoveCount, bookMoves, maxMoves)) {
            return share;
        }
        final long keep = (0 < reserve) ? (SLEEP_MIN_TIME * Math.max(0, MaxMoves.myMoves(maxMoves) - myMoveCount)) : 0;
        final long focusShare = usable * FOCUS_PERCENT / (100 * movesLeft);
        final long focusLimit = mainRemain - keep;
        final long focus = Math.min(focusShare, focusLimit);
        return Math.max(share, focus);
    }

    /** 持ち時間の配分を増やす手か。定跡を抜けてから FOCUS_MOVES 手目までとする。
     * ただし、残りの手数の見込みが下限 (MIN_MOVES_LEFT 手) になったら増やさない (長引いたときの時間が無くなるため)。
     * 定跡が短くても、FOCUS_MOVES 手目までは増やす
     * @param myMoveCount 自分が指した手の数
     * @param bookMoves 最後に定跡で指したときの、自分が指した手の数 (定跡で指していなければ 0)
     * @param maxMoves 最大手数
     * @return true: 増やす
     */
    static boolean isFocus(int myMoveCount, int bookMoves, int maxMoves) {
        return (myMoveCount < FOCUS_MOVES) || ((myMoveCount < bookMoves + FOCUS_MOVES)
                && (MIN_MOVES_LEFT < MaxMoves.expectedMyMoves(maxMoves) - myMoveCount));
    }

    /** 残りの持ち時間を配分する手数 (この先に自分が指す手の数の見込み) を計算する。
     * 見込みを過ぎて長くなった対局では MIN_MOVES_LEFT 手。
     * 最大手数が近ければ、そこまでの手数に減らす (LAST_MOVES_LEFT 手より少なくはしない)
     * @param myMoveCount 自分が指した手の数
     * @param maxMoves 最大手数
     * @return 配分する手数
     */
    static long computeMovesLeft(int myMoveCount, int maxMoves) {
        final long left = Math.max(MIN_MOVES_LEFT, MaxMoves.expectedMyMoves(maxMoves) - myMoveCount);
        final long last = MaxMoves.myMoves(maxMoves) - myMoveCount;
        if (last <= 0) {
            return left;  // 最大手数を過ぎても続いているので、最大手数は当てにならない
        }
        return Math.clamp(last, LAST_MOVES_LEFT, left);  // left は MIN_MOVES_LEFT 以上なので、下限より小さくならない
    }

    /** 評価が大きく動いた手で、computeSleepTime() に追加して使ってよい時間 (秒) を計算する。
     * 残りの持ち時間の配分 (加算時間と秒読みは含めない) の EXTEND_RATE 倍まで。
     * 合計が SLEEP_MAX_TIME 秒を超えないようにし、取っておく時間 (切れ負けの SUDDEN_DEATH_RESERVE 秒と
     * SLEEP_SAFETY_TIME 秒) には手を付けない。切れ負けでは、対局が長引いても最大手数まで
     * SLEEP_MIN_TIME 秒ずつ指せる時間も残す。時間制限が無い対局では延長しない
     *
     * @param totalTime 持ち時間 (Time_Unit 単位)
     * @param incrementTime 1 手ごとの加算時間 (Time_Unit 単位)
     * @param byoyomiTime 秒読み (Time_Unit 単位)
     * @param sumTime 自分が使った時間 (Time_Unit 単位)
     * @param myMoveCount 自分が指した手の数
     * @param timeUnitMs Time_Unit (ミリ秒)
     * @param sleepTime computeSleepTime() で決めた時間 (秒)
     * @param maxMoves 最大手数
     * @return 追加して使ってよい時間 (秒)。延長できないときは 0
     */
    static long computeExtraTime(long totalTime, long incrementTime, long byoyomiTime,
                                 long sumTime, int myMoveCount, long timeUnitMs, long sleepTime,
                                 int maxMoves) {
        if ((totalTime == 0) && (incrementTime == 0) && (byoyomiTime == 0)) {
            return 0;
        }
        final long mainRemain = Math.max(0,
                (totalTime + (myMoveCount * incrementTime) - sumTime) * timeUnitMs / 1000L);
        final boolean suddenDeath = (incrementTime == 0) && (byoyomiTime == 0);
        final long reserve = suddenDeath ? SUDDEN_DEATH_RESERVE : 0;
        final long usable = Math.max(0, mainRemain - reserve);
        final long movesLeft = computeMovesLeft(myMoveCount, maxMoves);
        long extra = usable / movesLeft * EXTEND_RATE;
        extra = Math.min(extra, SLEEP_MAX_TIME - sleepTime);
        extra = Math.min(extra, usable - sleepTime - SLEEP_SAFETY_TIME);
        if (suddenDeath) {
            final long keep = SLEEP_MIN_TIME * Math.max(0, MaxMoves.myMoves(maxMoves) - myMoveCount);
            extra = Math.min(extra, mainRemain - sleepTime - keep);
        }
        return Math.max(extra, 0);
    }

    /** コンストラクタ
     * セレクターを作成する (作成に失敗した場合は null になる)
     */
    public StatusManager() {
        Selector selector1;
        try {
            selector1 = Selector.open();
        } catch (IOException e) {
            selector1 = null;
        }
        this.selector = selector1;
    }

    /** 接続用データの設定
     * @param connectData 接続用データ (切断時は null)
     */
    public void connectData(MessageConnectRequest connectData) {
        this.connectData = connectData;
        if ((connectData == null) && (this.reconnectTime != 0)) {
            this.reconnectTime = 0;  // 切断の要求が来たので、再接続もやめる
            try {
                forGUI.send(new ConnectionResponse(false));  // 待っている間は画面を点けたままにしていた
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 指し手に評価値のコメントを常に付けるかを設定する。
     * 評価値のコメントは CSA サーバプロトコルに無いので、ふつうは CSA 拡張モードのときだけ付ける
     * (大会は CSA 拡張モードを OFF にして出る)
     * @param always true: 常に付ける (PC 版)、false: CSA 拡張モードのときだけ付ける (アプリ)
     */
    public void evalCommentAlways(boolean always) {
        this.evalCommentAlways = always;
    }

    /** 指し手に評価値のコメントを付けるか
     * @return 付けるなら true
     */
    boolean isEvalComment() {
        return evalCommentAlways || ((connectData != null) && connectData.extensionMode());
    }

    /** 今の (終わった後は最後の) 対局の棋譜を、GUI に送る。対局がまだ無ければ、そのことを知らせる
     * @param auto true: 対局が終わったとき、false: 利用者が保存を頼んだとき
     * @throws InterruptedException 割り込まれた場合
     */
    public void sendGameRecord(boolean auto) throws InterruptedException {
        if (gameRecord.isStarted()) {
            forGUI.send(new GameRecordResponse(gameRecord.fileName(), gameRecord.toCsa(yourTurn), auto));
        } else {
            forGUI.send(NO_GAME_RECORD);
        }
    }

    /** 最高にダメな手のリストの取得
     * @return 最高にダメな手のリスト
     */
    public Set<TableInfo> topObBadTeTableSet() {
        return topObBadAddTableSet;
    }

    /** GUI への通知先の設定
     * @param forGUI GUI への通知先
     */
    public void forGUI(SendListener forGUI) {
        this.forGUI = forGUI;
    }
    /** GUI への通知先の取得
     * @return GUI への通知先
     */
    public SendListener forGUI() {
        return this.forGUI;
    }
    /**
     * データベースの設定
     * @param database データベース
     */
    public void setDatabase(MainDatabase database) {
        this.database = database;
    }

    /**
     * TensorFlow のインタフェースの設定
     * @param lInterface TensorFlow のインタフェース
     */
    public void setTFLiteManager(TensoInterface lInterface) {
        this.lInterface = lInterface;
    }

    /**
     * エンジンステータスリストにスレッドを立てながらエンジンを積む
     * @param engine 将棋エンジン
     * @param decide true:このエンジンの応答が来たら即決する、false:他のエンジンの応答も待つ
     */
    public void addEngineStatusList(Engine engine, boolean decide) {
        this.engineStatusList.addLast(new EngineStatus(engine,decide));
        engine.onIdle(() -> {
            if (waitingIdle) {
                try {
                    send(new EngineIdle());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        new Thread(engine, engine.getEngineId()).start();
    }

    /** 受信処理
     * エンジンを起動したあと、GUI からの指示と将棋サーバからの通信を待ち続ける。
     * 割り込まれたら終了する。
     */
    public void run() {
        //
        // エンジンをあらかじめ起動する(上にある方が先に処理される)
        Engine engineMate = new EnginePnDn();
        addEngineStatusList(engineMate, true);
        //
        Engine engineManual = new EngineManual();
        addEngineStatusList(engineManual, true);
        //
        EngineDatabase engineDatabase = new EngineDatabase(database, topObBadAddTableSet);
        addEngineStatusList(engineDatabase , true);
        //
        this.explorer = new EngineExplorerPuct(lInterface, topObBadAddTableSet);
        addEngineStatusList(this.explorer, false);
        //
        addEngineStatusList(new EngineRandom(), false);
        //
        // 以降はetcListに追加されスレッド化されない
        this.engineEtcList.add(new EngineEval(lInterface, topObBadAddTableSet));
        this.engineRecordEval = new EngineRecordEval(lInterface);
        this.engineEtcList.add(engineRecordEval);
        this.engineEtcList.add(new EngineDbMove(database));
        this.explorerMinMax = new EngineExplorerMinMax(lInterface, topObBadAddTableSet);
        this.explorerMinMax.maxEvalCache(0);  // ボタンを押したときしか使わないので、推論の結果を残さない
        this.engineEtcList.add(this.explorerMinMax);
        //
        while ((selector != null) && selector.isOpen()) {  // 作れなかったときは、待てないので終わる
            //
            try {
                try {
                    waitEvent();
                } catch (IOException | RuntimeException e) {
                    // 接続を断られた、切断されたなど。普通に起きるので、GUI に知らせて接続だけを閉じる。
                    // 実行時例外 (名前を引けない宛先の UnresolvedAddressException、CancelledKeyException など) も
                    // 捕まえないと、このスレッドが止まり、アプリを起動し直すまで接続できなくなる
                    forGUI.send(e);
                    connectionLost();
                } catch (OutOfMemoryError e) {
                    // このスレッドが止まると、以後ずっと指せなくなる。接続は閉じずに、メモリを空けて続ける
                    recoverMemory();
                }
            } catch (InterruptedException e) {
                // 割り込みが来た＝明らかに変なので終了する
                try {
                    forGUI.send(e);
                } catch (InterruptedException ex) {
                    //EMPTY
                }
                break;
            }
        }
        // 無限待ち whileが終了したら
        stopSocket();  // 終了宣言
        for (EngineStatus status : engineStatusList) {
            status.engine.quit();  // 終わらせないと、エンジンのスレッドとメモリが残り続ける
        }
        kifuWorker.close();
        documentWorker.close();
        closeSelector();
    }

    /** メモリが足りなくなったときの処理。捨ててもよいものを捨てて、自分の手番なら続きから指せるようにする
     * @throws InterruptedException 割り込まれた場合
     */
    private void recoverMemory() throws InterruptedException {
        try {
            if (needThinking) {
                stopEngines();  // 先読みをやめさせる (使っていたメモリが空く)
            }
            for (EngineStatus status : engineStatusList) {
                status.engine.releaseMemory();
            }
            if ((serverState == ST.FIGHT) && (engineTurn == allTableList.size()) && (targetTime == 0)) {
                targetTime = 1;  // 手を選ぶ途中で失敗した。まだ送っていないので、すぐに選び直す
            }
            forGUI.send("out of memory: retry");
        } catch (OutOfMemoryError e) {
            // まだ足りない。少し待って、もう一度試す
        }
        Thread.sleep(MEMORY_RETRY_MS);  // ほかのスレッドがやめて、メモリが空くのを待つ
    }

    /** メモリが足りなくなったとき、やり直すまでに待つ時間 (ミリ秒) */
    private static final int MEMORY_RETRY_MS = 50;

    /** GUI からの指示、将棋サーバとの通信、時間切れのどれかを 1 回待って、処理する
     * @throws IOException 将棋サーバとの通信に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private void waitEvent() throws IOException, InterruptedException {
        if (needThinking && (serverState == ST.FIGHT) && (allTableList.getLast().table.getSide() == yourTurn)) {
            startThinking();  // メモリが足りなくて、思考を要求できていなかった
            return;
        }
        long wait = keepAlive();
        if (reconnectTime != 0) {
            final long rest = reconnectTime - EngineClock.now();
            if (rest <= 0) {
                reconnectTime = 0;
                reconnect();
                return;
            }
            wait = (wait == 0) ? rest : Math.min(wait, rest);
        }
        if (targetTime == 0) {
            select(wait);  // 0 なら待ち続ける
        } else {
            long sleep = targetTime - EngineClock.now();
            if (sleep <= 0) {
                targetTime = 0; // timeout発生
                if (this.serverState == ST.CONNECT) {
                    forGUI.send("Connect timeout");
                    connectionLost(); // 接続失敗した
                } else {
                    forGUI.send("queue timeout");
                    invokeEngine(null, true);
                }
                return;
            }
            select(Math.min(2000, sleep));
            if ((this.serverState == ST.FIGHT) && queue.isEmpty()) {
                forGUI.send("t=" + (sleep / 1000)
                        + " s=" + this.sumTime
                        + " tt=" + this.totalTime
                        + " it=" + this.incrementTime
                        + " fs=" + this.explorer.getFactorySize());
            }
        }
        // select() は割り込まれても例外を投げずにすぐ戻るだけなので、ここで終了する
        // (終了しないと、割り込まれたまま空回りして、将棋サーバとの接続も残る)
        if (Thread.interrupted()) {
            throw new InterruptedException("interrupted");
        }
        //
        // GUI などからの指示
        Object command;
        while ((command = queue.poll()) != null) {
            invokeCommand(command);
        }
        //
        // 将棋サーバとの通信
        Iterator<SelectionKey> it = selector.selectedKeys().iterator();
        while (it.hasNext()) {
            SelectionKey key = it.next();
            it.remove();
            // 切断の処理 (stopSocket()) でキーが取り消されると、そのあと isReadable() などが
            // CancelledKeyException を投げる。そのため、毎回キーが有効かを確かめてから調べる
            if (key.isValid() && key.isConnectable()) {
                socketConnectable(key);
            }
            if (key.isValid() && key.isReadable()) {
                socketReadable(key);
            }
            if (key.isValid() && key.isWritable()) {
                socketWritable(key);
            }
        }
    }

    /** 通信か、キューに積まれるのを待つ
     * @param waitMs 待つ時間 (ミリ秒)。0 なら待ち続ける
     * @throws IOException セレクターの失敗
     */
    private void select(long waitMs) throws IOException {
        if (queue.isEmpty()) {
            selector.select(waitMs);
        } else {
            selector.selectNow();  // 処理の途中で例外が起きて、キューに残っている
        }
    }

    /** キューから取り出した指示を処理する。
     * GUI からの指示の失敗では、対局中の接続を閉じない (将棋サーバからの行と、接続の要求の失敗だけ閉じる)
     * @param command 指示
     * @throws IOException 将棋サーバとの通信に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private void invokeCommand(Object command) throws IOException, InterruptedException {
        try {
            this.switchObject(command);
        } catch (RuntimeException e) {
            if ((command instanceof String) || (command instanceof MessageConnectRequest)) {
                throw e;
            }
            forGUI.send(e);
        }
    }

    /** 接続に失敗した、または切断されたときの処理。
     * 対局中なら棋譜を送る終了処理をする。連続実行なら、間をあけて再接続する
     */
    private void connectionLost() {
        if (this.socketChannel == null) {
            return;  // 終了処理が済んでいる
        }
        if (this.serverState == ST.FIGHT) {
            finallySocket();
        } else {
            stopSocket();
            scheduleReconnect();
        }
    }

    /** 連続実行なら、次に再接続する時刻を決める */
    private void scheduleReconnect() {
        final MessageConnectRequest nowData = this.connectData;  // 停止が呼ばれた場合は null
        if ((nowData == null) || !nowData.loopingMode() || !this.loggedIn) {
            return;
        }
        final long wait = reconnectWaitMs[Math.min(reconnectCount, reconnectWaitMs.length - 1)];
        reconnectCount++;
        reconnectTime = EngineClock.now() + wait;
        try {
            if (0 < wait) {
                forGUI.send("reconnect after " + (wait / 1000) + " sec");
            }
            forGUI.send(new ConnectionResponse(true));  // 待っている間に、画面が消えないようにする
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 前と同じ宛先に、もう一度接続する
     * @throws IOException 接続に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private void reconnect() throws IOException, InterruptedException {
        final MessageConnectRequest nowData = this.connectData;
        if (nowData != null) {
            forGUI.send("reconnect invokeMessageConnect()");
            connect(nowData);
        }
    }

    /** 再接続を待つ時間の設定 (テスト用)
     * @param waitMs 待つ時間 (ミリ秒)。1 回目、2 回目、…の順。最後の値を繰り返す
     */
    void reconnectWaitMs(long... waitMs) {
        this.reconnectWaitMs = waitMs.clone();
    }

    /** wakeup() と closeSelector() を同時に動かさないためのロック。
     * select() は待っている間、selector 自身のロックを持ち続けるので、selector を synchronized に使うと、
     * 起こす側が止まってしまう */
    private final Object selectorLock = new Object();

    /** セレクターを起こす。閉じたセレクターを起こすと失敗することがあるので、closeSelector() と同時に動かさない */
    private void wakeup() {
        synchronized (selectorLock) {
            if (selector.isOpen()) {
                selector.wakeup();
            }
        }
    }

    /** セレクターを閉じる (このスレッドの終わりに呼ぶ。閉じた後は接続できない) */
    private void closeSelector() {
        if (selector == null) {
            return;
        }
        synchronized (selectorLock) {
            try {
                selector.close();
            } catch (IOException e) {
                // EMPTY
            }
        }
    }

    /** 空の行を送る間隔の設定 (テスト用)
     * @param keepAliveMs 間隔 (ミリ秒)
     */
    void keepAliveMs(long keepAliveMs) {
        this.keepAliveMs = keepAliveMs;
    }

    /** 空の行を送る間隔の取得 (テスト用)
     * @return keepAliveMs 間隔 (ミリ秒)
     */
    long keepAliveMs() {
        return this.keepAliveMs;
    }

    /** 対局を待っている間、前の送信から keepAliveMs たっていたら、接続を保つための空の行を送る
     * @return 次に送るまでの時間 (ミリ秒)。送らないときは 0
     * @throws InterruptedException 割り込まれた場合
     */
    private long keepAlive() throws InterruptedException {
        if (keepAliveTime == 0) {
            return 0;
        }
        if (keepAliveTime <= EngineClock.now()) {
            sendSocket("\n");  // 次に送る時刻も、この中で決める
        }
        return Math.max(1, keepAliveTime - EngineClock.now());
    }

    /** 実行するコマンドを選択する
     * @param command 実行するコマンド
     * @throws InterruptedException 割り込まれた場合
     * @throws IOException 将棋サーバとの通信に失敗した場合
     */
    public void switchObject(Object command) throws InterruptedException, IOException {
        switch (command) {
            case null -> {
            }
            case Exception ignored ->
                // 将棋サーバからの例外情報をGUIに渡す
                    forGUI.send(command);
            case GUIMessage s -> forGUI.send(s.message()); // メッセージを送る
            case String s -> {
                // 将棋サーバからのメッセージ
                try {
                    invokeMessageData(s);
                } catch (IOException e) {
                    // ここは普通にエラーでるので catch を入れる
                    forGUI.send(e);
                    connectionLost();
                }
            }
            case MessageRequest request -> request.run(this);
            case MessageConnectRequest messageConnectRequest ->
                // 将棋サーバへの接続要求
                invokeMessageConnect(messageConnectRequest);
            case EngineResponse res -> {
                // エンジンからの応答処理
                if (res.displayList() == null) {
                    invokeEngine(res, false);
                } else if (this.serverState != ST.FIGHT) {
                    // 対局が始まる前に頼まれた評価が、対局中に終わったときは表示しない (消したグラフが戻ってしまう)
                    // 表示モード
                    invokeDisplay(res);
                }
            }
            case MessageManualRequest messageManualRequest -> {
                if ((this.serverState == ST.FIGHT) || enginesBusy()) {
                    // 対局で使っているエンジンを同時に動かすと、読みが途中で止まり、その間は通信もできない
                    forGUI.send(MANUAL_ENGINE_NG);
                } else {
                    requestManualEngine(messageManualRequest);
                }
            }
            case EngineIdle ignored -> notifyGameEnd();
            case MessageLowMemory ignored -> {
                final boolean changed = explorer.reduceMemory();
                explorerMinMax.reduceMemory();
                if (changed) {
                    forGUI.send("memory low: max table=" + explorer.maxTableFactory());
                }
            }
            case SocketClosed closed ->
                // 将棋サーバからの切断 (切断の前に受信した行は処理済み)
                    invokeSocketClosed(closed);
            default ->
                // 分からん
                    forGUI.send("Unknown! Got a " + command.getClass().getName());
        }
    }

    /**
     * このクラスの入口
     * キューに貯めて、セレクターを起こす
     * @param x 要求された処理内容
     * @throws InterruptedException 割り込まれた場合
     */
    @Override
    public void send(Object x) throws InterruptedException {
        if (x instanceof MessageFileRequest<?> request) {
            // このスレッドの状態には関係しないので、キューを通さない (終わる間際に頼まれた保存も捨てない)
            (request.document() ? documentWorker : kifuWorker).execute(() -> request.run(forGUI));
            return;
        }
        if (this.selector == null) {
            this.forGUI.send("selector is null!");
            return;
        }
        if (x == null) {
            try {
                this.forGUI.send("send message is null!");
            } catch(InterruptedException e) {
                // EMPTY
            }
            return;
        }
        this.queue.put(x);
        wakeup();
    }

    /** GUIからのサーバ接続要求
     * 探索エンジンの設定を反映してから、将棋サーバへの接続を開始する
     * @param connectData 接続用データ
     * @throws IOException 接続に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    protected void invokeMessageConnect(MessageConnectRequest connectData) throws IOException, InterruptedException {
        this.connectData = connectData; // データ配置
        for (EngineExplorerMinMax e : List.of(explorer, explorerMinMax)) {
            e.maxTableFactory(connectData.maxTableFactory());
            e.maxNoChange(connectData.maxNoChange());
            e.maxLevel(connectData.maxLevel());
            e.maxSon(connectData.minSon());
        }
        if (this.socketChannel != null) {
            this.forGUI.send("socketChannel already connected!");
            return; // 既に起動中なので無視する
        }
        this.reconnectTime = 0;  // 再接続を待っているなら、やめて新しい要求でつなぐ
        this.reconnectCount = 0;
        this.loggedIn = false;
        connect(connectData);
    }

    /** 将棋サーバへの接続を始める。失敗したときは、呼び出し元 (run()) が connectionLost() で閉じる
     * @param connectData 接続用データ
     * @throws IOException 接続に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private void connect(MessageConnectRequest connectData) throws IOException, InterruptedException {
        this.forGUI.send(
                "connect IP=" + connectData.ip() + " " + "port=" + connectData.port());
        this.socketChannel = SocketChannel.open();
        this.serverState = ST.CONNECT;
        // 接続できるまでの待ち時間 (run() でタイムアウトを見る)
        this.targetTime = EngineClock.now() + CONNECT_TIMEOUT_MS;
        forGUI.send(new ConnectionResponse(true));
        //
        this.socketChannel.configureBlocking(false);
        // 指し手のような短いメッセージを、前の送信の確認 (ACK) を待たずにすぐ送る (Nagle アルゴリズムを使わない)
        this.socketChannel.setOption(StandardSocketOptions.TCP_NODELAY, true);
        if (startConnect(this.socketChannel, new InetSocketAddress(connectData.ip(), connectData.port()))) {
            // すぐに接続できた。このときは OP_CONNECT の通知が来ないので、ここでログインする
            this.socketChannel.register(selector, SelectionKey.OP_READ);
            login();
        } else {
            this.socketChannel.register(selector, SelectionKey.OP_CONNECT);
        }
    }

    /** ソケットの接続を始める (テストで、すぐに接続できた場合を試せるように分けてある)
     * @param ch ソケット
     * @param address 宛先
     * @return true: すぐに接続できた、false: 接続の途中 (OP_CONNECT で待つ)
     * @throws IOException 接続に失敗した場合
     */
    boolean startConnect(SocketChannel ch, SocketAddress address) throws IOException {
        return ch.connect(address);
    }

    /**
     * ソケットの接続処理
     * 接続できたら LOGIN を送信する
     * @param key 選択キー
     * @throws IOException 将棋サーバとの通信に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    private void socketConnectable(SelectionKey key) throws IOException, InterruptedException {
        SocketChannel ch = (SocketChannel) key.channel();
        if (ch.finishConnect()) {
            key.interestOps(SelectionKey.OP_READ);
            login();
        }
    }

    /** 接続できたので、ログインする
     * @throws InterruptedException 割り込まれた場合
     */
    private void login() throws InterruptedException {
        this.targetTime = 0;  // 接続できたので、接続のタイムアウトを止める
        String login = "LOGIN " + connectData.user() + " " + connectData.pass();
        if (connectData.extensionMode()) {
            // CSA拡張モードのとき x1 を追加する
            login = login + " x1";
        }
        // ログには、パスワードを出さない (会場で画面を見られても漏れないように)
        sendSocket(login + "\n", "LOGIN " + connectData.user() + " ***"
                + (connectData.extensionMode() ? " x1" : ""));
        this.serverState = ST.START;
    }

    /** ソケットの読み込み用バッファー */
    private final ByteBuffer socketBuffer = ByteBuffer.allocateDirect(8192);
    /** 受信バッファー */
    final StringBuilder receiveBuffer = new StringBuilder();

    /**
     * ソケットで読み込む
     * 1行ずつに区切って、このクラスのキューに送る
     * @param key 選択キー
     * @throws InterruptedException 割り込まれた場合
     */
    private void socketReadable(SelectionKey key) throws InterruptedException {
        SocketChannel ch = (SocketChannel) key.channel();
        socketBuffer.clear();
        int read;
        try {
            read = ch.read(socketBuffer);
        } catch (IOException e) {
            forGUI.send(e);
            read = -1;  // 回線が切れたなどの異常な切断も、正常な切断と同じように終わらせる
        }
        if (read < 0) {
            // 将棋サーバから切断された。
            // 切断の直前に受信した行 (#RESIGN、#LOSE など) はまだ待ちキューに残っているので、
            // ここで閉じると終局の処理より先に接続が無くなる。
            // 切断の通知も待ちキューに積み、受信した行を全部処理してから閉じる
            key.interestOps(0);  // 切断を何度も検知しないように、このキーは何も待たない
            StatusManager.this.send(new SocketClosed(key));
            return;
        }
        socketBuffer.flip();
        receiveBuffer.append(StandardCharsets.UTF_8.decode(socketBuffer));
        while (true) {
            int pos = receiveBuffer.indexOf("\n");
            if (pos < 0) {
                break;
            }
            String line = receiveBuffer
                    .substring(0, pos)
                    .trim();
            receiveBuffer.delete(0, pos + 1);
            StatusManager.this.send(line);
        }
    }

    /**
     * ソケットで書き込む
     * 送信用キューが空になったら読み込み待ちに戻す
     * @param key 選択キー
     * @throws InterruptedException 割り込まれた場合
     */
    private void socketWritable(SelectionKey key) throws InterruptedException {
        while (!sendQueue.isEmpty()) {
            ByteBuffer buffer = sendQueue.peek();
            if (buffer == null) {
                continue;
            }
            try {
                socketChannel.write(buffer);
            } catch (IOException e) {
                // 切断された。socketReadable() と同じように、受信した行を全部処理してから閉じる
                forGUI.send(e);
                key.interestOps(0);
                StatusManager.this.send(new SocketClosed(key));
                return;
            }
            if (!buffer.hasRemaining()) {
                sendQueue.poll();
            } else {
                break;
            }
        }
        if (sendQueue.isEmpty()) {
            key.interestOps(SelectionKey.OP_READ);
        }
    }

    /** 将棋サーバから切断されたことの通知。
     * socketReadable() が待ちキューに積み、それより前に受信した行を処理し終わってから取り出す。
     * どの接続の切断かは、接続そのもの (閉じる必要がある) ではなく、その接続の SelectionKey で見分ける
     * @param key 切断された接続の SelectionKey
     */
    record SocketClosed(SelectionKey key) {
    }

    /** 将棋サーバから切断されたときの処理。
     * 終局の通知 (#WIN / #LOSE など) で終了処理が済んでいれば何もしない。
     * 対局中なら棋譜を送る終了処理を行い、連続実行なら再接続する
     * @param closed 切断の通知
     * @throws InterruptedException 割り込まれた場合
     */
    void invokeSocketClosed(SocketClosed closed) throws InterruptedException {
        if ((this.socketChannel == null) || (this.socketChannel.keyFor(selector) != closed.key())) {
            return;  // 終了処理が済んでいる (連続実行で、すでに次の接続をしている場合もある)
        }
        forGUI.send("socket closed by server");
        connectionLost();
    }

    /** socketが終結する
     * 最終の手を GUI に送り、待ったを生成する。連続実行の場合は再接続する
     */
    void finallySocket() {
        try {
            //
            flushAndStopSocket(); // 送り残し (LOGOUT など) を送ってから終了する
            //
            // 終わったメッセージ
            StatusManager.this.forGUI.send("close invokeMessageConnect()");
            //
            // 最終の手を送信する
            forGUI.send(new EngineKifuResponse(allTableList));
            //
            // 待ったの生成
            this.createTopOpBad();
            StatusManager.this.forGUI.send(String.format(Locale.ROOT, "%s (total=%d)",
                    BAD_MOVE_CHECK_FINISHED, topObBadAddTableSet.size()));
        } catch (InterruptedException ex) {
            // EMPTY
        } finally {
            scheduleReconnect(); // 繰り返しモードなら再接続する
        }
    }

    /** 送信用キューに残っているメッセージを送ってから、将棋サーバとの接続を閉じる。
     * sendSocket() は送信用キューに積むだけなので、すぐに閉じると LOGOUT などが送られない
     */
    void flushAndStopSocket() {
        final SocketChannel ch = this.socketChannel;
        if (ch != null) {
            // 送信バッファが空くのを、送信用のセレクターで待つ (sleep で待ち続けない)
            try (Selector writeSelector = Selector.open()) {
                ch.register(writeSelector, SelectionKey.OP_WRITE);
                final long limit = EngineClock.now() + FLUSH_TIMEOUT_MS;
                while (true) {
                    final ByteBuffer buffer = sendQueue.peek();
                    final long remain = limit - EngineClock.now();
                    if ((buffer == null) || (remain <= 0)) {
                        break;  // 送り終わった、または待ち時間を過ぎた
                    }
                    ch.write(buffer);
                    if (buffer.hasRemaining()) {
                        writeSelector.select(remain);  // 書けるようになるまで待つ
                        writeSelector.selectedKeys().clear();
                    } else {
                        sendQueue.poll();
                    }
                }
            } catch (IOException e) {
                // 送れなくても閉じる
            }
        }
        stopSocket();
    }

    /** 将棋サーバを停止する。
     * 送り残したメッセージは捨てる (次に接続したときに送らないように)
     */
    void stopSocket() {
        if ((this.serverState == ST.FIGHT) && gameRecord.isStarted()) {
            // 対局が終わった、または中断した: そこまでの棋譜を残す
            try {
                sendGameRecord(true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (this.serverState == ST.FIGHT) {
            stopEngines();  // やめさせないと、対局が終わっても先読みを続けて、電池を使い続ける
            waitingIdle = true;  // 先に立ててから確かめる (確かめた直後に止まっても、合図が届くように)
            notifyGameEnd();
        }
        this.serverState = ST.START;
        this.targetTime = 0;  // 残っていると、閉じた後に時間切れになり、対局していないのに手を選ぼうとする
        this.keepAliveTime = 0;
        this.sendQueue.clear();
        this.receiveBuffer.setLength(0);
        this.inPosition = false;
        if (socketChannel != null) {
            try {
                forGUI.send(new ConnectionResponse(false));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                if (selector != null) {
                    SelectionKey key = socketChannel.keyFor(selector);
                    if (key != null) {
                        key.cancel();
                    }
                    socketChannel.close();
                    wakeup();
                } else {
                    socketChannel.close();
                }
            } catch (IOException e) {
                // EMPTY
            }
            socketChannel = null;
        }
    }

    /** 送信用キュー */
    final Queue<ByteBuffer> sendQueue = new ArrayDeque<>();

    /** 将棋サーバにメッセージを送信する
     *
     * @param message 送信するメッセージ
     * @throws InterruptedException 割り込まれた場合
     */
    void sendSocket(String message) throws InterruptedException {
        sendSocket(message, message.trim());
    }

    /** 将棋サーバにメッセージを送信する (ログに出す文を変える)。
     * 指した手が送られないと、時間切れで負けるので、メモリが足りなければ、空けてからやり直す
     *
     * @param message 送信するメッセージ
     * @param log ログに出す文
     * @throws InterruptedException 割り込まれた場合
     */
    private void sendSocket(String message, String log) throws InterruptedException {
        for (;;) {
            final int size = sendQueue.size();
            try {
                sendSocketNow(message, log);
                return;
            } catch (OutOfMemoryError e) {
                if (size != sendQueue.size()) {
                    throw e;  // もう積んである (やり直すと、2 回送ってしまう)
                }
                recoverMemory();
            }
        }
    }

    /** 将棋サーバにメッセージを送信する (失敗しても、やり直さない)
     *
     * @param message 送信するメッセージ
     * @param log ログに出す文
     * @throws InterruptedException 割り込まれた場合
     */
    private void sendSocketNow(String message, String log) throws InterruptedException {
        if ((selector == null) || (socketChannel == null)) {
            forGUI.send("selector or socketChannel == null");
            return;
        }
        if (!message.isBlank()) {
            forGUI.send(">" + log);  // 接続を保つための空の行は、ログに出さない
        }
        if (keepAliveTime != 0) {
            keepAliveTime = EngineClock.now() + keepAliveMs;  // 前の送信から数える
        }
        sendQueue.add(ByteBuffer.wrap(message.getBytes(StandardCharsets.UTF_8)));
        SelectionKey key =
                socketChannel.keyFor(selector);
        if ((key == null) || !key.isValid() || (key.interestOps() == 0)) {
            // 将棋サーバから切断されて、終了処理を待っている。
            // 積んだメッセージ (LOGOUT など) は終了処理 (flushAndStopSocket()) で送れたら送る
            return;
        }
        // 送っている間も受信は止めない (送信が詰まっている間に来た指し手や終局の通知を取りこぼさない)
        key.interestOps(SelectionKey.OP_READ | SelectionKey.OP_WRITE);
        wakeup();
    }

    /**
     * データ処理をするもの
     * 将棋サーバとの状態に合わせて、ログインや対局のメッセージを処理する
     * @param data 将棋サーバからの文字列
     * @throws InterruptedException 割り込まれた場合
     * @throws IOException 将棋サーバとの通信に失敗した場合
     */
    protected void invokeMessageData(String data) throws InterruptedException, IOException {
        final String TOTAL_TIME = "Total_Time:";//300
        final String BYOYOMI = "Byoyomi:";//10
        final String DELAY = "Delay:";//3
        final String INCREMENT = "Increment:";//5
        final String TIME_UNIT = "Time_Unit:";//1sec

        if (data.isEmpty()) {
            return;  // 接続を保つための空の行への返事
        }
        // ログに展開する
        forGUI.send("<" + data);
        //
        if (data.startsWith("REJECT:")) {
            // 対局が成立しなかった (どちらかが AGREE しなかった)
            forGUI.send("Game rejected");
            sendSocket("LOGOUT\n");
            finallySocket();
            return;
        }
        if (serverState == ST.START) {
            if (!inPosition) {
                gameRecord.summary(data);
            }
            if (inPosition) {
                // BEGIN Position ～ END Position の中 (開始局面と、それまでの指し手)
                readPositionLine(data);
            } else if (data.startsWith("LOGIN:")) {
                // ログイン
                String[] split = data.split(" ");
                if ((split.length != 2) || (!split[1].equals("OK"))) {
                    // ログイン失敗を検知した
                    forGUI.send("Login failed");
                    stopSocket();
                    return;
                }
                loggedIn = true;
                // 対局が始まるまで、接続を保つための空の行を送る
                keepAliveTime = EngineClock.now() + keepAliveMs;
                if (this.connectData.extensionMode()) {
                    // CSA拡張モードのとき %%GAME をコールする
                    sendSocket("%%GAME " + this.connectData.gameName() + " " + this.connectData.senGo() + "\n");
                }
                //
                this.sumTime = 0L; // 初期時間を設定する
                //
            } else if (data.equals("BEGIN Game_Summary")) {
                // 前の対局の値が残らないように初期化する
                resetGameSummary();
            } else if (data.equals("BEGIN Position")) {
                inPosition = true;
                summaryTables.clear();
                summaryTables.add(Table.createNullTable());
            } else if (data.startsWith("Your_Turn:+")) {
                yourTurn = 0; // 先手
            } else if (data.startsWith("Your_Turn:-")) {
                yourTurn = 1; // 後手
            } else if (data.startsWith(TOTAL_TIME)) {
                totalTime = parseTime(data.substring(TOTAL_TIME.length()));
            } else if (data.startsWith(BYOYOMI)) {
                byoyomiTime = parseTime(data.substring(BYOYOMI.length()));
            } else if (data.startsWith(DELAY)) {
                delayTime = parseTime(data.substring(DELAY.length()));
            } else if (data.startsWith(INCREMENT)) {
                incrementTime = parseTime(data.substring(INCREMENT.length()));
            } else if (data.startsWith(MaxMoves.KEY)) {
                maxMoves = MaxMoves.parse(data.substring(MaxMoves.KEY.length()));
            } else if (data.startsWith(TIME_UNIT)) {
                timeUnitMs = parseTimeUnit(data.substring(TIME_UNIT.length()));
            } else if (data.equals("END Game_Summary")) {
                //
                allTableList.clear(); // クリアする
                resigned = false;
                if (summaryTables.isEmpty()) {
                    allTableList.add(new TableInfo(new Table(null, 0)));  // 平手
                } else {
                    for (Table table : summaryTables) {
                        allTableList.add(new TableInfo(table));
                    }
                }
                forGUI.send(new EngineKifuResponse(allTableList));
                //
                // 準備OKを渡す
                sendSocket("AGREE\n");
                serverState = ST.FIGHT;
                waitingIdle = false;
                forGUI.send(new GameStateResponse(true));
            }
        } else if (serverState == ST.FIGHT) {
            if (data.startsWith("%")) {
                // 投了や入玉宣言。使った時間は手番の側に足す
                gameRecord.command(data, allTableList.getLast().table.getSide());
                forGUI.send(gameRecord.timeLog(data));
            } else if (data.startsWith("#") && !data.startsWith("##")) {
                gameRecord.result(data);
            }
            if (data.startsWith("#RESIGN")) {
                resigned = true;  // 投了で終わった (このあとに #WIN か #LOSE が来る)
            }
            if (isGameEnd(data)) {
                // 終わった
                sendSocket("LOGOUT\n");
                //
                // 終了処理を起こす
                finallySocket();
            } else if (data.startsWith("LOGOUT:completed")) {
                // 終了する LOGOUT は出さなくてよい
                forGUI.send("Game over");
                stopSocket();
            } else if (data.startsWith("START")) {
                // 対局開始。自分の手番であれば指す
                keepAliveTime = 0;  // 対局中は、空の行を送らない
                reconnectCount = 0;
                startGame();
            } else if (data.startsWith("+")) {
                // 先手が指した(dataは指し手)。後手が次に指す
                if (yourTurn == 0) {
                    invokeYourTurn(data);
                    startPondering();  // 自分の手が通ったので、相手の手番の間に読む
                } else {
                    invokeMyTurn(data);
                }
            } else if (data.startsWith("-")) {
                // 後手が指した(dataは指し手)。先手が次に指す
                if (yourTurn == 0) {
                    invokeMyTurn(data);
                } else {
                    invokeYourTurn(data);
                    startPondering();  // 自分の手が通ったので、相手の手番の間に読む
                }
            }
        } else if (serverState == ST.CONNECT) {
            forGUI.send("invokeMessageData connect");
        }
    }

    /** 対局が終わったことを示すメッセージか。
     * #WIN / #LOSE / #DRAW は終局の理由 (#RESIGN、#TIME_UP、#SENNICHITE など) の後に来る。
     * #CHUDAN と #CENSORED の後には勝敗が来ないので、これも終局とする
     * @param data 将棋サーバからの文字列
     * @return 終局なら true
     */
    static boolean isGameEnd(String data) {
        return data.startsWith("#WIN")
                || data.startsWith("#LOSE")
                || data.startsWith("#DRAW")
                || data.startsWith("#CHUDAN")
                || data.startsWith("#CENSORED");
    }

    /** Game_Summary の Time_Unit の値 (1sec など) */
    private static final Pattern TIME_UNIT_VALUE = Pattern.compile("^(\\d{1,9})\\s*(msec|sec|min)$");

    /** Game_Summary の持ち時間などの値。小数点より下は使わない */
    private static final Pattern TIME_VALUE = Pattern.compile("^(\\d+)(\\.\\d*)?$");

    /** 持ち時間などの上限 (Time_Unit 単位)。けた数の多い値が来ても、計算があふれないようにする */
    static final long TIME_VALUE_MAX = 999_999_999L;

    /** Game_Summary の持ち時間などの値を読む。
     * ここで例外を出すと、対局が始まる前に接続を閉じてしまうので、読めない値は 0 とみなす
     * @param value Total_Time や Increment の値
     * @return 時間 (Time_Unit 単位)。0 以上 TIME_VALUE_MAX 以下
     */
    static long parseTime(String value) {
        final Matcher m = TIME_VALUE.matcher(value.trim());
        if (!m.matches()) {
            return 0;
        }
        final String digits = m.group(1);
        return (18 < digits.length()) ? TIME_VALUE_MAX : Math.min(TIME_VALUE_MAX, Long.parseLong(digits));
    }

    /** Time_Unit の値をミリ秒にする
     * @param value Time_Unit の値 (1sec、1min、1msec など)
     * @return 時間の単位 (ミリ秒)。読めない場合は 1 秒
     */
    static long parseTimeUnit(String value) {
        final Matcher m = TIME_UNIT_VALUE.matcher(value.trim());
        if (!m.matches()) {
            return 1000L;
        }
        final long n = Long.parseLong(m.group(1));
        return switch (m.group(2)) {
            case "msec" -> n;
            case "min" -> n * 60_000L;
            default -> n * 1000L;
        };
    }

    /** Game_Summary で受け取る値を初期化する */
    private void resetGameSummary() {
        gameRecord = new GameRecord();
        totalTime = 0;
        byoyomiTime = 0;
        delayTime = 0;
        incrementTime = 0;
        timeUnitMs = 1000L;
        maxMoves = MaxMoves.DEFAULT;
        sumTime = 0;
        myMoveCount = 0;
        bookMoves = 0;
        yourTurn = 0;
        inPosition = false;
        summaryTables.clear();
    }

    /** Game_Summary の BEGIN Position ～ END Position の 1 行を読む
     * @param line 将棋サーバからの文字列
     */
    void readPositionLine(String line) {
        if (line.equals("END Position")) {
            inPosition = false;
            return;
        }
        final Table now = summaryTables.getLast();
        if (line.startsWith("P")) {
            gameRecord.position(line);
            TableDefine.readCsaPositionLine(now, line);
        } else if (line.startsWith("+") || line.startsWith("-")) {
            final int te = Table.changeTeStringToInt(line);
            if (te == 0) {
                // 局面の最後の「+」「-」は手番
                gameRecord.position(line);
                now.setSide(line.startsWith("+") ? 0 : 1);
                now.endForCSAProtocol();
            } else {
                // 途中から始める対局の、それまでの指し手
                summaryTables.add(new Table(now, te));
                countTime(line);
            }
        }
    }

    /** 指し手を棋譜に記録し、自分が指した手なら、使った時間と手数を数える
     * @param teString CSA サーバプロトコルの指し手情報 (+7776FU,T12 など)
     */
    private void countTime(String teString) {
        gameRecord.move(teString);
        final int side = teString.startsWith("+") ? 0 : 1;
        if (side == yourTurn) {
            this.sumTime += Table.changeTeStringToTime(teString);
            this.myMoveCount++;
        }
    }

    /** 対局開始 (START) の処理。自分の手番なら指す
     * @throws InterruptedException 割り込まれた場合
     */
    private void startGame() throws InterruptedException {
        needThinking = false;
        gameRecord.start();
        final Table last = allTableList.getLast().table;
        if (last.getSide() != yourTurn) {
            return;  // 相手が先に指す
        }
        if ((allTableList.size() == 1) && last.equals(new Table(null, 0))) {
            // 平手の初手は決め打ち
            sendSocket("+2726FU\n");
            return;
        }
        startThinking();
    }

    /** 対戦相手の手を処理する
     * 指し手を棋譜に追加して GUI に送る
     * @param teString CSA サーバプロトコルの指し手情報
     * @throws InterruptedException 割り込まれた場合
     */
    public void invokeYourTurn(String teString) throws InterruptedException {
        addMove(teString);
        countTime(teString);  // 自分の手なら、使った時間を数える
        forGUI.send(gameRecord.timeLog(teString));  // 1 手の消費時間と、両者の累計
        forGUI.send(new EngineKifuResponse(allTableList));
        //
        // 待ち時間を決める
        targetTime = 0; // 無限待ち
    }

    /** 指し手を局面のリストに加える。加え損ねると、以後の局面がずれて反則負けになるので、
     * メモリが足りなければ、空けてからやり直す
     * @param teString CSA サーバプロトコルの指し手情報
     * @throws InterruptedException 割り込まれた場合
     */
    private void addMove(String teString) throws InterruptedException {
        for (;;) {
            try {
                final int te = Table.changeTeStringToInt(teString);
                allTableList.add(new TableInfo(new Table(allTableList.getLast().table, te)));
                return;
            } catch (OutOfMemoryError e) {
                recoverMemory();
            }
        }
    }

    /** 自分の手を指す
     * 相手の指し手を反映したあと、待ち時間を決めて全エンジンに思考を要求する
     *
     * @param teString CSA サーバプロトコルの指し手情報
     * @throws InterruptedException 割り込まれた場合
     */
    public void invokeMyTurn(String teString) throws InterruptedException {
        // 指し手を反映する
        needThinking = true;
        invokeYourTurn(teString);
        startThinking();
    }

    /** 相手の手番の間に読む (先読み) ことを全エンジンに要求する。
     * 結果は返ってこない。相手が指して思考を要求すると、先読みはすぐにやめる
     * @throws InterruptedException 割り込まれた場合
     */
    private void startPondering() throws InterruptedException {
        final EnginePonder ponder = new EnginePonder(
                new ArrayList<>(allTableList), allTableList.size(), maxMoves);
        for (EngineStatus engineStatus: engineStatusList) {
            engineStatus.engine.send(ponder);
        }
    }

    /** 対局に使うエンジンが、1 つでもまだ動いているか
     * @return true: 動いているものがある、false: 全部止まっている
     */
    private boolean enginesBusy() {
        return engineStatusList.stream().anyMatch(status -> !status.engine.isIdle());
    }

    /** 対局が終わった後、エンジンが全部止まっていたら、対局が終わったことを GUI に知らせる。
     * 止まりきる前に知らせると、ボタンが押せるようになり、同じエンジンを 2 つのスレッドで動かしてしまう */
    private void notifyGameEnd() {
        if (!waitingIdle || enginesBusy()) {
            return;
        }
        waitingIdle = false;
        try {
            forGUI.send(new GameStateResponse(false));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 全エンジンに考えるのをやめさせ、後から届いた応答を無視する */
    private void stopEngines() {
        engineTurn = -1;
        for (EngineStatus status : engineStatusList) {
            status.engine.stopThinking();
            status.setEngineResponse(false);  // フラグを落とす
        }
    }

    /** 全エンジンに思考を要求する (待ち時間も決める)。
     * 入玉宣言できる局面 (24 点法) では、考えずに必ず宣言する
     * @throws InterruptedException 割り込まれた場合
     */
    private void startThinking() throws InterruptedException {
        needThinking = true;
        final String declaration = allTableList.getLast().table.getDeclaration();
        if (declaration != null) {
            targetTime = 0;   // 待ちを無限にする
            stopEngines();  // 先読みをやめさせる
            // 将棋サーバから #JISHOGI と #WIN / #DRAW が来たら、終了処理をする
            needThinking = false;
            sendSocket(declaration + "\n");
            return;
        }
        for (EngineStatus engineStatus: engineStatusList) {
            // エンジンフラグを落とす
            engineStatus.setEngineResponse(false);
        }
        // 待ち時間を決める (エンジン以外の処理の時間は computeThinkMs() で引く)
        long sleepTime = this.getSleepTime();
        final long remainMs = (totalTime + (myMoveCount * incrementTime) - sumTime + byoyomiTime) * timeUnitMs;
        final long normalTime = EngineClock.now() + computeThinkMs(sleepTime, remainMs, timeUnitMs);
        //
        // 評価が大きく動いたときは、探索エンジンが extendedTime まで考える。
        // それ以外は normalTime で全エンジンが応答するので、ここでは延長した時刻まで待つ。
        // マニュアルモードは人が指すのを待つので、延長しない
        final boolean manual = (this.connectData != null) && this.connectData.manualMode();
        final long extraTime = manual ? 0 : computeExtraTime(totalTime, incrementTime, byoyomiTime,
                sumTime, myMoveCount, timeUnitMs, sleepTime, maxMoves);
        targetTime = normalTime + (1000L * extraTime);
        //
        // リクエスト要求を作る
        engineTurn = allTableList.size();
        EngineRequest re = new EngineRequest(
                this, engineTurn, allTableList, false, normalTime, targetTime, maxMoves);
        //
        // エンジンを叩き起こす
        for (EngineStatus engineStatus: engineStatusList) {
            engineStatus.engine.send(re);
        }
        needThinking = false;
    }

    /**
     * エンジンからの戻り値
     * 必要なエンジンの応答が揃うか、タイムアウトしたら、優先度の高いエンジンの手を将棋サーバに送る。
     * 指せる手が無い場合は投了する
     * @param response 将棋エンジンの戻り値 (タイムアウト時は null)
     * @param timeout タイムアウトなら true
     * @throws InterruptedException 割り込まれた場合
     */
    public void invokeEngine(EngineResponse response, boolean timeout)
            throws InterruptedException {
        if (engineTurn != allTableList.size()) {
            // この手番ではもう手を送った、または考えさせていない。
            // ここで送ると、同じ手番で 2 回指したことになり、反則負けになる
            return;
        }
        // フラグ立て
        if (response != null) {
            if (response.turn() == allTableList.size()) {
                for (EngineStatus status : engineStatusList) {
                    if (response.cls().equals(status.engine.getClass())) {
                        status.setEngineResponse(true);
                    }
                }
            }
        }
        //
        // 他のエンジンの終了を待つか確認する
        if (! timeout) {  // タイムアウトフラグが既に立っているなら見る必要なし
            timeout = true; // 全て応答があるなら True
            for (EngineStatus status : engineStatusList) {
                if ((this.connectData != null)
                        && (!this.connectData.manualMode())
                        && (status.engine instanceof EngineManual)) {
                    // マニュアルモードが false のときでかつマニュアルエンジンのとき
                    continue; // マニュアルエンジンは無視する
                }
                if (! status.getEngineResponse()) {
                    // ステータスフラグは落ちている
                    timeout = false;  // 終わってない処理がある
                    break;
                }
                // ステータスフラグが立っている
                //
                if ((status.engine.getNow() == null)
                    || (status.engine.getNow().te() == TableDefine.LOS)) {
                    // ステータスフラグは立ったが、手は見つからない
                    // ※注：詰みエンジンがステータスは返すが不詰み(LOS)を返す時がある
                    continue;
                }
                if (status.decide) {
                    // 決定フラグが立っていて、相手が見つかっているならその時点で終了
                    break;
                }
                // 決定フラグは立っていないときは continue
            }
        }
        //
        // 他のエンジンの終了を待つか必要があるので以降は行わない
        if (! timeout) {
            return;
        }
        //
        // timeout発生
        targetTime = 0; // 待ちを無限に変更する
        //
        final EngineResponse target = chooseResponse(engineStatusList, allTableList.getLast(), allTableList.size());
        final int te = target.te();
        if (te == TableDefine.LOS) {
            stopEngines();  // この手番の後からやってきた応答は無視する
            //
            // 詰んだ (指せる手が無い) ので投了する。
            // ここで接続を閉じると %TORYO が送られないので、閉じない。
            // 将棋サーバから #RESIGN と #LOSE が来たら、終了処理をする
            sendSocket("%TORYO\n");
            return;
        }
        // 詰んでなければ指し手を送信する
        final String move = Table.changeTeIntToString(te) + (isEvalComment() ? evalComment(target) : "") + "\n";
        this.forGUI.send("engine=" + target.cls().getName());
        stopEngines();  // この手番の後からやってきた応答は無視する (この後は、選び直せない)
        if (target.cls() == EngineDatabase.class) {
            bookMoves = myMoveCount + 1;  // この後から、長く考える手を数える
        }
        sendSocket(move);
        //
    }

    /**
     * 将棋サーバに送る手を選ぶ。優先度の高いエンジンから順に、今の局面についての応答を探す。
     * <p>
     * タイムアウトしたときは、エンジンが要求をまだ受け取っていないことがある。そのときの getNow() は、
     * 先読みの途中の結果 (相手の手番の局面で読んだ、相手の手) や、前の手番の応答なので、送ると反則負けになる。
     * そこで、指す前の局面が今の局面と違う応答は使わない。
     * 使える応答が 1 つも無ければ、今の局面の合法手をランダムに選ぶ
     * </p>
     * @param statusList エンジンのリスト (優先度の高い順)
     * @param now 今の局面 (自分の手番)
     * @param turn 手数
     * @return 選んだ応答 (合法手が無い場合は、te() が LOS の応答)
     */
    static EngineResponse chooseResponse(List<EngineStatus> statusList, TableInfo now, int turn) {
        for (EngineStatus status : statusList) {
            final EngineResponse res = status.engine.getNow();  // ほかのスレッドが変えるので、1 回だけ読む
            if ((res != null) && now.table.equals(res.oldTable()) && (res.te() != TableDefine.LOS)) {
                return res;
            }
        }
        final EngineRandom random = new EngineRandom();
        random.createNow(new EngineRequest(null, turn, List.of(now), false, 0));
        return random.getNow();
    }

    /** 詰みのときに送る評価値 (先手の勝ちなら正、後手の勝ちなら負) */
    static final int MATE_SCORE = 100_000;

    /** 指し手の後ろに付ける評価値のコメントを作る。
     * 将棋サーバ (shogi-server) の棋譜に残り、相手には届かない。
     * 評価値は先手が良ければ正の点数で、勝率 p を 600 * ln(p / (1 - p)) で直す。
     * 評価値の無い手 (定跡、手動、ランダム) には付けない。
     * 送るのは isEvalComment() が true のときだけ
     * @param response 指す手を決めたエンジンの応答
     * @return {@code ,'* 123} の形のコメント (付けない場合は空文字列)
     */
    static String evalComment(EngineResponse response) {
        final float eval = response.eval();
        final int score;
        if (response.cls() == EnginePnDn.class) {
            if ((0f < eval) && (eval < 1f)) {
                return "";  // 詰みではない
            }
            score = (eval <= 0f) ? -MATE_SCORE : MATE_SCORE;
        } else if ((response.cls() == EngineExplorerPuct.class) || (response.cls() == EngineExplorerMinMax.class)) {
            if (eval <= EngineExplorerMinMax.MIN_VALUE) {
                score = -MATE_SCORE;
            } else if (EngineExplorerMinMax.MAX_VALUE <= eval) {
                score = MATE_SCORE;
            } else {
                final double p = Math.clamp(eval, 0.0001, 0.9999);
                score = (int) Math.round(600 * Math.log(p / (1 - p)));
            }
        } else {
            return "";
        }
        return ",'* " + score;
    }

    /** マニュアルエンジンからの指示要求
     * id で指定されたエンジンを直接呼び出し、結果を表示用に返す
     * @param manual マニュアルエンジンへの指示要求
     */
    public void requestManualEngine(MessageManualRequest manual) {
        OldNewTable oldNewTable = manual.oldNewTable();
        String id = manual.id();
        //
        Engine engine = null;
        for (EngineStatus target : engineStatusList) {
            if (target.engine.getEngineId().equals(id)) {
                engine = target.engine;
                break;
            }
        }
        if (engine == null) {
            for (Engine target : engineEtcList) {
                if (target.getEngineId().equals(id)) {
                    engine = target;
                    break;
                }
            }
        }
        if (engine == null) {
            try {
                forGUI.send("No id id=" + id);
            } catch (InterruptedException e) {
                // EMPTY
            }
            return;
        }
        List<TableInfo> addTableList = List.of(new TableInfo(oldNewTable.newTable()));
        // MinMax は時間制限が無いと長く止まることがあるので、MCTS (PUCT) と同じ時間で打ち切る
        final long limit = (engine == explorerMinMax)
                ? (EngineClock.now() + EngineExplorerPuct.NO_LIMIT_MS) : 0;
        EngineRequest req = new EngineRequest(
                this, manual.turn(), addTableList, true, limit);
        // 手動でcreateを呼ぶ。
        // エンジンが先読み中なら、やめさせてから呼ぶ (同じエンジンを 2 つのスレッドで動かさない)
        engine.createNowExclusive(req);
        try {
            // 結果を手動で返す
            EngineResponse result = engine.getNow();
            if (result == null) {
                forGUI().send("engine.getNow()==null, e=" + engine.getEngineId());
            } else {
                forGUI().send(manualResultMessage(engine.getEngineId(), result));
                req.forResult().send(withShownRow(result, oldNewTable.newTable()));
            }
        } catch(InterruptedException e) {
            // EMPTY
        }
    }

    /** 表示する行が無い結果に、調べた局面の行を付ける。
     * 勝ち負けが決まっている局面では、指せる手が無いので、勝ち負けの行だけにする
     * @param result エンジンの戻り値
     * @param table 調べた局面
     * @return 1 行以上ある結果
     */
    static EngineResponse withShownRow(EngineResponse result, Table table) {
        final List<? extends TableInfo> list = result.displayList();
        final EndInfo end = EndInfo.of(table);
        if ((end == null) && (list != null) && !list.isEmpty()) {
            return result;
        }
        return new EngineResponse(result.turn(), result.oldTable(), result.newTable(), result.cls(),
                List.of((end != null) ? end : new TableInfo(table)), (end != null) ? end.eval : result.eval());
    }

    /** 手動で探索し終えたときに GUI に知らせる文を作る
     * 例: manual engine=minmax te=▲７六歩/+7776FU eval=0.523
     * @param engineId 探索したエンジンの id
     * @param result エンジンの戻り値
     * @return GUI に知らせる文
     */
    static String manualResultMessage(String engineId, EngineResponse result) {
        final int te = result.te();
        return String.format(Locale.ROOT, "manual engine=%s te=%s/%s eval=%.3f",
                engineId, Table.changeTeIntToKangiString(result.oldTable(), te), Table.changeTeIntToString(te), result.eval());
    }

    /**
     * エンジンからの戻り処理(画面表示用)
     * 表示用リストを MessageDisplayResponse にして GUI に送る
     * @param response 将棋エンジンの戻り値
     * @throws InterruptedException 割り込まれた場合
     */
    public void invokeDisplay(EngineResponse response) throws InterruptedException {
        if (response == null) {
            forGUI.send("invokeDisplay() response==null");
            return;
        }
        List<? extends TableInfo> displayList = response.displayList();
        if (displayList == null) {
            forGUI.send("invokeDisplay() displayList==null");
            return;
        }
        MessageDisplayResponse res = new MessageDisplayResponse(displayList);
        forGUI.send(res);
    }

    /** 手のリストの中から最高にダメな手を探して topObBadAddTableSet に追加する。
     * 要するに「まった」を掛けて、ダメな手を指さないように学習する。
     * 最後の局面が詰んでいない場合は何もしない (投了で終わった場合は、投了した側が負けとして探す)
     */
    private void createTopOpBad() {
        if (allTableList.isEmpty() || (engineRecordEval == null)) {
            return; // 空、または評価に使うエンジンが無い (モデルを読み込む前) なら処理しない
        }
        Table lastTable = allTableList.getLast().table;
        if (!resigned && !lastTable.createChild().isEmpty()) {
            return; // 詰んでいない、投了でもない (時間切れ、千日手など) なら処理しない
        }
        // 詰んだ側も、投了した側も、最後の局面の手番の側 (CSA では手番の側が投了する)
        int losSide = lastTable.getSide();
        //
        // 評価値を取得する
        EngineRequest req = new EngineRequest(
                null, allTableList.size(), allTableList, true, 0);
        engineRecordEval.createNow(req);
        EngineResponse res = engineRecordEval.getNow();
        List<? extends TableInfo> teTableList =
                (res != null) ? res.displayList() : new ArrayList<>();
        //
        // ここから、負けの原因になった手を探す
        try {
            // 評価値が取れない局面は teTableList から抜けるので、全局面がそろっているときだけ、
            // 待ったする手を決定する (抜けていると、続いていない局面どうしを比べてしまう)
            if (teTableList.size() == allTableList.size()) {
                registerBadTable(teTableList, losSide);
            }
            invokeDisplay(res); // 結果を表示する
        } catch (InterruptedException e) {
            // EMPTY
        }
    }

    /** ダメな手を探して topObBadAddTableSet に追加し、新しく登録した場合だけ GUI に知らせる。
     * 勝率は、その手を指す前と指した後の平均 (どちらも先手視点。getBadMove() を参照)。
     * 例: bad move added: 30 turn 後手△７三香打/-0073KY 0.480 -&gt; 0.610 (total=1)
     * @param teTableList 評価値付き棋譜リスト (eval は先手視点の勝率)
     * @param losSide 負けた側の手番 (0:先手, 1:後手)
     * @throws InterruptedException 割り込まれた場合
     */
    void registerBadTable(List<? extends TableInfo> teTableList, int losSide) throws InterruptedException {
        final BadMove bad = getBadMove(teTableList, losSide);
        if ((bad == null) || ! topObBadAddTableSet.add(bad.table())) {
            return; // ダメな手が無い、または登録済み
        }
        forGUI.send(String.format(Locale.ROOT,
                "bad move added: %d turn %s %.3f -> %.3f (total=%d)",
                bad.turn(), bad.table().table.display(teTableList.get(bad.turn() - 1).table),
                bad.before(), bad.after(), topObBadAddTableSet.size()));
    }

    /** ダメな手
     * @param table 指した直後の局面
     * @param turn 何手目か
     * @param before 指す前の勝率 (先手視点。平均)
     * @param after 指した後の勝率 (先手視点。平均)
     */
    record BadMove(TableInfo table, int turn, float before, float after) { }

    /** 対局が終わった後の悪手の確認が終わったことを GUI に知らせる文字列の先頭。
     * 悪手を覚えておく道具 (tool の CsaMyAppBridge) は、これを受け取ってから保存して終わる */
    public static final String BAD_MOVE_CHECK_FINISHED = "bad move check finished";

    /** 悪手と判定する最小の勝率低下量 (平均どうしの差) */
    static final float BAD_MOVE_THRESHOLD = 0.10f;

    /** 悪手と判定する、その手だけでの最小の勝率低下量。
     * 平均は前後の手の分も混ざるので、その手では下がっていない手を除く */
    static final float BAD_MOVE_MIN_DROP = 0.05f;

    /** 指す前の勝率 (負けた側) がこれより低い手は、もう負けが決まった後の手なので、悪手の対象にしない */
    static final float BAD_MOVE_MIN_RATE = 0.35f;

    /** 悪手の対象にしない序盤の手数。序盤は普通の手でも評価値が大きく揺れるので、この手数までは登録しない */
    static final int BAD_MOVE_SKIP_TURNS = 10;

    /** 負けの原因になった手を取得する。
     * 負けた側が指した手のうち、まだ負けが決まっていない局面 (BAD_MOVE_MIN_RATE 以上) で指して、
     * その後も勝率が戻らなかった手から、最も勝率を落とした手を返す。
     * <ul>
     * <li>評価値は 1 局面ごとに 0.1 くらいばらつくので、指す前と指した後のそれぞれで、
     *     負けた側の手番の局面 2 つの平均を比べる。一時的に下がってすぐ戻った手は選ばれにくい</li>
     * <li>評価値は手番側を少し高く見るので、相手の手番の局面とは比べない</li>
     * <li>相手が応じていない最後の手と、序盤の BAD_MOVE_SKIP_TURNS 手までは対象にしない</li>
     * </ul>
     *
     * @param teTableList 評価値付き棋譜リスト (eval は先手視点の勝率。途中の局面が抜けていないこと)
     * @param losSide 負けた側の手番 (0:先手, 1:後手)
     * @return 負けの原因になった手。無ければ null
     */
    static BadMove getBadMove(List<? extends TableInfo> teTableList, int losSide) {
        BadMove worst = null;
        float worstDrop = 0f;
        for (int i = BAD_MOVE_SKIP_TURNS + 1; i + 1 < teTableList.size(); i++) {
            if (teTableList.get(i - 1).table.getSide() != losSide) {
                continue; // 負けた側が指した手だけを見る
            }
            final float before = loserRate(teTableList, i - 1, losSide);
            final float drop = before - loserRate(teTableList, i + 1, losSide);
            // NaN (評価値が無い) のときも対象にしない
            if (!(BAD_MOVE_MIN_RATE <= before) || !(BAD_MOVE_MIN_DROP <= drop)) {
                continue; // もう負けが決まっている、またはこの手では下がっていない
            }
            final float beforeMean = meanRate(before, loserRate(teTableList, i - 3, losSide));
            final float afterMean = meanRate(before - drop, loserRate(teTableList, i + 3, losSide));
            final float meanDrop = beforeMean - afterMean;
            if ((BAD_MOVE_THRESHOLD <= meanDrop) && (worstDrop < meanDrop)) { // 同じ低下量なら先に指した手を優先
                worstDrop = meanDrop;
                worst = new BadMove(teTableList.get(i), i,
                        (losSide == 0) ? beforeMean : (1f - beforeMean),
                        (losSide == 0) ? afterMean : (1f - afterMean));
            }
        }
        return worst;
    }

    /** 負けた側から見た勝率
     * @param teTableList 評価値付き棋譜リスト
     * @param index 局面の番号
     * @param losSide 負けた側の手番 (0:先手, 1:後手)
     * @return 勝率 (0～1)。局面や評価値が無ければ NaN
     */
    private static float loserRate(List<? extends TableInfo> teTableList, int index, int losSide) {
        if ((index < 0) || (teTableList.size() <= index)
                || !(teTableList.get(index) instanceof EvalInfo t)) {
            return Float.NaN;
        }
        return (losSide == 0) ? t.eval : (1f - t.eval);
    }

    /** 勝率の平均
     * @param rate 勝率
     * @param other もう 1 つの勝率 (無ければ NaN)
     * @return 平均 (other が無ければ rate のまま)
     */
    private static float meanRate(float rate, float other) {
        return Float.isNaN(other) ? rate : ((rate + other) / 2f);
    }
}
