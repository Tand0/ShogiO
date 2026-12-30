package com.github.tand0.shogio.fight;

import com.github.tand0.shogio.engin.MessageConnectRequest;
import com.github.tand0.shogio.linux.CsaMyAppBridge;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

/**
 * ShogiO を、指定した将棋サーバの指定した対局に参加させる ({@link FightMatch} が別のプロセスで動かす)。
 * 探索の設定は、アプリ (fragment_setting.xml) の既定値に合わせる
 */
public final class ShogiOPlayer {
    /** 使わない */
    private ShogiOPlayer() {
    }

    /**
     * メイン処理
     * @param arg 「名前=値」の形の引数 (port、user、game、side (B: 先手、W: 後手)、table、son)
     */
    static void main(String[] arg) {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        final FightArgs a = new FightArgs(arg, Map.of(
                "port", "4091", "user", "shogio", "game", "default-1500-0", "side", "B",
                "table", "300000", "son", "20", "bad", ""));
        final CsaMyAppBridge bridge = new CsaMyAppBridge();
        if (!a.text("bad").isEmpty()) {
            // 悪手をファイルに残し、次の局で同じ悪手を指さないようにする (1 局ごとに起動し直すため)
            try {
                bridge.useBadMoveFile(Path.of(a.text("bad")), true);
            } catch (IOException e) {
                System.out.println("bad move load failed: " + e.getMessage());
            }
        }
        bridge.run(new MessageConnectRequest(
                "localhost",
                a.number("port"),
                a.text("user"),
                FightMatch.password(a.text("game"), a.text("side").equals("B")),
                false,  // manualMode
                false,  // extensionMode
                a.text("game"),
                a.text("side"),
                false,  // loopingMode
                a.number("table"),
                25,     // maxNoChange
                4,      // maxLevel
                a.number("son")));
    }
}
