package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.engin.EngineRequest;
import com.github.tand0.shogio.engin.EngineStop;
import com.github.tand0.shogio.engin.MessageConnectRequest;
import com.github.tand0.shogio.engin.MessageDisplayResponse;
import com.github.tand0.shogio.engin.MessageRequest;
import com.github.tand0.shogio.engin.SendListener;
import com.github.tand0.shogio.engin.StatusManager;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MainDatabase;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedList;

/**
 * 全てをいっきにやる
 */
public class CsaMyAppBridge {
    /** ステータスマネージャ */
    private final StatusManager statusManager = new StatusManager();

    /** SQL に接続する用 */
    private final MainDatabase helper = new MainDatabaseLinux();

    /** 評価値用 */
    private final TFLiteManagerLinux tFLiteManager = new TFLiteManagerLinux();

    /** 悪手を残すファイル (null なら残さない。{@link BadMoveStore} を参照) */
    private Path badMoveFile;

    /** プロセスを終える前に、動いている推論が終わるのを待つ時間の上限 (秒) */
    private static final int EXIT_WAIT_SECONDS = 10;

    /** true: 対局の後の悪手の確認が終わったら、悪手を保存してプロセスを終える */
    private boolean exitAfterBadMoveCheck;

    /**
     * 悪手をファイルに残し、次の対局で使うようにする。{@link #run(MessageConnectRequest)} の前に呼ぶ
     * @param file 悪手を残すファイル (あれば読み込む)
     * @param exitAfterCheck true: 対局の後の悪手の確認が終わったら、保存してプロセスを終える (1 局ごとに起動する場合)
     * @throws IOException ファイルを読めない場合
     */
    public void useBadMoveFile(Path file, boolean exitAfterCheck) throws IOException {
        this.badMoveFile = file;
        this.exitAfterBadMoveCheck = exitAfterCheck;
        final int count = BadMoveStore.load(file, statusManager.topObBadTeTableSet());
        System.out.println("bad move loaded: " + count + " from " + file.toAbsolutePath());
    }

    /** メイン部分
     * @param argc コマンド引数 (loop を渡すと、1 局終わるたびに接続し直して続けて指す)
     */
    static void main(String[] argc) {
        System.out.println("hello world");
        CsaMyAppBridge csaMyAppBridge = new CsaMyAppBridge();
        csaMyAppBridge.run(java.util.Arrays.asList(argc).contains("loop"));
    }

    /** 実働部分
     * @param loopingMode true: 1 局終わるたびに接続し直して続けて指す
     */
    public void run(boolean loopingMode) {
        String ip = "localhost";
        int port = 4081;
        String user = "tand0shogio";
        String pass = "tand0shogio";
        boolean manualMode = false;
        boolean extensionMode = false;
        String gameName = "default-1500-0";
        String senGo = "*";
        int maxTableFactory = 300000; // fragment_setting.xml の値に合わせる
        int maxNoChange = 25;
        int maxLevel = 4;
        int minSon = 20;
        // 接続の要求を StatusManager に送る (アプリの「接続」ボタンと同じ)
        run(new MessageConnectRequest(
                ip,
                port,
                user,
                pass,
                manualMode,
                extensionMode,
                gameName,
                senGo,
                loopingMode,
                maxTableFactory,
                maxNoChange,
                maxLevel,
                minSon));
    }

    /** 接続先や探索の設定を指定して動かす
     * @param request 接続の要求 (アプリの「接続」ボタンと同じ)
     */
    public void run(MessageConnectRequest request) {
        tFLiteManager.warmUp();  // 接続する前に済ませる (対局が始まると持ち時間を使ってしまう)
        statusManager.forGUI(forGUI);
        statusManager.setDatabase(helper);
        statusManager.setTFLiteManager(tFLiteManager);
        statusManager.evalCommentAlways(true);  // 棋譜の分析に使うので、CSA 拡張モードでなくても付ける
        //
        // スレッドとして起動する
        Thread t1 = new Thread(statusManager, "engine_StatusManager");
        t1.start();
        //
        try {
            statusManager.send(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("connect request was interrupted");
        }
    }

    /**
     * GUI への文字列の通知を見て、悪手を保存する
     * @param s 通知の文字列
     */
    private void onMessage(String s) {
        if (badMoveFile == null) {
            return;
        }
        final boolean finished = s.startsWith(StatusManager.BAD_MOVE_CHECK_FINISHED);
        if (!finished && !s.startsWith("bad move added")) {
            return;
        }
        try {
            // StatusManager のスレッドから呼ばれるので、悪手のセットをそのまま読んでよい
            BadMoveStore.save(badMoveFile, statusManager.topObBadTeTableSet());
            System.out.println("bad move saved: " + statusManager.topObBadTeTableSet().size() + " to " + badMoveFile);
        } catch (IOException e) {
            System.out.println("bad move save failed: " + e.getMessage());
        }
        if (finished && exitAfterBadMoveCheck) {
            if (!tFLiteManager.stopForExit(EXIT_WAIT_SECONDS)) {
                System.out.println("推論が止まるのを待てなかったので、そのまま終わります");
            }
            System.exit(0);
        }
    }

    /** 外部から処理を要求されたとき用 */
    private final SendListener forGUI = x -> {
        // ここからGUIスレッドに入る
        switch (x) {
            case String s -> {
                System.out.println(s);
                onMessage(s);
            }
            case Exception exception -> {
                System.out.println("Exception");
                System.out.println(exception.getMessage());
            }
            case EngineRequest engineRequest -> {
                System.out.println("EngineRequest");
                System.out.println(engineRequest);
            }
            case EngineStop ignored -> System.out.println("EngineStop");
            case AbstractTable table -> {
                System.out.println("AbstractAddTable");
                System.out.println(table);
            }
            case LinkedList<?> list -> {
                System.out.println("LinkedList<?>");
                System.out.println(list.size());
            }
            case MessageRequest messageRequest -> {
                System.out.println("MessageRequest");
                System.out.println(messageRequest);
            }
            case MessageDisplayResponse res -> {
                System.out.println("MessageDisplayResponse");
                System.out.println(res);
            }
            default -> System.out.println("Got a " + x.getClass().getName());
        }
    };
}
