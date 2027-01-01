package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.EvalInfo;
import com.github.tand0.shogio.util.PnDnInfo;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TensoInterface;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * EngineExplorerPuct (モンテカルロ木探索) のテスト
 */
public class EngineExplorerPuctTest {

    /** 延長できるときだけ、相手の詰みの確認に取っておく時間を短くする */
    @Test
    public void shortKeepTargetTest() {
        final long end = 1_000_000L;
        // 延長できる: 0.5 秒だけ取っておく (長引いたら、3 秒まで延ばせる)
        assertEquals(end - 500, EngineExplorerPuct.shortKeepTarget(end, end + 2500, 3000));
        // 延長しても 3 秒に足りない、または延長できない: 今まで通り
        assertEquals(end - 3000, EngineExplorerPuct.shortKeepTarget(end, end + 2499, 3000));
        assertEquals(end - 1400, EngineExplorerPuct.shortKeepTarget(end, end, 1400));
        // もともと短いときは変えない
        assertEquals(end - 300, EngineExplorerPuct.shortKeepTarget(end, end, 300));
    }

    /** 先手の手番。▲5二金 で詰む (▲5三歩 が支える) */
    private static final String MATE_IN_1_SFEN = "sfen 4k4/9/4P4/9/9/9/9/9/4K4 b G 1";

    /** 先手の手番。先手が関係ない手を指すと、△5八金 で詰まされる */
    private static final String MATE_THREAT_SFEN = "sfen 4k4/9/9/9/9/9/4p3P/9/4K4 b g 1";

    /** テスト用のエンジンを作る
     * @param tenso 評価値のモック
     * @param max 局面数の上限
     * @return エンジン
     */
    private static EngineExplorerPuct engine(TensoInterface tenso, long max) {
        EngineExplorerPuct e = new EngineExplorerPuct(tenso, new HashSet<>());
        e.maxTableFactory(max);
        return e;
    }

    /** 対局の要求を作る
     * @param listener 通知の送り先
     * @param history 対局の履歴
     * @param millis 考える時間
     * @param extended 延長したときの時間
     * @return 要求
     */
    private static EngineRequest match(SendListener listener, List<TableInfo> history, long millis, long extended) {
        final long start = System.currentTimeMillis();
        return new EngineRequest(listener, history.size(), history, false, start + millis, start + extended);
    }

    /** 1 局面だけの履歴
     * @param table 局面
     * @return 履歴
     */
    private static List<TableInfo> one(Table table) {
        return List.of(new TableInfo(table));
    }

    /** 推論に時間がかかるモックを作る (待つのではなく計算を続けるので、OS のタイマーの粗さに影響されない)
     * @param base 元のモック
     * @param micros 1 局面の推論にかける時間 (マイクロ秒)
     * @return モック
     */
    private static TensoInterface slow(TensoInterface base, long micros) {
        return table -> {
            final long end = System.nanoTime() + micros * 1000;
            while (System.nanoTime() < end) {
                Thread.onSpinWait();
            }
            return base.runCompiledModel(table);
        };
    }

    /** 節の値に混ぜる値の確認用に、読んだ値を決めた節を作る
     * @param table 局面
     * @param value 先手の勝率
     * @param visits 読んだ回数
     * @return 節
     */
    private static EngineExplorerPuct.Node node(Table table, float value, int visits) {
        final EngineExplorerPuct.Node x = new EngineExplorerPuct.Node(table, value);
        x.visits = visits;
        x.valueSum = (double) value * visits;
        return x;
    }

    /** 十分に読んだ応手の中で手番側に一番良い値を、節の値に混ぜる。読みの少ない応手と、勝ち負けが決まった応手は使わない */
    @Test
    public void blendTest() {
        final Table black = new Table(null, 0);
        final Table white = new Table(black, Table.changeTeStringToInt("+7776FU"));
        for (Table table : List.of(black, white)) {
            final boolean first = table.getSide() == 0;
            final EngineExplorerPuct.Node x = node(table, 0.5f, 100);
            x.blend();
            assertEquals(0.5f, x.mean(), 1e-6f);  // 子が無ければ平均のまま

            final EngineExplorerPuct.Node few = node(table, first ? 0.9f : 0.1f, 9);
            final EngineExplorerPuct.Node decided = node(table, first ? 0.9f : 0.1f, 50);
            decided.proof = first ? 1 : -1;
            x.children = new EngineExplorerPuct.Node[]{few, decided};
            x.blend();
            assertEquals(0.5f, x.mean(), 1e-6f);  // 使える応手が無ければ平均のまま

            x.children = new EngineExplorerPuct.Node[]{few, decided, node(table, 0.4f, 10), node(table, 0.6f, 31)};
            x.blend();
            // 手番側に良いほうの値を 8 割、平均を 2 割
            assertEquals(first ? 0.58f : 0.42f, x.mean(), 1e-6f);
        }
    }

    /** 詰みを読み切ったら、時間を使い切らずに勝ちの評価値で返し、そのまま指し進めると本当に詰む */
    @Test(timeout = 60_000)
    public void mateTest() {
        EngineExplorerPuct e = engine(EngineTestUtil.MATERIAL_TENSO, 100_000);
        final List<TableInfo> history = new ArrayList<>(one(new Table(MATE_IN_1_SFEN)));
        for (int i = 0; i < 10; i++) {
            final long start = System.currentTimeMillis();
            EngineResponse res = EngineTestUtil.think(e, match(EngineTestUtil.NOP_LISTENER, history, 10_000, 10_000));
            assertEquals(EngineExplorerMinMax.MAX_VALUE, res.eval(), 0f);
            assertEquals(EngineExplorerPuct.class, res.cls());
            assertTrue(System.currentTimeMillis() - start < 8000);
            history.add(new TableInfo(res.newTable()));
            final List<TableInfo> replies = res.newTable().createChild();
            if (replies.isEmpty()) {
                return;  // 詰ませた
            }
            history.add(replies.getLast());
        }
        fail("勝ちを読み切ったのに詰まない");
    }

    /** 推論が遅い端末でも、まとめて読む分だけ時間を超えることはない */
    @Test
    public void slowDeviceTest() {
        EngineExplorerPuct e = engine(slow(EngineTestUtil.HASH_TENSO, 2000), 1_000_000);
        e.maxEvalCache(0);
        final Table table = EngineTestUtil.randomPosition(3, 60);  // 手の多い中盤の局面
        final long start = System.currentTimeMillis();
        EngineResponse res = EngineTestUtil.think(e, match(EngineTestUtil.NOP_LISTENER, one(table), 2000, 2000));
        final long elapsed = System.currentTimeMillis() - start;
        assertNotNull(res.newTable());
        assertTrue("時間を過ぎた: " + elapsed + " ms", elapsed < 2500);
    }

    /** 取った直後は良く見えても、取り返されて損をする手は、読んで損と分かったら読み続けない */
    @Test
    public void losingCaptureTest() {
        // 先手の飛車は 2四の銀を取れるが、2三の歩に取り返される
        final Table table = new Table("sfen k8/9/7p1/7s1/9/9/9/7R1/4K4 b - 1");
        final Table capture = new Table(table, Table.changeTeStringToInt("+2824HI"));
        // 最初の局面からの駒の損得が、勝率に大きく出るモック (銀を取ると 0.75、その後に飛車を取られると 0.25)
        final float base = EngineTestUtil.MATERIAL_TENSO.runCompiledModel(table);
        final EngineExplorerPuct e = engine(t -> Math.clamp(
                0.5f + (EngineTestUtil.MATERIAL_TENSO.runCompiledModel(t) - base) * 25, 0f, 1f), 1_000_000);
        final EngineResponse res = EngineTestUtil.think(e,
                match(EngineTestUtil.NOP_LISTENER, one(table), 1500, 1500));
        assertNotEquals(capture, res.newTable());
        int total = 0;
        for (TableInfo x : table.createChild()) {
            total += Math.max(0, e.rootVisits(x.table));
        }
        final int visits = e.rootVisits(capture);
        assertTrue("取る手も 1 回は読む", 0 < visits);
        assertTrue("損な手を読みすぎた: " + visits + " / " + total, visits * 50 < total);
    }

    /** 対局で局面数の上限に達したら、枝を捨てて、上限を大きく超えずに時間いっぱいまで読む */
    @Test
    public void shrinkTest() {
        final int limit = 2000;
        final int over = EngineExplorerPuct.LEAVES * 100;  // 最後にまとめて展開した分だけは超えてよい
        final EngineExplorerPuct[] engine = new EngineExplorerPuct[1];
        final int[] maxSize = {0};
        final int[] shrinks = {0};
        final int[] last = {0};
        EngineExplorerPuct e = engine(table -> {
            final int size = engine[0].getFactorySize();
            if (size < last[0] - limit / 4) {
                shrinks[0]++;
            }
            last[0] = size;
            maxSize[0] = Math.max(maxSize[0], size);
            return EngineTestUtil.MATERIAL_TENSO.runCompiledModel(table);
        }, limit);
        engine[0] = e;
        e.maxEvalCache(0);
        // 先読みだけで上限に達しても、自分の番ですぐに指さない
        e.ponder(new EnginePonder(one(EngineTestUtil.initTable()), 1));
        assertTrue(limit <= e.getFactorySize());
        final long start = System.currentTimeMillis();
        EngineResponse res = EngineTestUtil.think(e,
                match(EngineTestUtil.NOP_LISTENER, one(EngineTestUtil.initTable()), 1500, 1500));
        final long elapsed = System.currentTimeMillis() - start;
        assertNotNull(res.newTable());
        assertTrue("早くやめた: " + elapsed + " ms", 1000 <= elapsed);
        assertTrue("時間を過ぎた: " + elapsed + " ms", elapsed < 2000);
        assertTrue("枝を捨てていない: " + shrinks[0], 2 <= shrinks[0]);
        assertTrue("節が多すぎる: " + maxSize[0], maxSize[0] < limit + over);
    }

    /** 対局でなければ、局面数の上限に達したらやめる。幅を超えた静かな手は読まない */
    @Test
    public void limitTest() {
        EngineExplorerPuct e = engine(EngineTestUtil.HASH_TENSO, 2000);
        e.maxSon(5);
        final long start = System.currentTimeMillis();
        EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(EngineTestUtil.initTable(), 0, true));
        assertNotNull(res.newTable());
        assertTrue(System.currentTimeMillis() - start < 5000);
        assertTrue("節の数: " + e.getFactorySize(), 2000 <= e.getFactorySize());
        // 超えるのは、最後にまとめて展開した分だけ
        assertTrue("節の数: " + e.getFactorySize(), e.getFactorySize() < 2000 + EngineExplorerPuct.LEAVES * 100);
        //
        // 上限 1 なら、ルートを 1 回展開するだけ (初期局面に駒を取る手と王手は無い)
        e = engine(EngineTestUtil.HASH_TENSO, 1);
        e.maxSon(5);
        EngineTestUtil.think(e, match(EngineTestUtil.NOP_LISTENER, one(EngineTestUtil.initTable()), 5000, 5000));
        assertEquals(1 + 5, e.getFactorySize());
    }

    /** 王手されている局面では、幅を超えた受けの手も残す */
    @Test
    public void checkEvasionTest() {
        for (String sfen : new String[] {
                "sfen 4k4/9/9/9/4r4/9/9/9/4K4 b - 1",     // ▲5九玉 に △5五飛 の王手
                "sfen 4k4/9/9/9/4R4/9/9/9/4K4 w - 1"}) {  // △5一玉 に ▲5五飛 の王手
            final Table root = new Table(sfen);
            final int all = root.createChild().size();
            assertTrue(sfen + " 受けの数: " + all, 2 < all);
            // 上限 1 なので、ルートを 1 回展開するだけ
            EngineExplorerPuct e = engine(EngineTestUtil.HASH_TENSO, 1);
            e.maxSon(1);
            EngineTestUtil.think(e, match(EngineTestUtil.NOP_LISTENER, one(root), 5000, 5000));
            assertEquals(sfen, 1 + all, e.getFactorySize());
        }
    }

    /** 受けの手が幅より多くても、どの受けでも詰むなら、詰みを読み切る。
     * 受けを幅で切り捨てると、上限まで読んでも詰みと言い切れない局面 */
    @Test(timeout = 60_000)
    public void checkEvasionMatedTest() {
        for (String sfen : new String[] {
                "sfen 4k4/3R5/2R6/9/9/9/9/9/4K4 b - 1",
                "sfen 4k4/5R3/6R2/9/9/9/9/9/4K4 b - 1",
                "sfen 4k4/9/3+B2R2/9/9/9/9/9/4K4 b - 1"}) {
            EngineExplorerPuct e = engine(EngineTestUtil.MATERIAL_TENSO, 3000);
            e.maxSon(1);
            EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(new Table(sfen), 0, false));
            assertEquals(sfen, EngineExplorerMinMax.MAX_VALUE, res.eval(), 0f);
        }
    }

    /** 先手も後手も、自分が駒得になる手を選ぶ (タダの駒を取る) */
    @Test
    public void captureTest() {
        for (String sfen : new String[] {
                "sfen 4k4/9/9/9/4r4/9/4L4/9/4K4 b - 1",     // ▲5五香 で飛車を取れる
                "sfen 4k4/9/4l4/9/4R4/9/9/9/4K4 w - 1"}) {  // △5五香 で飛車を取れる
            final Table root = new Table(sfen);
            EngineResponse res = EngineTestUtil.think(engine(EngineTestUtil.MATERIAL_TENSO, 5000),
                    match(EngineTestUtil.NOP_LISTENER, one(root), 500, 500));
            assertTrue(sfen + " " + EngineTestUtil.teString(res),
                    root.getTegomaNum(root.getSide()) < res.newTable().getTegomaNum(root.getSide()));
        }
    }

    /** ダメな手は選ばない。対局の後に追加された分も、木を使い回さずに反映する */
    @Test
    public void badMoveTest() {
        final Set<TableInfo> bad = new HashSet<>();
        EngineExplorerPuct e = new EngineExplorerPuct(EngineTestUtil.HASH_TENSO, bad);
        e.maxTableFactory(3000);
        final Table init = EngineTestUtil.initTable();
        final Table first = EngineTestUtil.think(e,
                match(EngineTestUtil.NOP_LISTENER, one(init), 500, 500)).newTable();
        bad.add(new TableInfo(first));
        final Table second = EngineTestUtil.think(e,
                match(EngineTestUtil.NOP_LISTENER, one(init), 500, 500)).newTable();
        assertNotNull(second);
        assertNotEquals(first, second);
    }

    /** 選んだ手の後に相手の詰みがあるときは、詰まされない手に替える */
    @Test
    public void avoidMatedTest() {
        final Table root = new Table(MATE_THREAT_SFEN);
        // ▲1六歩 (詰まされる) を一番良い手に見せる。局面数の上限で、相手の応手はほとんど読ませない
        final Table mated = new Table(root, Table.changeTeStringToInt("+1716FU"));
        EngineExplorerPuct e = engine(table -> table.equals(mated) ? 0.9f : 0.5f, 1);
        EngineResponse res = EngineTestUtil.think(e, match(EngineTestUtil.NOP_LISTENER, one(root), 5000, 5000));
        assertNotNull(res.newTable());
        assertNotEquals(mated, res.newTable());
        final PnDnInfo mate = new PnDnSearch() {
            @Override
            public boolean isEnd() {
                return false;
            }
        }.createNow(res.newTable());
        assertTrue((mate == null) || (mate.getPn(0) != 0));
    }

    /** 前の自分の手番から評価が大きく動いたときだけ、1 回延長する */
    @Test
    public void extendTimeTest() {
        final float[] base = {0.5f};
        EngineExplorerPuct e = engine(slow(
                table -> base[0] + (table.hashCode() & 0xFF) / 10000f, 20), 1_000_000);
        e.maxEvalCache(0);
        final List<Object> sent = new ArrayList<>();
        final List<TableInfo> history = new ArrayList<>(one(EngineTestUtil.initTable()));
        EngineTestUtil.think(e, match(sent::add, history, 500, 2000));
        assertTrue(sent.isEmpty());  // 比べる相手が無い
        //
        history.add(new TableInfo(EngineTestUtil.play("+7776FU")));
        history.add(new TableInfo(EngineTestUtil.play("+7776FU", "-3334FU")));
        EngineTestUtil.think(e, match(sent::add, history, 500, 2000));
        assertTrue(sent.isEmpty());  // ほとんど動いていない
        //
        base[0] = 0.2f;
        history.add(new TableInfo(EngineTestUtil.play("+7776FU", "-3334FU", "+9796FU")));
        history.add(new TableInfo(EngineTestUtil.play("+7776FU", "-3334FU", "+9796FU", "-9394FU")));
        e.createNow(new EngineRequest(EngineTestUtil.NOP_LISTENER, 1,
                one(EngineTestUtil.play("+2726FU")), true, System.currentTimeMillis() + 100));  // 木を捨てさせる
        final long start = System.currentTimeMillis();
        EngineTestUtil.think(e, match(sent::add, history, 500, 2000));
        final long elapsed = System.currentTimeMillis() - start;
        assertEquals(1, sent.size());
        assertTrue("延長していない: " + elapsed + " ms", 1000 <= elapsed);
        assertTrue("延長した時刻を過ぎた: " + elapsed + " ms", elapsed < 2500);
    }

    /** 表示モードは、先頭に今の局面、その後ろに候補を順に入れる。時間制限が無くても終わる */
    @Test(timeout = 30_000)
    public void displayTest() {
        final Table init = EngineTestUtil.initTable();
        final long start = System.currentTimeMillis();
        EngineResponse res = EngineTestUtil.think(engine(EngineTestUtil.HASH_TENSO, 100),
                EngineTestUtil.request(init, -1, true));
        assertTrue(System.currentTimeMillis() - start < EngineExplorerPuct.NO_LIMIT_MS + 2000);
        assertEquals(init, res.displayList().getFirst().table);
        assertTrue(2 <= res.displayList().size());
        final EvalInfo last = (EvalInfo) res.displayList().getLast();
        assertEquals(res.newTable(), last.table);
        assertEquals(res.eval(), last.eval, 0f);
    }

    /** 詰んでいる局面と、モデルが無い場合でも例外にならない */
    @Test
    public void noMoveTest() throws Exception {
        final Table mated = EngineTestUtil.loadCsa("mate", "001詰み_歩ひも.csa");
        EngineResponse res = EngineTestUtil.think(engine(EngineTestUtil.HASH_TENSO, 1000),
                EngineTestUtil.request(mated, 0, false));
        assertEquals(TableDefine.LOS, res.te());
        //
        res = EngineTestUtil.think(engine(table -> null, 1000),
                EngineTestUtil.request(EngineTestUtil.initTable(), 0, false));
        assertNotNull(res.newTable());
    }

    /** 先読みした木を、相手が指した後の探索で使い回す */
    @Test
    public void ponderReuseTest() {
        final Table root = EngineTestUtil.play("+7776FU");
        int max = 0;
        for (TableInfo reply : root.createChild()) {
            EngineExplorerPuct e = engine(EngineTestUtil.HASH_TENSO, 5000);
            e.ponder(new EnginePonder(List.of(), 0));  // 読む局面が無くても例外にならない
            e.ponder(new EnginePonder(one(root), 2));
            // 対局でない要求は、上限を 1 にすると新しく展開しないので、残っているのは先読みした木だけ
            e.maxTableFactory(1);
            // 対局と同じように、先読みのときの局面の続きを渡す
            EngineTestUtil.think(e, new EngineRequest(x -> { }, 3,
                    List.of(new TableInfo(root), reply), false, 0));
            max = Math.max(max, e.getFactorySize());
        }
        assertTrue("先読みした木が残っていない: " + max, 500 < max);
    }

    /** 先読みで一番多く読んだ手を相手が指したときだけ当たりとし、この対局で当たった率を知らせる。先読みしなければ知らせない */
    @Test
    public void ponderMessageTest() {
        assertEquals("ponder hit: reuse=123/456 total=2/3 (67%)", EngineExplorerPuct.ponderMessage(true, 123, 456, 2, 3));
        assertEquals("ponder miss: reuse=0/456 total=0/1 (0%)", EngineExplorerPuct.ponderMessage(false, 0, 456, 0, 1));
        //
        final Table root = EngineTestUtil.play("+7776FU");
        int hits = 0;
        for (TableInfo reply : root.createChild()) {
            final EngineExplorerPuct e = engine(EngineTestUtil.HASH_TENSO, 2000);
            final List<TableInfo> history = List.of(new TableInfo(root), reply);
            for (int game = 0; game < 2; game++) {  // 次の対局では、数え直す
                assertEquals(0, ponderMessages(e, history).size());
                e.ponder(new EnginePonder(one(root), 1));
                final List<String> messages = ponderMessages(e, history);
                assertEquals(1, messages.size());
                final boolean isHit = messages.getFirst().startsWith("ponder hit");
                assertTrue(messages.getFirst(), messages.getFirst().contains(isHit ? "total=1/1 (100%)" : "total=0/1 (0%)"));
                hits += isHit ? 1 : 0;
            }
        }
        assertTrue("当たりが 1 手だけでない: " + hits, (1 <= hits) && (hits <= 4));  // 2 局目は前の木の続きなので、読む量が違う
    }

    /** 対局の自分の手番として少し考えさせ、先読みについて知らせた文だけを集める */
    private static List<String> ponderMessages(EngineExplorerPuct e, List<TableInfo> history) {
        final List<String> list = new ArrayList<>();
        EngineTestUtil.think(e, match(x -> {
            if ((x instanceof GUIMessage(String message)) && message.startsWith("ponder")) {
                list.add(message);
            }
        }, history, 20, 20));
        return list;
    }

    /** 先読み中に思考の要求が来たら、先読みをやめて、時間内に指す */
    @Test(timeout = 30_000)
    public void interruptPonderTest() throws Exception {
        EngineExplorerPuct e = engine(slow(EngineTestUtil.HASH_TENSO, 1000), Long.MAX_VALUE);
        final Thread t = new Thread(e, "puct-test");
        t.setDaemon(true);
        t.start();
        try {
            e.send(new EnginePonder(one(EngineTestUtil.play("+7776FU")), 2));
            Thread.sleep(300);  // 先読みを始めさせる
            final BlockingQueue<Object> results = new LinkedBlockingQueue<>();
            final long start = System.currentTimeMillis();
            e.send(match(results::put, one(EngineTestUtil.play("+7776FU", "-3334FU")), 1000, 1000));
            final Object res = results.poll(10, TimeUnit.SECONDS);
            assertTrue("応答が違う: " + res, (res instanceof EngineResponse x) && (x.newTable() != null));
            assertTrue(System.currentTimeMillis() - start < 3000);
        } finally {
            t.interrupt();
        }
    }

    /**
     * 詰み確認係があると、同じ局面数の上限でも、木の中の詰みに気づいて勝ちを読み切る。
     * test_07_tume.csa は、局面数の上限が 1000 だと、モンテカルロ木探索だけでは詰みまで届かない
     * @throws Exception 例外
     */
    @Test(timeout = 60_000)
    public void mateProverTest() throws Exception {
        final Table table = EngineTestUtil.loadCsa("mate_engine", "test_07_tume.csa");
        //
        final EngineExplorerPuct plain = engine(EngineTestUtil.MATERIAL_TENSO, 1000);
        plain.useMateProver(false);
        final EngineResponse without = EngineTestUtil.think(plain,
                match(EngineTestUtil.NOP_LISTENER, one(table), 3000, 3000));
        assertTrue("詰み確認係が無くても読み切った: " + without.eval(), without.eval() < EngineExplorerMinMax.MAX_VALUE);
        assertEquals(0, plain.mateProver().solved());
        //
        final EngineExplorerPuct helped = engine(EngineTestUtil.MATERIAL_TENSO, 1000);
        final BlockingQueue<Object> gui = new LinkedBlockingQueue<>();
        try {
            final long start = System.currentTimeMillis();
            final EngineResponse with = EngineTestUtil.think(helped,
                    match(gui::put, one(table), 5000, 5000));
            assertEquals(EngineExplorerMinMax.MAX_VALUE, with.eval(), 0f);
            assertTrue("時間を使い切った", System.currentTimeMillis() - start < 5000);
            assertTrue(0 < helped.mateProver().solved());
            //
            // 読み終えたら、詰み確認係もやめている (溜まっている局面は捨てる)
            assertEquals(0, helped.mateProver().pending());
            //
            // 詰み確認係が調べた数と、見つけた詰みの数を GUI に知らせる
            // (読み終えた直後に、やめる途中の局面の数が変わることがあるので、数は文から読む)
            final String message = gui.stream()
                    .filter(x -> x instanceof GUIMessage).map(x -> ((GUIMessage) x).message())
                    .filter(m -> m.startsWith("mate prover:")).findFirst().orElse(null);
            assertNotNull("GUI に知らせていない: " + gui, message);
            final java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("checked=(\\d+) mate=(\\d+) \\(total checked=(\\d+) mate=(\\d+)\\)").matcher(message);
            assertTrue(message, m.find());
            assertTrue("詰みを見つけていない: " + message, 0 < Integer.parseInt(m.group(2)));
            assertTrue(message, Integer.parseInt(m.group(2)) <= Integer.parseInt(m.group(1)));
            assertEquals("1 回目の探索なので、この探索の分とこれまでの分は同じ", m.group(1), m.group(3));
        } finally {
            helped.mateProver().stop();
        }
    }

    /** まとめる局面の数は、時間が過ぎていて、読むのにかかった時間が 0 でも計算できること */
    @Test
    public void batchSizeTest() {
        final EngineExplorerPuct engine = new EngineExplorerPuct(EngineTestUtil.HASH_TENSO, Set.of());
        engine.targetTime(0);
        assertEquals(8, engine.batchSize(-1, 0, 8));  // 時間制限が無い
        engine.targetTime(1);
        assertEquals(1, engine.batchSize(-1, 0, 8));
        assertEquals(1, engine.batchSize(0, 100, 8));
        assertEquals(4, engine.batchSize(50, 100, 8));
        assertEquals(8, engine.batchSize(100, 100, 8));
    }
}
