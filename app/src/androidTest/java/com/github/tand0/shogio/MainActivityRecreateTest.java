package com.github.tand0.shogio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.github.tand0.shogio.engin.MessageConnectRequest;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 画面が作り直されても (回転、画面分割など)、将棋サーバとの接続が切れないことのテスト
 */
@RunWith(AndroidJUnit4.class)
public class MainActivityRecreateTest {

    /** 待つ時間 (ミリ秒) */
    private static final int WAIT_MS = 10_000;

    /** 画面のビューモデル
     * @param activity 画面
     * @return ビューモデル
     */
    private static MainViewModel model(MainActivity activity) {
        return new ViewModelProvider(activity).get(MainViewModel.class);
    }

    /** 接続したまま画面を作り直しても、同じ接続が続き、その後の通知が新しい画面に届くこと
     * @throws Exception 例外
     */
    @Test
    public void keepConnectionTest() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            server.setSoTimeout(WAIT_MS);
            final AtomicReference<EngineHost> host = new AtomicReference<>();
            scenario.onActivity(a -> {
                host.set(model(a).getEngineHost());
                try {
                    model(a).getStatus().send(new MessageConnectRequest("127.0.0.1", server.getLocalPort(),
                            "test", "test", false, true, "default-1500-0", "*", false, 1, 1, 1, 1));
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(WAIT_MS);
                final BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                assertEquals("LOGIN test test x1", reader.readLine());
                //
                scenario.recreate();
                scenario.onActivity(a -> assertSame(host.get(), model(a).getEngineHost()));
                //
                // 作り直した後も、同じ接続で送り、受け取れること
                socket.getOutputStream().write("LOGIN:test OK\n".getBytes(StandardCharsets.UTF_8));
                final String line = reader.readLine();
                assertNotNull("画面を作り直したら接続が切れた", line);
                assertTrue(line, line.startsWith("%%GAME "));
                final long limit = System.currentTimeMillis() + WAIT_MS;
                final AtomicReference<String> log = new AtomicReference<>("");
                while (!log.get().contains("<LOGIN:test OK") && (System.currentTimeMillis() < limit)) {
                    Thread.sleep(50);
                    scenario.onActivity(a -> log.set(String.valueOf(model(a).getLog().getValue())));
                }
                assertTrue(log.get(), log.get().contains("<LOGIN:test OK"));
            }
        }
    }
}
