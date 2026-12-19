package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.TensoInterface;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.AbstractTable;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.CancelledKeyException;
import java.nio.channels.Pipe;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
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

    /** 1 局で自分が指す手の数の見込み。残りの持ち時間を (この数 - 指した手の数) 手で配分する */
    static final long EXPECTED_MY_MOVES = 45;

    /** 配分する手数の下限。長い対局になっても、残りの持ち時間をこの手数より速くは使わない */
    static final long MIN_MOVES_LEFT = 15;

    /** 時間切れにならないように残しておく時間 (秒) */
    static final long SLEEP_SAFETY_TIME = 2;

    /** 切れ負け (加算時間も秒読みも無い) の対局で、配分に使わずに最後まで取っておく持ち時間 (秒)。
     * 終盤が長引いても、この時間で SLEEP_MIN_TIME 秒ずつ指し続けられるようにする */
    static final long SUDDEN_DEATH_RESERVE = 60;

    /** 評価が大きく動いた手で、配分した持ち時間の何倍まで追加して考えてよいか */
    static final long EXTEND_RATE = 2;

    /** 1 局で自分が指す手の数の上限 (将棋サーバの Max_Moves 256 手の半分)。
     * 切れ負けの対局では、ここまで SLEEP_MIN_TIME 秒ずつ指せる時間を割ってまで延長しない */
    static final long MAX_MY_MOVES = 128;

    /** データベース */
    private MainDatabase database;

    /** 評価値用 (TensorFlow のインタフェース) */
    private TensoInterface lInterface;

    /** 待ちキュー。
     * 将棋サーバから受信した行は、セレクターのスレッド自身が積んで、同じスレッドが取り出す。
     * 上限があると、1 回にたくさんの行を受信したときに積む側が待ち続けて止まるので、上限を付けない
     */
    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();

    /** GUI への通知先 */
    private SendListener forGUI = null;

    /** 将棋サーバ用のソケット */
    private SocketChannel socketChannel = null;

    /** 将棋サーバとの状態 */
    private ST serverState = ST.START;

    /** 指し手の情報 */
    private final List<AbstractTable> allTableList = new ArrayList<>();

    /** 最高にダメな手のリスト */
    private final Set<AbstractTable> topObBadAddTableSet = new HashSet<>();

    /** エンジンの情報 (スレッドで動かして対局に使うエンジン) */
    private final List<EngineStatus> engineStatusList = new ArrayList<>();

    /** エンジンの情報 (スレッド化せず、GUI からの表示要求に使うエンジン) */
    private final List<Engine> engineEtcList = new ArrayList<>();

    /** 棋譜情報を eval化するためのエンジン */
    private EngineRecordEval engineRecordEval;

    /** 探索用のエンジン */
    private EngineExplorerMinMax explorer;

    /** ランダムのエンジン */
    private EngineRandom random;

    /** エンジンのターン */
    private int engineTurn = -1;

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

    /** 時間の単位 (ミリ秒)。Game_Summary の Time_Unit で決まる */
    private long timeUnitMs = 1000L;

    /** Game_Summary の BEGIN Position ～ END Position を読んでいる途中なら true */
    private boolean inPosition = false;

    /** Game_Summary で受け取った局面 (開始局面と、それまでに指された手の後の局面) */
    private final List<Table> summaryTables = new ArrayList<>();

    /** 将棋サーバへの接続を待つ時間 (ミリ秒) */
    static final long CONNECT_TIMEOUT_MS = 10_000L;

    /** 接続を閉じる前に、送り残したメッセージを送るのを待つ時間 (ミリ秒) */
    static final long FLUSH_TIMEOUT_MS = 1_000L;

    /** 接続用データ */
    private MessageConnectRequest connectData;

    /** エンジンをまとめて合議するための時間と、指し手がサーバに届くまでの時間。
     * 実機は推論を止めるのと Wi-Fi に時間がかかり、サーバは使った時間を秒単位で数えるので、1 秒見ておく。
     * 単位は milliseconds
     */
    private final static long AFTER_TRANSACTION_TIME = 1000L;

    /** 探索用のエンジンの取得
     * @return 探索用のエンジン
     */
    public EngineExplorerMinMax explorer() {
        return this.explorer;
    }

    /** セレクターの作成 */
    public final Selector selector;

    /** パイプの作成 */
    public final Pipe pipe;

    /** 1 手に使う時間 (秒) を決める
     * 残りの持ち時間を、この先に指す手の数の見込みで配分する (computeSleepTime() を参照)
     *
     * @return 1 手に使う時間 (秒)
     * @throws InterruptedException 割り込まれた場合
     */
    public long getSleepTime() throws InterruptedException {
        final long time = computeSleepTime(totalTime, incrementTime, byoyomiTime, delayTime,
                sumTime, myMoveCount, timeUnitMs);
        forGUI.send("st=" + time + " s=" + this.sumTime
                + " tt=" + totalTime + " it=" + incrementTime + " bt=" + byoyomiTime);
        return time;
    }

    /** 1 手に使う時間 (秒) を、持ち時間から計算する
     * <ul>
     * <li>持ち時間・加算時間・秒読みが全部無い (時間制限が無い) 場合は SLEEP_NO_LIMIT_TIME 秒</li>
     * <li>残りの持ち時間を、この先に指す手の数の見込み (EXPECTED_MY_MOVES - 指した手の数。
     *     ただし MIN_MOVES_LEFT 以上) で割り、この手で使える加算時間と秒読みを足す。
     *     切れ負け (加算時間も秒読みも無い) の場合は、SUDDEN_DEATH_RESERVE 秒を配分に使わずに残す</li>
     * <li>SLEEP_MIN_TIME 秒以上、SLEEP_MAX_TIME 秒以下にする</li>
     * <li>使える時間 (残りの持ち時間 + 秒読み + 遅延時間) から SLEEP_SAFETY_TIME 秒を残す
     *     (下限より優先する。ただし 1 秒より短くはしない)</li>
     * </ul>
     * 例: 持ち時間 1500 秒・加算 0 の対局で、序盤の 15 手を定跡 (0 秒) で指すと、16 手目は
     * (1500 - 60) ÷ 30 = 48 秒。30 手を過ぎると、残りから 60 秒を除いた分の 1/15 ずつになって短くなっていく。
     * 最後の 60 秒は、終盤が長引いたときに 2 秒ずつ指すために取っておく。
     * (以前は 60 手で配分していたので、実戦では 1,500 秒のうち 473 秒しか使わずに負けていた)
     *
     * @param totalTime 持ち時間 (Time_Unit 単位)
     * @param incrementTime 1 手ごとの加算時間 (Time_Unit 単位)
     * @param byoyomiTime 秒読み (Time_Unit 単位)
     * @param delayTime 遅延時間 (Time_Unit 単位)
     * @param sumTime 自分が使った時間 (Time_Unit 単位)
     * @param myMoveCount 自分が指した手の数
     * @param timeUnitMs Time_Unit (ミリ秒)
     * @return 1 手に使う時間 (秒)
     */
    static long computeSleepTime(long totalTime, long incrementTime, long byoyomiTime, long delayTime,
                                 long sumTime, int myMoveCount, long timeUnitMs) {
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
        final long movesLeft = Math.max(MIN_MOVES_LEFT, EXPECTED_MY_MOVES - myMoveCount);
        long time = (Math.max(0, mainRemain - reserve) / movesLeft) + Math.min(increment, mainRemain) + byoyomi;
        time = Math.clamp(time, SLEEP_MIN_TIME, SLEEP_MAX_TIME);
        //
        // 時間切れにならないように、使える時間から少し残す。
        // 下限 (SLEEP_MIN_TIME) より優先する (残りがほとんど無いときに下限の時間を使うと時間切れになる)
        final long available = mainRemain + byoyomi + delay - SLEEP_SAFETY_TIME;
        time = Math.min(time, available);
        return Math.max(time, 1);
    }

    /** 評価が大きく動いた手で、computeSleepTime() に追加して使ってよい時間 (秒) を計算する。
     * 残りの持ち時間の配分 (加算時間と秒読みは含めない) の EXTEND_RATE 倍まで。
     * 合計が SLEEP_MAX_TIME 秒を超えないようにし、取っておく時間 (切れ負けの SUDDEN_DEATH_RESERVE 秒と
     * SLEEP_SAFETY_TIME 秒) には手を付けない。切れ負けでは、対局が長引いても MAX_MY_MOVES 手まで
     * SLEEP_MIN_TIME 秒ずつ指せる時間も残す。時間制限が無い対局では延長しない
     *
     * @param totalTime 持ち時間 (Time_Unit 単位)
     * @param incrementTime 1 手ごとの加算時間 (Time_Unit 単位)
     * @param byoyomiTime 秒読み (Time_Unit 単位)
     * @param sumTime 自分が使った時間 (Time_Unit 単位)
     * @param myMoveCount 自分が指した手の数
     * @param timeUnitMs Time_Unit (ミリ秒)
     * @param sleepTime computeSleepTime() で決めた時間 (秒)
     * @return 追加して使ってよい時間 (秒)。延長できないときは 0
     */
    static long computeExtraTime(long totalTime, long incrementTime, long byoyomiTime,
                                 long sumTime, int myMoveCount, long timeUnitMs, long sleepTime) {
        if ((totalTime == 0) && (incrementTime == 0) && (byoyomiTime == 0)) {
            return 0;
        }
        final long mainRemain = Math.max(0,
                (totalTime + (myMoveCount * incrementTime) - sumTime) * timeUnitMs / 1000L);
        final boolean suddenDeath = (incrementTime == 0) && (byoyomiTime == 0);
        final long reserve = suddenDeath ? SUDDEN_DEATH_RESERVE : 0;
        final long usable = Math.max(0, mainRemain - reserve);
        final long movesLeft = Math.max(MIN_MOVES_LEFT, EXPECTED_MY_MOVES - myMoveCount);
        long extra = usable / movesLeft * EXTEND_RATE;
        extra = Math.min(extra, SLEEP_MAX_TIME - sleepTime);
        extra = Math.min(extra, usable - sleepTime - SLEEP_SAFETY_TIME);
        if (suddenDeath) {
            final long keep = SLEEP_MIN_TIME * Math.max(0, MAX_MY_MOVES - myMoveCount);
            extra = Math.min(extra, mainRemain - sleepTime - keep);
        }
        return Math.max(extra, 0);
    }

    /** コンストラクタ
     * セレクターとパイプを作成する (作成に失敗した場合は null になる)
     */
    public StatusManager() {
        Selector selector1;
        Pipe pipe1;
        try {
            selector1 = Selector.open();
            pipe1 = Pipe.open();
            pipe1.source().configureBlocking(false);
            pipe1.source().register(selector1, SelectionKey.OP_READ);
        } catch (IOException e) {
            selector1 = null;
            pipe1 = null;
        }
        //
        this.selector = selector1;
        this.pipe = pipe1;
        //
    }

    /** 接続用データの設定
     * @param connectData 接続用データ (切断時は null)
     */
    public void connectData(MessageConnectRequest connectData) {
        this.connectData = connectData;
    }

    /** 最高にダメな手のリストの取得
     * @return 最高にダメな手のリスト
     */
    public Set<AbstractTable> topObBadTeTableSet() {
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
        this.explorer = new EngineExplorerMinMax(lInterface, topObBadAddTableSet);
        addEngineStatusList(this.explorer, false);
        //
        this.random = new EngineRandom();
        addEngineStatusList(this.random, false);
        //
        // 以降はetcListに追加されスレッド化されない
        this.engineEtcList.add(new EngineEval(lInterface, topObBadAddTableSet));
        this.engineRecordEval = new EngineRecordEval(lInterface);
        this.engineEtcList.add(engineRecordEval);
        this.engineEtcList.add(new EngineDbMove(database));
        //
        while (true) {
            //
            try {
                //
                try {
                    if (targetTime == 0) {
                        selector.select();
                    } else {
                        long sleep = targetTime - System.currentTimeMillis();
                        if (sleep <= 0) {
                            targetTime = 0; // timeout発生
                            if (this.serverState == ST.CONNECT) {
                                forGUI.send("Connect timeout");
                                stopSocket(); // 接続失敗した
                            } else {
                                forGUI.send("queue timeout");
                                invokeEngine(null, true);
                            }
                            continue;
                        }
                        long pollWait = 2000 < sleep ? 2000 : sleep;
                        selector.select(pollWait);
                        if ((this.serverState == ST.FIGHT) && queue.isEmpty()) {
                            forGUI.send("t=" + (sleep / 1000)
                                    + " s=" + this.sumTime
                                    + " tt=" + this.totalTime
                                    + " it=" + this.incrementTime
                                    + " fs=" + this.explorer.getFactorySize());
                        }
                    }
                    Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                    while (it.hasNext()) {
                        SelectionKey key = it.next();
                        it.remove();
                        if (key.channel() == pipe.source()) {
                            // GUIからなどの指示
                            ByteBuffer buf = ByteBuffer.allocate(64);
                            pipe.source().read(buf);
                            Object command;
                            while ((command = queue.poll()) != null) {
                                this.switchObject(command);
                            }
                        } else {
                            // ネットワークからの指示
                            // 切断の処理 (stopSocket()) でキーが取り消されると、そのあと isReadable() などが
                            // CancelledKeyException を投げてこのスレッドが止まり、再接続できなくなる。
                            // そのため、毎回キーが有効かを確かめてから調べる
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
                } catch (IOException | CancelledKeyException e) {
                    // ここはネットワークが切断で普通にエラーでるので catch を入れる
                    // (CancelledKeyException は実行時例外なので、捕まえないとこのスレッドが止まる)
                    forGUI.send(e);
                    //
                    // 終了を呼ぶが、break はしない
                    stopSocket();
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
                    //
                    // 終了を呼ぶ
                    stopSocket();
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
                } else {
                    // 表示モード
                    invokeDisplay(res);
                }
            }
            case MessageManualRequest messageManualRequest ->
                    requestManualEngine(messageManualRequest);
            case SocketClosed closed ->
                // 将棋サーバからの切断 (切断の前に受信した行は処理済み)
                    invokeSocketClosed(closed);
            default ->
                // 分からん
                    forGUI.send("Unknown! Got a " + command.getClass().getName());
        }
    }

    /** socket 叩き起こし用データ */
    private final byte[] WAKEUP = {1};

    /**
     * このクラスの入口
     * キューに貯めて、パイプ経由でセレクターを起こす
     * @param x 要求された処理内容
     * @throws InterruptedException 割り込まれた場合
     */
    @Override
    public void send(Object x) throws InterruptedException {
        if ((this.selector == null) || (pipe == null)) {
            this.forGUI.send("selector or pipe is null!");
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
        try {
            pipe.sink().write(ByteBuffer.wrap(WAKEUP));
        } catch (IOException e) {
            this.forGUI.send("send message is null!");
        }
    }

    /** GUIからのサーバ接続要求
     * 探索エンジンの設定を反映してから、将棋サーバへの接続を開始する
     * @param connectData 接続用データ
     */
    protected void invokeMessageConnect(MessageConnectRequest connectData) {
        this.connectData = connectData; // データ配置
        explorer.maxTableFactory(connectData.maxTableFactory());
        explorer.maxNoChange(connectData.maxNoChange());
        explorer.maxLevel(connectData.maxLevel());
        explorer.maxSon(connectData.minSon());
        if (this.selector == null) {
            try {
                this.forGUI.send("selector is null!");
            } catch(InterruptedException e) {
                // EMPTY
            }
            return; // selectorが死んでいるので以降を終了する
        }
        if (this.socketChannel != null) {
            try {
                this.forGUI.send("socketChannel already connected!");
            } catch(InterruptedException e) {
                // EMPTY
            }
            return; // 既に起動中なので無視する
        }
        //
        // サーバーからのメッセージを受信するスレッドを起動
        try {
            this.forGUI.send(
                    "connect IP=" + connectData.ip() + " " + "port=" + connectData.port());
            this.socketChannel = SocketChannel.open();
            this.socketChannel.configureBlocking(false);
            SocketAddress socketAddress = new InetSocketAddress(
                    connectData.ip(), connectData.port());
            this.socketChannel.connect(socketAddress);
            this.socketChannel.register(selector, SelectionKey.OP_CONNECT);
            this.serverState = ST.CONNECT;
            // 接続できるまでの待ち時間 (run() でタイムアウトを見る)
            this.targetTime = System.currentTimeMillis() + CONNECT_TIMEOUT_MS;
            //
        } catch (IOException | InterruptedException e) {
            try {
                forGUI.send("Read end:" + e.getMessage());
            } catch (InterruptedException ex) {
                // EMPTY
            }
        }
    }

    /**
     * ソケットの接続処理
     * 接続できたら LOGIN を送信する
     * @param key 選択キー
     * @throws IOException 将棋サーバとの通信に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void socketConnectable(SelectionKey key) throws IOException, InterruptedException {
        SocketChannel ch = (SocketChannel) key.channel();
        if (ch.finishConnect()) {
            this.targetTime = 0;  // 接続できたので、接続のタイムアウトを止める
            ch.register(selector,SelectionKey.OP_READ);
            String login = "LOGIN " + connectData.user() + " " + connectData.pass();
            if (connectData.extensionMode()) {
                // CSA拡張モードのとき x1 を追加する
                login = login + " x1";
            }
            sendSocket(login + "\r\n");
            this.serverState = ST.START;
        }
    }

    /** ソケットの読み込み用バッファー */
    public final ByteBuffer socketBuffer = ByteBuffer.allocateDirect(8192);
    /** 受信バッファー */
    public final StringBuilder receiveBuffer = new StringBuilder();

    /**
     * ソケットで読み込む
     * 1行ずつに区切って、このクラスのキューに送る
     * @param key 選択キー
     * @throws IOException 将棋サーバとの通信に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void socketReadable(SelectionKey key) throws IOException, InterruptedException {
        SocketChannel ch = (SocketChannel) key.channel();
        socketBuffer.clear();
        int read = ch.read(socketBuffer);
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
     * @throws IOException 将棋サーバとの通信に失敗した場合
     * @throws InterruptedException 割り込まれた場合
     */
    public void socketWritable(SelectionKey key) throws IOException, InterruptedException {
        while (!sendQueue.isEmpty()) {
            ByteBuffer buffer = sendQueue.peek();
            if (buffer == null) {
                continue;
            }
            socketChannel.write(buffer);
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
     * 対局中に切断された場合だけ、棋譜を送る終了処理 (連続実行なら再接続) を行う
     * @param closed 切断の通知
     * @throws InterruptedException 割り込まれた場合
     */
    void invokeSocketClosed(SocketClosed closed) throws InterruptedException {
        if ((this.socketChannel == null) || (this.socketChannel.keyFor(selector) != closed.key())) {
            return;  // 終了処理が済んでいる (連続実行で、すでに次の接続をしている場合もある)
        }
        forGUI.send("socket closed by server");
        if (this.serverState == ST.FIGHT) {
            finallySocket();  // 対局中なら棋譜を送り、連続実行なら再接続する
        } else {
            stopSocket();
        }
    }

    /** socketが終結する
     * 最終の手を GUI に送り、待ったを生成する。連続実行の場合は再接続する
     */
    public void finallySocket() {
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
            //
            // クラスフィールドのコネクトを呼ぶ。
            // 停止が呼ばれた場合、null になっているのを確認できる
            final MessageConnectRequest nowData = this.connectData;
            if ((nowData != null) && nowData.loopingMode()) {
                StatusManager.this.forGUI.send("reconnect invokeMessageConnect()");
                StatusManager.this.send(nowData); // 繰り返しモードなら実行
            }
        } catch (InterruptedException ex) {
            // EMPTY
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
                final long limit = System.currentTimeMillis() + FLUSH_TIMEOUT_MS;
                while (true) {
                    final ByteBuffer buffer = sendQueue.peek();
                    final long remain = limit - System.currentTimeMillis();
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
    public void stopSocket() {
        this.serverState = ST.START;
        this.sendQueue.clear();
        this.receiveBuffer.setLength(0);
        this.inPosition = false;
        if (socketChannel != null) {
            try {
                if (selector != null) {
                    SelectionKey key = socketChannel.keyFor(selector);
                    if (key != null) {
                        key.cancel();
                    }
                    socketChannel.close();
                    selector.wakeup();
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
    public final Queue<ByteBuffer> sendQueue = new ArrayDeque<>();

    /** 将棋サーバにメッセージを送信する
     *
     * @param message 送信するメッセージ
     * @throws InterruptedException 割り込まれた場合
     */
    public void sendSocket(String message) throws InterruptedException {
        if ((selector == null) || (socketChannel == null)) {
            forGUI.send("selector or socketChannel == null");
            return;
        }
        forGUI.send(">" + message.trim());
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
        selector.wakeup();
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

        // ログに展開する
        forGUI.send("<" + data);
        //
        if (data.startsWith("REJECT:")) {
            // 対局が成立しなかった (どちらかが AGREE しなかった)
            forGUI.send("Game rejected");
            sendSocket("LOGOUT\r\n");
            finallySocket();
            return;
        }
        if (serverState == ST.START) {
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
                if (this.connectData.extensionMode()) {
                    // CSA拡張モードのとき %%GAME をコールする
                    sendSocket("%%GAME " + this.connectData.gameName() + " " + this.connectData.senGo() + "\r\n");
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
                totalTime = Integer.parseInt(data.substring(TOTAL_TIME.length()).trim());
            } else if (data.startsWith(BYOYOMI)) {
                byoyomiTime = Integer.parseInt(data.substring(BYOYOMI.length()).trim());
            } else if (data.startsWith(DELAY)) {
                delayTime = Integer.parseInt(data.substring(DELAY.length()).trim());
            } else if (data.startsWith(INCREMENT)) {
                incrementTime = Integer.parseInt(data.substring(INCREMENT.length()).trim());
            } else if (data.startsWith(TIME_UNIT)) {
                timeUnitMs = parseTimeUnit(data.substring(TIME_UNIT.length()));
            } else if (data.equals("END Game_Summary")) {
                //
                allTableList.clear(); // クリアする
                if (summaryTables.isEmpty()) {
                    allTableList.add(new AbstractTable(new Table(null, 0)));  // 平手
                } else {
                    for (Table table : summaryTables) {
                        allTableList.add(new AbstractTable(table));
                    }
                }
                forGUI.send(new EngineKifuResponse(allTableList));
                //
                // 準備OKを渡す
                sendSocket("AGREE\r\n");
                serverState = ST.FIGHT;
            }
        } else if (serverState == ST.FIGHT) {
            if (isGameEnd(data)) {
                // 終わった
                sendSocket("LOGOUT\r\n");
                //
                // 終了処理を起こす
                finallySocket();
            } else if (data.startsWith("LOGOUT:completed")) {
                // 終了する LOGOUT は出さなくてよい
                forGUI.send("Game over");
                stopSocket();
            } else if (data.startsWith("START")) {
                // 対局開始。自分の手番であれば指す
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

    /** Time_Unit の値をミリ秒にする
     * @param value Time_Unit の値 (1sec、1min、1msec など)
     * @return 時間の単位 (ミリ秒)。読めない場合は 1 秒
     */
    static long parseTimeUnit(String value) {
        final Matcher m = Pattern.compile("^(\\d+)\\s*(msec|sec|min)$").matcher(value.trim());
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
        totalTime = 0;
        byoyomiTime = 0;
        delayTime = 0;
        incrementTime = 0;
        timeUnitMs = 1000L;
        sumTime = 0;
        myMoveCount = 0;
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
            TableDefine.readCsaPositionLine(now, line);
        } else if (line.startsWith("+") || line.startsWith("-")) {
            final int te = Table.changeTeStringToInt(line);
            if (te == 0) {
                // 局面の最後の「+」「-」は手番
                now.setSide(line.startsWith("+") ? 0 : 1);
                now.endForCSAProtocol();
            } else {
                // 途中から始める対局の、それまでの指し手
                summaryTables.add(new Table(now, te));
                countTime(line);
            }
        }
    }

    /** 自分が指した手なら、使った時間と手数を数える
     * @param teString CSA サーバプロトコルの指し手情報 (+7776FU,T12 など)
     */
    private void countTime(String teString) {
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
        final Table last = allTableList.getLast().table;
        if (last.getSide() != yourTurn) {
            return;  // 相手が先に指す
        }
        if ((allTableList.size() == 1) && last.equals(new Table(null, 0))) {
            // 平手の初手は決め打ち
            sendSocket("+2726FU\r\n");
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
        AbstractTable lastTable = allTableList.getLast();
        int te = Table.changeTeStringToInt(teString);
        Table newTable = new Table(lastTable.table, te);
        countTime(teString);  // 自分の手なら、使った時間を数える
        allTableList.add(new AbstractTable(newTable));
        forGUI.send(new EngineKifuResponse(allTableList));
        //
        // 待ち時間を決める
        targetTime = 0; // 無限待ち
    }

    /** 自分の手を指す
     * 相手の指し手を反映したあと、待ち時間を決めて全エンジンに思考を要求する
     *
     * @param teString CSA サーバプロトコルの指し手情報
     * @throws InterruptedException 割り込まれた場合
     */
    public void invokeMyTurn(String teString) throws InterruptedException {
        // 指し手を反映する
        invokeYourTurn(teString);
        startThinking();
    }

    /** 相手の手番の間に読む (先読み) ことを全エンジンに要求する。
     * 結果は返ってこない。相手が指して思考を要求すると、先読みはすぐにやめる
     * @throws InterruptedException 割り込まれた場合
     */
    private void startPondering() throws InterruptedException {
        final EnginePonder ponder = new EnginePonder(
                new ArrayList<>(allTableList), allTableList.size());
        for (EngineStatus engineStatus: engineStatusList) {
            engineStatus.engine.send(ponder);
        }
    }

    /** 全エンジンに思考を要求する (待ち時間も決める)。
     * 入玉宣言できる局面 (24 点法) では、考えずに必ず宣言する
     * @throws InterruptedException 割り込まれた場合
     */
    private void startThinking() throws InterruptedException {
        final String declaration = allTableList.getLast().table.getDeclaration();
        if (declaration != null) {
            targetTime = 0;   // 待ちを無限にする
            engineTurn = -1;  // 応答後にやってきたエンジンを無視させる
            for (EngineStatus engineStatus: engineStatusList) {
                engineStatus.engine.send(new EngineStop());  // 先読みをやめさせる
            }
            // 将棋サーバから #JISHOGI と #WIN / #DRAW が来たら、終了処理をする
            sendSocket(declaration + "\r\n");
            return;
        }
        for (EngineStatus engineStatus: engineStatusList) {
            // エンジンフラグを落とす
            engineStatus.setEngineResponse(false);
        }
        // 待ち時間を決める (AFTER_TRANSACTION_TIME はエンジン以外の処理として見積もる)
        long sleepTime = this.getSleepTime();
        final long normalTime = System.currentTimeMillis() + (1000L * sleepTime) - AFTER_TRANSACTION_TIME;
        //
        // 評価が大きく動いたときは、探索エンジンが extendedTime まで考える。
        // それ以外は normalTime で全エンジンが応答するので、ここでは延長した時刻まで待つ。
        // マニュアルモードは人が指すのを待つので、延長しない
        final boolean manual = (this.connectData != null) && this.connectData.manualMode();
        final long extraTime = manual ? 0 : computeExtraTime(totalTime, incrementTime, byoyomiTime,
                sumTime, myMoveCount, timeUnitMs, sleepTime);
        targetTime = normalTime + (1000L * extraTime);
        //
        // リクエスト要求を作る
        engineTurn = allTableList.size();
        EngineRequest re = new EngineRequest(
                this, engineTurn, allTableList, false, normalTime, targetTime);
        //
        // エンジンを叩き起こす
        for (EngineStatus engineStatus: engineStatusList) {
            engineStatus.engine.send(re);
        }
    }

    /**
     * エンジンからの戻り値
     * 必要なエンジンの応答が揃うか、タイムアウトしたら、優先度の高いエンジンの手を将棋サーバに送る。
     * 指せる手が無い場合は投了する
     * @param response 将棋エンジンの戻り値 (タイムアウト時は null)
     * @param timeout タイムアウトなら true
     * @throws InterruptedException 割り込まれた場合
     * @throws IOException 将棋サーバとの通信に失敗した場合
     */
    public void invokeEngine(EngineResponse response, boolean timeout)
            throws InterruptedException, IOException {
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
        engineTurn = -1; // 同じ手数で応答後にやってきたエンジンを無視させる
        //
        EngineResponse target = random.getNow();  // 最低保証
        for (EngineStatus status : engineStatusList) {
            EngineResponse res = status.engine.getNow();
            if ((res != null) && (res.te() != TableDefine.LOS)) {
                target = res;  // 最優先のエンジンの現在の値を返す
                break;
            }
        }
        for (EngineStatus status : engineStatusList) {
            status.engine.send(new EngineStop());  // 全てのstatusに停止を送る
        }
        for (EngineStatus status : engineStatusList) {
            status.setEngineResponse(false);  // フラグを落とす
        }
        int te = (target == null)? TableDefine.LOS : target.te();
        if ((target == null) || (te == TableDefine.LOS)) {
            //
            // 詰んだ (指せる手が無い) ので投了する。
            // ここで接続を閉じると %TORYO が送られないので、閉じない。
            // 将棋サーバから #RESIGN と #LOSE が来たら、終了処理をする
            sendSocket("%TORYO\r\n");
            return;
        }
        // 詰んでなければ指し手を送信する
        this.forGUI.send("engine=" + target.cls().getName());
        sendSocket(Table.changeTeIntToString(te) + evalComment(target) + "\r\n");
        //
    }

    /** 詰みのときに送る評価値 (先手の勝ちなら正、後手の勝ちなら負) */
    static final int MATE_SCORE = 100_000;

    /** 指し手の後ろに付ける評価値のコメントを作る。
     * 将棋サーバ (shogi-server) の棋譜に残り、相手には届かない。
     * 評価値は先手が良ければ正の点数で、勝率 p を 600 * ln(p / (1 - p)) で直す。
     * 評価値の無い手 (定跡、手動、ランダム) には付けない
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
        } else if (response.cls() == EngineExplorerMinMax.class) {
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
        List<AbstractTable> addTableList = List.of(new AbstractTable(oldNewTable.newTable()));
        EngineRequest req = new EngineRequest(
                this, -1, addTableList, true,0);
        // 手動でcreateを呼ぶ。
        // エンジンが先読み中なら、やめさせてから呼ぶ (同じエンジンを 2 つのスレッドで動かさない)
        engine.createNowExclusive(req);
        try {
            // 結果を手動で返す
            EngineResponse result = engine.getNow();
            if (result == null) {
                forGUI().send("engine.getNow()==null, e=" + engine.getEngineId());
            } else {
                req.forResult().send(result);
            }
        } catch(InterruptedException e) {
            // EMPTY
        }
    }

    /**
     * エンジンからの戻り処理(画面表示用)
     * 表示用リストを MessageDisplayResponse にして GUI に送る
     * @param response 将棋エンジンの戻り値
     * @throws InterruptedException 割り込まれた場合
     * @throws IOException 将棋サーバとの通信に失敗した場合
     */
    public void invokeDisplay(EngineResponse response) throws InterruptedException, IOException {
        if (response == null) {
            forGUI.send("invokeDisplay() response==null");
            return;
        }
        List<? extends AbstractTable> displayList = response.displayList();
        if (displayList == null) {
            forGUI.send("invokeDisplay() displayList==null");
            return;
        }
        MessageDisplayResponse res = new MessageDisplayResponse(displayList);
        forGUI.send(res);
    }

    /** 手のリストの中から最高にダメな手を探して topObBadAddTableSet に追加する。
     * 要するに「まった」を掛けて、ダメな手を指さないように学習する。
     * 最後の局面が詰んでいない場合は何もしない
     */
    private void createTopOpBad() {
        if (allTableList.isEmpty()) {
            return; // 空なら処理しない
        }
        Table lastTable = allTableList.getLast().table;
        if (! lastTable.createChild().isEmpty()) {
            return; // 詰んでないなら処理しない
        }
        int losSide = lastTable.getSide();
        //
        // 評価値を取得する
        EngineRequest req = new EngineRequest(
                null, -1, allTableList, true, 0);
        engineRecordEval.createNow(req);
        EngineResponse res = engineRecordEval.getNow();
        List<? extends AbstractTable> teTableList =
                (res != null) ? res.displayList() : new ArrayList<>();
        //
        // ここから再悪手を探す
        // 先手の場合は、最も評価の落差が大きい手を探す
        // 後手の場合は、最も評価が大きくなった手を探す
        try {
            // 評価値が取れない局面は teTableList から抜けるので、全局面がそろっているときだけ、
            // 待ったする手を決定する (抜けていると、続いていない局面どうしを比べてしまう)
            if (teTableList.size() == allTableList.size()) {
                registerBadTable(teTableList, losSide);
            }
            invokeDisplay(res); // 結果を表示する
        } catch (InterruptedException|IOException e) {
            // EMPTY
        }
    }

    /** ダメな手を探して topObBadAddTableSet に追加し、新しく登録した場合だけ GUI に知らせる。
     * 勝率は、その手を指す前と、相手が応じた後の値 (どちらも先手視点)。
     * 例: bad move added: 30 turn 後手△７三香打/-0073KY 0.480 -&gt; 0.610 (total=1)
     * @param teTableList 評価値付き棋譜リスト (eval は先手視点の勝率)
     * @param losSide 負けた側の手番 (0:先手, 1:後手)
     * @throws InterruptedException 割り込まれた場合
     */
    void registerBadTable(List<? extends AbstractTable> teTableList, int losSide) throws InterruptedException {
        AbstractTable badTable = getBadTable(teTableList, losSide);
        if ((badTable == null) || ! topObBadAddTableSet.add(badTable)) {
            return; // ダメな手が無い、または登録済み
        }
        for (int i = 1; i + 1 < teTableList.size(); i++) {
            // 同じ局面が何度も出てくる棋譜があるので、equals ではなく同じインスタンスかどうかで探す
            if ((teTableList.get(i) == badTable)
                    && (teTableList.get(i - 1) instanceof MinMaxEvalTable before)
                    && (teTableList.get(i + 1) instanceof MinMaxEvalTable reply)) {
                forGUI.send(String.format(Locale.ROOT,
                        "bad move added: %d turn %s %.3f -> %.3f (total=%d)",
                        i, badTable.table.display(before.table), before.eval, reply.eval, topObBadAddTableSet.size()));
                return;
            }
        }
    }

    /** 悪手と判定する最小の勝率低下量。
     * 評価値は 1 局面ごとに 0.1 くらいばらつくので、それより大きくする
     */
    static final float BAD_MOVE_THRESHOLD = 0.15f;

    /** 悪手の対象にしない序盤の手数。序盤は普通の手でも評価値が大きく揺れるので、この手数までは登録しない */
    static final int BAD_MOVE_SKIP_TURNS = 10;

    /** 最悪手を取得する。
     * 負けた側が指した手ごとに「指す前 → 相手が応じた後」の勝率を比較し、
     * 負けた側から見て最も勝率を落とした手を返す。
     * 評価値は手番側を少し高く見るので、「指した後」(相手の手番) とは比べず、
     * どちらも負けた側の手番の局面どうしで比べる。相手が応じていない最後の手は対象にしない。
     * 序盤の BAD_MOVE_SKIP_TURNS 手までも対象にしない。
     *
     * @param teTableList 評価値付き棋譜リスト (eval は先手視点の勝率。途中の局面が抜けていないこと)
     * @param losSide 負けた側の手番 (0:先手, 1:後手)
     * @return 最悪手を指した直後の局面。閾値以上の悪手がなければ null
     */
    static AbstractTable getBadTable(List<? extends AbstractTable> teTableList, int losSide) {
        AbstractTable worst = null;
        float worstDrop = BAD_MOVE_THRESHOLD;
        for (int i = BAD_MOVE_SKIP_TURNS + 1; i + 1 < teTableList.size(); i++) {
            if (!(teTableList.get(i - 1) instanceof MinMaxEvalTable before)
                    || !(teTableList.get(i) instanceof MinMaxEvalTable after)
                    || !(teTableList.get(i + 1) instanceof MinMaxEvalTable reply)) {
                continue;
            }
            if (before.table.getSide() != losSide) {
                continue; // 負けた側が指した手だけを見る
            }
            float diff = reply.eval - before.eval;      // 先手視点の変化
            float drop = (losSide == 0) ? -diff : diff; // 負けた側から見た低下量
            if (drop >= worstDrop) { // 同じ低下量なら終盤側を優先
                worstDrop = drop;
                worst = after;
            }
        }
        return worst;
    }
}
