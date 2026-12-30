package com.github.tand0.shogio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.function.Consumer;

/**
 * 画面が作り直されても、通知がなくならず、順番どおりに届くことのテスト
 */
public class GuiRelayTest {

    /** UI スレッドの代わり (runAll() で動かす) */
    private final Queue<Runnable> ui = new ArrayDeque<>();

    /** テスト対象 */
    private final GuiRelay relay = new GuiRelay(ui::add);

    /** UI スレッドに頼んだ処理を全部動かす */
    private void runAll() {
        while (!ui.isEmpty()) {
            ui.poll().run();
        }
    }

    /** 送ったその場ではなく、UI スレッドで届くこと */
    @Test
    public void postTest() {
        final List<Object> screen = new ArrayList<>();
        relay.attach(screen::add);
        relay.send("a");
        assertTrue(screen.isEmpty());
        runAll();
        assertEquals(List.of("a"), screen);
    }

    /** 画面が無い間の通知は、次の画面に順番どおりに 1 回だけ届くこと */
    @Test
    public void recreateTest() {
        final List<Object> first = new ArrayList<>();
        final List<Object> second = new ArrayList<>();
        final Consumer<Object> firstTarget = first::add;
        relay.send("a");
        runAll();  // まだ画面が無い
        relay.attach(firstTarget);
        assertEquals(List.of("a"), first);
        relay.detach(firstTarget);
        relay.send("b");
        relay.send("c");
        runAll();
        relay.attach(second::add);
        relay.send("d");
        runAll();
        assertEquals(List.of("a"), first);
        assertEquals(List.of("b", "c", "d"), second);
    }

    /** 新しい画面をつないだ後で古い画面を外しても、新しい画面に届くこと */
    @Test
    public void lateDetachTest() {
        final List<Object> second = new ArrayList<>();
        final Consumer<Object> firstTarget = x -> { };
        relay.attach(firstTarget);
        relay.attach(second::add);
        relay.detach(firstTarget);
        relay.send("a");
        runAll();
        assertEquals(List.of("a"), second);
    }

    /** 通知の処理の中から送っても、順番が入れ替わらないこと */
    @Test
    public void nestedSendTest() {
        final List<Object> screen = new ArrayList<>();
        relay.attach(x -> {
            if (x.equals("a")) {
                relay.send("c");
            }
            screen.add(x);
        });
        relay.send("a");
        relay.send("b");
        runAll();
        assertEquals(List.of("a", "b", "c"), screen);
    }
}
