package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AllBitboard;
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
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/** 将棋サーバと接続するための状態管理用クラス
 */
public class StatusManager implements SendListener, Runnable {

    /** 最大長考時間(sec) */
    final long SLEEP_MAX_TIME = 10;

    /** 最小長考時間(sec) */
    final long SLEEP_MIN_TIME = 2;

    /** データベース */
    private MainDatabase database;

    /** 評価値用 (TensorFlow のインタフェース) */
    private TensoInterface lInterface;

    /** 待ちキュー */
    private final BlockingQueue<Object> queue = new ArrayBlockingQueue<>(100);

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

    /** 経過時間 */
    private long sumTime = 0;

    /** 接続用データ */
    private MessageConnectRequest connectData;

    /** エンジンをまとめて合議するための時間。
     * 単位は milliseconds
     */
    private final static long AFTER_TRANSACTION_TIME = 100L;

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

    /** 最大沈黙時間
     * 持ち時間から計算し、SLEEP_MIN_TIME 以上 SLEEP_MAX_TIME 以下にする
     *
     * @return 最大沈黙時間(秒)
     * @throws InterruptedException 割り込まれた場合
     */
    public long getSleepTime() throws InterruptedException {
        long time;
        // Total_Time 記述と Increment 加算時間の両方の記述が省略された場合、
        // 対局全体を通じた時間制限は存在しない。→ SLEEP_MAX_TIME 秒にする。
        if ((totalTime == 0) && (incrementTime == 0)) {
            time = SLEEP_MAX_TIME;
        } else {
            time = totalTime // 経過時間
                    + ((allTableList.size() - 1) * incrementTime) // 加算時間
                    + byoyomiTime // 秒読み時間
                    + delayTime // 遅延時間
                    - this.sumTime; // 経過時間
        }
        forGUI.send("st=" + time + " s=" + this.sumTime
                + " tt=" + totalTime + " it=" + incrementTime);
        // Total_Timeから経過時間は最大で SLEEP_MAX_TIME 秒とする
        time = Math.min(SLEEP_MAX_TIME, time);
        // 時間が2秒を切った場合、SLEEP_MIN_TIME 秒とする。
        time = Math.max(time, SLEEP_MIN_TIME);
        //
        return time;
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
        this.engineEtcList.add(new EngineBadMove(database));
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
                                    + " tt=" + totalTime
                                    + " it=" + incrementTime);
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
                            if (key.isConnectable()) {
                                socketConnectable(key);
                            }
                            if (key.isReadable()) {
                                socketReadable(key);
                            }
                            if (key.isWritable()) {
                                socketWritable(key);
                            }
                        }
                    }
                } catch (IOException e) {
                    // ここはネットワークが切断で普通にエラーでるので catch を入れる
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
            stopSocket();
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

    /** socketが終結する
     * 最終の手を GUI に送り、待ったを生成する。連続実行の場合は再接続する
     */
    public void finallySocket() {
        try {
            //
            stopSocket(); // 終了する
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

    /** 将棋サーバを停止する */
    public void stopSocket() {
        this.serverState = ST.START;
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
        key.interestOps(SelectionKey.OP_WRITE);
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

        // ログに展開する
        forGUI.send("<" + data);
        //
        if (serverState == ST.START) {
            if (data.startsWith("LOGIN:")) {
                // ログイン
                String[] split = data.split(" ");
                if ((split.length != 2) || (!split[1].equals("OK"))) {
                    // ログイン失敗を検知した
                    stopSocket();
                }
                if (this.connectData.extensionMode()) {
                    // CSA拡張モードのとき %%GAME をコールする
                    sendSocket("%%GAME " + this.connectData.gameName() + " " + this.connectData.senGo() + "\r\n");
                }
                //
                this.sumTime = 0L; // 初期時間を設定する
                //
            } else if (data.startsWith("Your_Turn:+")) {
                yourTurn = 0; // 先手
            } else if (data.startsWith("Your_Turn:-")) {
                yourTurn = 1; // 後手
            } else if (data.startsWith(TOTAL_TIME)) {
                totalTime = Integer.parseInt(data.substring(TOTAL_TIME.length()));
            } else if (data.startsWith(BYOYOMI)) {
                byoyomiTime = Integer.parseInt(data.substring(BYOYOMI.length()));
            } else if (data.startsWith(DELAY)) {
                delayTime = Integer.parseInt(data.substring(DELAY.length()));
            } else if (data.startsWith(INCREMENT)) {
                incrementTime = Integer.parseInt(data.substring(INCREMENT.length()));
            } else if (data.equals("END Game_Summary")) {
                //
                allTableList.clear(); // クリアする
                allTableList.add(new AbstractTable(new Table(null, 0)));
                forGUI.send(new EngineKifuResponse(allTableList));
                //
                // 準備OKを渡す
                sendSocket("AGREE\r\n");
                serverState = ST.FIGHT;
            }
        } else if (serverState == ST.FIGHT) {
            if ((data.startsWith("%CHUDAN"))
                    || (data.startsWith("%TIME_UP"))
                    || (data.startsWith("#WIN"))
                    || (data.startsWith("#HIKIWAKE"))
                    || (data.startsWith("#LOSE"))
                    || (data.startsWith("#DRAW"))) {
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
                // 初手。自分が先手であれば指す
                if (yourTurn == 0) {
                    String teString = "+2726FU";
                    sendSocket(teString + "\r\n");
                }
            } else if (data.startsWith("+")) {
                // 先手が指した(dataは指し手)。後手が次に指す
                if (yourTurn == 0) {
                    invokeYourTurn(data);
                } else {
                    invokeMyTurn(data);
                }
            } else if (data.startsWith("-")) {
                // 後手が指した(dataは指し手)。先手が次に指す
                if (yourTurn == 0) {
                    invokeMyTurn(data);
                } else {
                    invokeYourTurn(data);
                }
            }
        } else if (serverState == ST.CONNECT) {
            forGUI.send("invokeMessageData connect");
        }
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
        this.sumTime += Table.changeTeStringToTime(teString);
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
        //
        for (EngineStatus engineStatus: engineStatusList) {
            // エンジンフラグを落とす
            engineStatus.setEngineResponse(false);
        }
        // 待ち時間を決める (AFTER_TRANSACTION_TIME はエンジン以外の処理として見積もる)
        long sleepTime = this.getSleepTime();
        targetTime = System.currentTimeMillis() + (1000L * sleepTime) - AFTER_TRANSACTION_TIME;
        //
        // リクエスト要求を作る
        engineTurn = allTableList.size();
        EngineRequest re = new EngineRequest(
                this, engineTurn, allTableList, false, targetTime);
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
            // 詰んだ
            sendSocket("%TORYO\r\n");
            sendSocket("LOGOUT\r\n");
            stopSocket();
            return;
        }
        // 詰んでなければ指し手を送信する
        this.forGUI.send("engine=" + target.cls().getName());
        String teString = Table.changeTeIntToString(te);
        if (te == TableDefine.WIN) {
            Table table = allTableList.getLast().table;
            AllBitboard all = new AllBitboard(table);
            if (0 != table.isKingWin(table.getSide(), all)) {
                // 24点法なので引き分け宣言する
                teString = TableDefine.STRING_DRAW;
            }
        }
        sendSocket(teString + "\r\n");
        //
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
        // 手動でcreateを呼ぶ
        engine.createNow(req);
        try {
            // 結果を手動で返す
            SendListener sendListener = req.forResult();
            if (sendListener != null) {
                EngineResponse result = engine.getNow();
                if (result == null) {
                    forGUI().send("engine.getNow()==null, e=" + engine.getEngineId());
                } else {
                    req.forResult().send(result);
                }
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
        AbstractTable oldAddTable = getBadTable(teTableList, losSide);
        if (oldAddTable != null) {
            // 待ったする手を決定する
            topObBadAddTableSet.add(oldAddTable);
        }
        try {
            invokeDisplay(res); // 結果を表示する
        } catch (InterruptedException|IOException e) {
            // EMPTY
        }
    }

    /** 悪手と判定する最小の勝率低下量 */
    static final float BAD_MOVE_THRESHOLD = 0.05f;

    /** 最悪手を取得する。
     * 負けた側が指した手ごとに「指す前 → 指した後」の勝率を比較し、
     * 負けた側から見て最も勝率を落とした手を返す。
     *
     * @param teTableList 評価値付き棋譜リスト (eval は先手視点の勝率)
     * @param losSide 負けた側の手番 (0:先手, 1:後手)
     * @return 最悪手を指した直後の局面。閾値以上の悪手がなければ null
     */
    static AbstractTable getBadTable(List<? extends AbstractTable> teTableList, int losSide) {
        AbstractTable worst = null;
        float worstDrop = BAD_MOVE_THRESHOLD;
        for (int i = 1; i < teTableList.size(); i++) {
            if (!(teTableList.get(i - 1) instanceof MinMaxEvalTable before)
                    || !(teTableList.get(i) instanceof MinMaxEvalTable after)) {
                continue;
            }
            if (before.table.getSide() != losSide) {
                continue; // 負けた側が指した手だけを見る
            }
            if (!isChild(before.table, after.table)) {
                continue; // 評価値の欠落などで1手で繋がっていない
            }
            float diff = after.eval - before.eval;      // 先手視点の変化
            float drop = (losSide == 0) ? -diff : diff; // 負けた側から見た低下量
            if (drop >= worstDrop) { // 同じ低下量なら終盤側を優先
                worstDrop = drop;
                worst = after;
            }
        }
        return worst;
    }

    /** after が before から1手で到達できる局面か
     * @param before 移動前の局面テーブル
     * @param after 移動後の局面テーブル
     * @return 1手で到達できるなら true
     */
    private static boolean isChild(Table before, Table after) {
        for (AbstractTable child : before.createChild()) {
            if (child.table.equals(after)) {
                return true;
            }
        }
        return false;
    }
}
