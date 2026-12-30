package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.*;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/**
 * EngineExplorerMinMax の JUnit4 テスト
 */
public class EngineExplorerMinMaxTest {

    /** SendListener の mock */
    public SendListener forResult = x -> {
        if (x instanceof String resultString) {
            System.out.println(resultString);
        } else if (x instanceof GUIMessage(String message)) {
            System.out.println(message);
        }
    };

    private final TensoInterface mockTenso = new MockTensoInterface();
    private EngineExplorerMinMax engine;

    /** モックの TensoInterface（評価値を固定で返す） */
    private static class MockTensoInterface implements TensoInterface {
        @Override
        public Float runCompiledModel(Table table) {
            return 0.5f; // 固定評価
        }
    }

    @Before
    public void setUp() {
        // ダミーの悪手セット
        Set<AbstractTable> badSet = new HashSet<>();
        Table table = new Table(null, 0);
        int te =  Table.changeTeStringToInt("+9796FU");
        table = new Table(table, te);
        badSet.add(new AbstractTable(table));

        engine = new EngineExplorerMinMax(mockTenso, badSet);
        engine.maxTableFactory(1000000);
        engine.maxLevel(3);
        engine.maxSon(5);
        engine.maxNoChange(5);
    }

    /** 設定値の確認 */
    @Test
    public void settingValueTest() {
        final long maxTableFactory = 1000001;
        final int maxLevel = 2;
        final int maxSon = 4;
        final int maxNoChange = 3;
        //
        engine.maxTableFactory(maxTableFactory);
        engine.maxLevel(maxLevel);
        engine.maxSon(maxSon);
        engine.maxNoChange(maxNoChange);
        //
        Assert.assertEquals(maxTableFactory, engine.maxTableFactory());
        Assert.assertEquals(maxLevel, engine.maxLevel());
        Assert.assertEquals(maxSon, engine.maxSon());
        Assert.assertEquals(maxNoChange, engine.maxNoChange());
        //
        // 0以下は指定できない
        engine.maxLevel(0);
        Assert.assertEquals(1, engine.maxLevel());
        //
        // 0以下は指定できない
        engine.maxSon(0);
        Assert.assertEquals(1, engine.maxSon());
    }

    /** createNow() が例外なく動くか */
    @Test
    public void createNowTest() {
        Table table = new Table(null, 0);
        AbstractTable addTable = new AbstractTable(table);
        int turn = -1;
        List<AbstractTable> addTableList = new ArrayList<>();
        addTableList.add(addTable);
        boolean display = false;
        EngineRequest req = new EngineRequest(forResult, turn, addTableList, display, 0);

        engine.createNow(req);

        EngineResponse res = engine.getNow();
        assertNotNull(res);
    }

    /** alphaBeta が値を返すか */
    @Test
    public void alphaBetaTest() {
        Table table = new Table(null, 0);
        MinMaxEvalTable evalTable = new MinMaxEvalTable(table, 0.3f, 20);

        float alpha = EngineExplorerMinMax.MIN_VALUE;
        float beta = EngineExplorerMinMax.MAX_VALUE;
        float result = engine.alphaBeta(
                evalTable, 5, 3, alpha, beta, table,null);

        assertTrue(result >= EngineExplorerMinMax.MIN_VALUE);
        assertTrue(result <= EngineExplorerMinMax.MAX_VALUE);
    }

    /** 子局面はキャッシュされ、同じ局面を再展開しても評価(tenso)は再計算されない */
    @Test
    public void childCacheTest() {
        int[] count = {0};
        EngineExplorerMinMax e = new EngineExplorerMinMax(t -> {
            count[0]++;
            return (t.hashCode() & 0xFFFF) / 65535f;
        }, new HashSet<>());
        e.maxTableFactory(1000000);
        e.maxSon(30);
        e.maxNoChange(1000);
        Table table = new Table(null, 0);
        MinMaxEvalTable root = new MinMaxEvalTable(table, 0.5f, 0);
        e.alphaBeta(root, 0, 1, EngineExplorerMinMax.MIN_VALUE, EngineExplorerMinMax.MAX_VALUE, table, null);
        assertNotNull(root.childCache);
        assertEquals(30, root.childCache.length);
        assertEquals(30, count[0]);
        MinMaxEvalTable[] snapshot = root.childCache.clone();
        //
        e.alphaBeta(root, 0, 1, EngineExplorerMinMax.MIN_VALUE, EngineExplorerMinMax.MAX_VALUE, table, null);
        assertEquals("再展開では評価しない", 30, count[0]);
        assertArrayEquals("キャッシュの並び(生成順)は変わらない", snapshot, root.childCache);
    }

    /** 割り込み中に展開した子局面はキャッシュしない */
    @Test
    public void childCacheNotStoredWhenInterruptedTest() throws InterruptedException {
        Table table = new Table(null, 0);
        MinMaxEvalTable root = new MinMaxEvalTable(table, 0.5f, 0);
        engine.send(new EngineStop());
        engine.alphaBeta(root, 0, 1, EngineExplorerMinMax.MIN_VALUE, EngineExplorerMinMax.MAX_VALUE, table, null);
        assertNull(root.childCache);
    }

    /** 反復深化の結果は先手なら最大評価、後手なら最小評価の方向になる */
    @Test
    public void createNowDepth1Test() {
        EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>());
        e.maxLevel(1);
        e.maxSon(100);
        e.maxNoChange(1000);
        Table table = new Table(null, 0);
        EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(table, 0, false));
        float max = -1;
        for (AbstractTable c : table.createChild()) {
            max = Math.max(max, EngineTestUtil.HASH_TENSO.runCompiledModel(c.table));
        }
        assertEquals(max, res.eval(), 0f);
        assertEquals(table, res.oldTable());
    }

    /** 駒得の評価関数で、指定の深さだけ読むエンジンを作る */
    private static EngineExplorerMinMax materialEngine(int level, int son) {
        EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.MATERIAL_TENSO, new HashSet<>());
        e.maxTableFactory(1000000);
        e.maxLevel(level);
        e.maxSon(son);
        e.maxNoChange(1000);
        return e;
    }

    /** 駒を取る手と王手は、幅の制限に関係なく読む */
    @Test
    public void isTacticalTest() {
        Table t = new Table("sfen 4k4/9/9/9/4r4/9/9/4R4/4K4 b - 1");
        Table capture = new Table(t, Table.changeTeStringToInt("+5855HI"));
        Table quiet = new Table(t, Table.changeTeStringToInt("+5868HI"));
        assertTrue(EngineExplorerMinMax.isTactical(t, capture));
        assertFalse(EngineExplorerMinMax.isTactical(t, quiet));
        // 王手: 6八の飛車を5八へ動かして、5一の後手玉に効かせる
        Table t2 = new Table("sfen 4k4/9/9/9/9/9/9/3R5/4K4 b - 1");
        Table check = new Table(t2, Table.changeTeStringToInt("+6858HI"));
        assertTrue(EngineExplorerMinMax.isTactical(t2, check));
    }

    /** 応答のクラスは自分のクラス (StatusManager が応答元の判定に使う) */
    @Test
    public void responseClassTest() {
        EngineExplorerMinMax e = materialEngine(1, 4);
        EngineRequest r = EngineTestUtil.request(EngineTestUtil.initTable(), 0, false);
        e.fail(r);
        assertEquals(EngineExplorerMinMax.class, e.getNow().cls());
        e.createNow(r);
        assertEquals(EngineExplorerMinMax.class, e.getNow().cls());
    }

    /**
     * 先手の手番。後手は金を持っていて、▲5九玉の頭 (5八) に金を打つと詰む (△5七歩が支える)。
     * 先手が関係ない手 (▲1六歩) を指すと詰まされる
     */
    private static final String MATE_THREAT_SFEN = "sfen 4k4/9/9/9/9/9/4p3P/9/4K4 b g 1";

    /** 相手の詰みがあるか (テスト用。時間制限なしで読む)
     * @param table 指した後の局面 (相手の手番)
     * @return 相手に詰みがあれば true
     */
    private static boolean opponentHasMate(Table table) {
        PnDnSearch checker = new PnDnSearch() {
            @Override
            public boolean isEnd() {
                return false;
            }
        };
        PnDnTable mate = checker.createNow(table);
        return (mate != null) && (mate.getPn(0) == 0);
    }

    /** 指した後に相手の詰みがある手は選ばず、詰まされない手を選ぶ */
    @Test
    public void chooseNotMatedTest() {
        Table root = new Table(MATE_THREAT_SFEN);
        Table bad = new Table(root, Table.changeTeStringToInt("+1716FU"));
        assertTrue(opponentHasMate(bad));  // 前提: ▲1六歩 は詰まされる
        //
        EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>());
        List<MinMaxEvalTable> candidates = new ArrayList<>();
        candidates.add(new MinMaxEvalTable(bad, 0.5f, 0));
        for (AbstractTable c : root.createChild()) {
            if (!c.table.equals(bad)) {
                candidates.add(new MinMaxEvalTable(c.table, 0.5f, 0));
            }
        }
        MinMaxEvalTable chosen = e.chooseNotMated(candidates);
        assertNotNull(chosen);
        assertNotEquals(bad, chosen.table);
        assertFalse(opponentHasMate(chosen.table));
        //
        // 詰まされる手しか無ければ null (最善手のままにする)
        assertNull(e.chooseNotMated(List.of(new MinMaxEvalTable(bad, 0.5f, 0))));
    }

    /** ほかの係がもう確かめた結果があれば、読み直さずに使う */
    @Test
    public void knownMateTest() {
        Table root = new Table(MATE_THREAT_SFEN);
        Table bad = new Table(root, Table.changeTeStringToInt("+1716FU"));
        Table other = root.createChild().stream().map(c -> c.table).filter(t -> !t.equals(bad)).findFirst().orElseThrow();
        // bad は詰まされないと言い張り、other は詰まされると言い張る係 (読まずに結果だけ返す)
        EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>()) {
            @Override
            Boolean knownMate(Table afterMove) {
                return afterMove.equals(other);
            }
        };
        MinMaxEvalTable first = new MinMaxEvalTable(other, 0.5f, 0);
        MinMaxEvalTable second = new MinMaxEvalTable(bad, 0.5f, 0);
        assertSame(second, e.chooseNotMated(List.of(first, second)));  // 係の結果だけで決まる
    }

    /** 読みの時間が短いときは、延長してよい時刻まで、相手の詰みの確認を延ばす */
    @Test
    public void mateCheckTargetTest() {
        // 延長してよい時刻は、ターゲット時間より前にならない
        assertEquals(900, new EngineRequest(null, 1, null, false, 900, 100).extendedTargetTime());
        assertEquals(950, new EngineRequest(null, 1, null, false, 900, 950).extendedTargetTime());
        final long now = 1_000_000L;
        // 残りが十分ある: そのまま
        assertEquals(now + 5000, EngineExplorerMinMax.mateCheckTarget(now + 5000, now + 9000, now));
        // 残りが短い: MATE_CHECK_MIN_MS まで延ばす
        assertEquals(now + EngineExplorerMinMax.MATE_CHECK_MIN_MS,
                EngineExplorerMinMax.mateCheckTarget(now + 200, now + 9000, now));
        // 延長してよい時刻より先には延ばさない
        assertEquals(now + 700, EngineExplorerMinMax.mateCheckTarget(now + 200, now + 700, now));
        // 延長できないなら、そのまま
        assertEquals(now + 200, EngineExplorerMinMax.mateCheckTarget(now + 200, now + 200, now));
    }

    /** 時間制限があるときは、手を決めた後で相手の詰みを確かめ、時間内に詰まされない手を返す */
    @Test
    public void avoidMatedMoveTest() {
        Table root = new Table(MATE_THREAT_SFEN);
        EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>());
        List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(root));
        long start = System.currentTimeMillis();
        EngineRequest r = new EngineRequest(EngineTestUtil.NOP_LISTENER, 0, list, false, start + 2000);
        EngineResponse res = EngineTestUtil.think(e, r);
        long elapsed = System.currentTimeMillis() - start;
        assertNotNull(res.newTable());
        assertFalse(opponentHasMate(res.newTable()));
        assertTrue("時間を過ぎた: " + elapsed + " ms", elapsed < 2500);
    }

    /** 前の自分の手番から評価が大きく動いたときだけ、延長した時刻まで考える */
    @Test
    public void extendTimeTest() {
        final float[] base = {0.5f};
        // 局面ごとに少しだけ違う評価値を、ゆっくり返す (時間切れの前に読み終わらないようにする)
        EngineExplorerMinMax e = new EngineExplorerMinMax(table -> {
            java.util.concurrent.locks.LockSupport.parkNanos(200_000);
            return base[0] + (table.hashCode() & 0xFF) / 10000f;
        }, new HashSet<>());
        e.maxNoChange(1000);
        e.maxEvalCache(0);
        List<Object> sent = new ArrayList<>();
        List<AbstractTable> history = new ArrayList<>();
        history.add(new AbstractTable(EngineTestUtil.play()));
        //
        // 1 手目: 比べる相手が無いので延長しない
        assertTrue(thinkMillis(e, sent, history) < 1000);
        assertTrue(sent.isEmpty());
        //
        // 評価がほとんど動かなければ延長しない
        history.add(new AbstractTable(EngineTestUtil.play("+7776FU")));
        history.add(new AbstractTable(EngineTestUtil.play("+7776FU", "-3334FU")));
        assertTrue(thinkMillis(e, sent, history) < 1000);
        assertTrue(sent.isEmpty());
        //
        // 評価が大きく動いたら 1 回だけ延長する
        base[0] = 0.2f;
        history.add(new AbstractTable(EngineTestUtil.play("+7776FU", "-3334FU", "+2726FU")));
        history.add(new AbstractTable(EngineTestUtil.play("+7776FU", "-3334FU", "+2726FU", "-8384FU")));
        long elapsed = thinkMillis(e, sent, history);
        assertTrue("延長していない: " + elapsed + " ms", 1000 <= elapsed);
        assertTrue("延長した時刻を過ぎた: " + elapsed + " ms", elapsed < 2500);
        assertEquals(1, sent.size());
        assertNotNull(e.getNow().newTable());
        //
        // 1 つ前の自分の手番を探索していなければ (別の対局など)、評価が違っても延長しない
        base[0] = 0.8f;
        List<AbstractTable> other = List.of(new AbstractTable(EngineTestUtil.play("+2726FU")),
                new AbstractTable(EngineTestUtil.play("+2726FU", "-8384FU")),
                new AbstractTable(EngineTestUtil.play("+2726FU", "-8384FU", "+2625FU")));
        assertTrue(thinkMillis(e, sent, other) < 1000);
        assertEquals(1, sent.size());
    }

    /** 局面数の上限に達して止まったときも延長し、延長中も局面数は上限の近くに収まる */
    @Test
    public void extendTimeAtFactoryLimitTest() {
        final float[] base = {0.5f};
        final int[] maxSize = {0};
        final EngineExplorerMinMax[] engine = new EngineExplorerMinMax[1];
        EngineExplorerMinMax e = new EngineExplorerMinMax(table -> {
            maxSize[0] = Math.max(maxSize[0], engine[0].getFactorySize());
            return base[0] + (table.hashCode() & 0xFF) / 10000f;
        }, new HashSet<>());
        engine[0] = e;
        final int limit = 1000;  // 0.5 秒よりずっと前に達する
        e.maxTableFactory(limit);
        e.maxNoChange(1000);
        List<Object> sent = new ArrayList<>();
        List<AbstractTable> history = new ArrayList<>();
        history.add(new AbstractTable(EngineTestUtil.play()));
        thinkMillis(e, sent, history);
        assertTrue(sent.isEmpty());
        //
        base[0] = 0.2f;
        e.maxEvalCache(0);
        history.add(new AbstractTable(EngineTestUtil.play("+7776FU")));
        history.add(new AbstractTable(EngineTestUtil.play("+7776FU", "-3334FU")));
        assertTrue(thinkMillis(e, sent, history) < 2500);
        assertEquals(1, sent.size());
        assertNotNull(e.getNow().newTable());
        assertTrue("局面数が上限を大きく超えた: " + maxSize[0], maxSize[0] < limit + 600);
    }

    /** 深く読んで最善手の評価が急落したら延長し、まだ読んでいない手を続きから読んで、別の手に替える */
    @Test
    public void extendTimeOnDropTest() {
        final Table init = EngineTestUtil.initTable();
        final Table trap = EngineTestUtil.play("+7776FU");
        int p = 0;
        while ((trap.getKoma(p) == init.getKoma(p)) || (trap.getKoma(p) == TableDefine.pNull)) {
            p++;
        }
        final int pos = p;  // 7六
        final Set<Table> firstMoves = new HashSet<>();
        for (AbstractTable c : init.createChild()) {
            firstMoves.add(c.table);
        }
        final long start = System.currentTimeMillis();
        final boolean[] slept = {false};
        // ▲7六歩は、1 手だけ読むと 0.9、相手の応手まで読むと 0.3。ほかの手は 0.5
        EngineExplorerMinMax e = new EngineExplorerMinMax(table -> {
            if (table.equals(trap)) {
                return 0.9f;
            }
            if (table.getKoma(pos) == trap.getKoma(pos)) {
                return 0.3f;
            }
            if (!slept[0] && !firstMoves.contains(table)) {
                // ▲7六歩を読み終えて、2 番目の手を読み始めたところで時間切れにする
                slept[0] = true;
                while (System.currentTimeMillis() <= start + 2000) {
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
                }
            }
            return 0.5f;
        }, new HashSet<>());
        e.maxNoChange(1000);
        List<Object> sent = new ArrayList<>();
        EngineResponse res = EngineTestUtil.think(e, new EngineRequest(sent::add, 1,
                List.of(new AbstractTable(init)), false, start + 2000, start + 4000));
        assertTrue(slept[0]);
        assertEquals(List.of("extend time: 0.900 -> 0.300"),
                sent.stream().map(x -> ((GUIMessage) x).message()).toList());
        assertNotEquals(trap, res.newTable());
        assertEquals(0.5f, res.eval(), 0.1f);
        assertTrue(System.currentTimeMillis() < start + 4500);
    }

    /** 0.5 秒 (延長したら 2 秒) の時間制限で考えて、かかった時間を返す
     * @param e エンジン
     * @param sent 通知の記録先
     * @param history 対局の履歴
     * @return かかった時間 (ミリ秒)
     */
    private static long thinkMillis(EngineExplorerMinMax e, List<Object> sent, List<AbstractTable> history) {
        long start = System.currentTimeMillis();
        EngineTestUtil.think(e, new EngineRequest(sent::add, history.size(), history, false,
                start + 500, start + 2000));
        return System.currentTimeMillis() - start;
    }

    /**
     * 往復の確認用の局面: 先手は ▲3九銀→4八銀 と指し、後手は △5一玉→4一玉 と指した。
     * 次の ▲4八銀→3九銀 は前の手を元に戻す手
     * @return [4 手前は無し] 2 手前 (▲3九銀の局面)、1 手前、今の局面
     */
    private static List<AbstractTable> undoHistory() {
        Table h0 = new Table("sfen 4k4/9/9/9/9/9/9/9/4K1S2 b - 1");
        Table h1 = new Table(h0, Table.changeTeStringToInt("+3948GI"));
        Table h2 = new Table(h1, Table.changeTeStringToInt("-5141OU"));
        return List.of(new AbstractTable(h0), new AbstractTable(h1), new AbstractTable(h2));
    }

    /** 駒を少し前にいたマスへ戻す手の判定と、履歴から自分の手番だった局面を取り出す処理 */
    @Test
    public void isReturnMoveTest() {
        List<AbstractTable> history = undoHistory();
        Table h0 = history.get(0).table;
        Table root = history.get(2).table;
        List<Table> past = EngineExplorerMinMax.pastMyTables(history);
        assertEquals(List.of(h0), past);
        assertTrue(EngineExplorerMinMax.pastMyTables(history.subList(2, 3)).isEmpty());
        //
        Table undo = new Table(root, Table.changeTeStringToInt("+4839GI"));
        Table other = new Table(root, Table.changeTeStringToInt("+4837GI"));
        assertTrue(EngineExplorerMinMax.isReturnMove(root, undo, past, 0));
        assertFalse(EngineExplorerMinMax.isReturnMove(root, other, past, 0));
        assertFalse(EngineExplorerMinMax.isReturnMove(root, undo, List.of(), 0));  // 履歴が無い
        //
        // 間に別の駒の手を挟んでから戻る: ▲5九玉→4八玉、△4一玉→5一玉、▲3九銀→4八銀 の後の ▲4八玉→5九玉
        // (玉は 2 手前ではなく、4 手前にいたマスへ戻る)
        Table a0 = new Table("sfen 4k4/9/9/9/9/9/9/9/4K1S2 b - 1");
        Table a1 = new Table(a0, Table.changeTeStringToInt("+5948OU"));
        Table a2 = new Table(a1, Table.changeTeStringToInt("-5141OU"));
        Table a3 = new Table(a2, Table.changeTeStringToInt("+3938GI"));
        Table a4 = new Table(a3, Table.changeTeStringToInt("-4151OU"));
        List<AbstractTable> h2 = List.of(new AbstractTable(a0), new AbstractTable(a1),
                new AbstractTable(a2), new AbstractTable(a3), new AbstractTable(a4));
        Table kingBack = new Table(a4, Table.changeTeStringToInt("+4859OU"));
        assertTrue(EngineExplorerMinMax.isReturnMove(a4, kingBack, EngineExplorerMinMax.pastMyTables(h2), 0));
        // 範囲 (UNDO_WINDOW) より古い局面は見ない
        assertFalse(EngineExplorerMinMax.isReturnMove(a4, kingBack, List.of(a2), 0));
    }

    /** 駒を取る手と、後ろに下がれない駒の手は、前に同じ駒がいたマスへ動いても往復とみなさない */
    @Test
    public void isReturnMoveCaptureTest() {
        // ▲3九銀→4八銀、△3一飛→3九飛成 の後の ▲4八銀→3九銀 (竜を取る)。銀は 2 手前にいたマスへ戻るが、取る手なので往復ではない
        Table b0 = new Table("sfen 4k1r2/9/9/9/9/9/9/9/4K1S2 b - 1");
        Table b1 = new Table(b0, Table.changeTeStringToInt("+3948GI"));
        Table b2 = new Table(b1, Table.changeTeStringToInt("-3139RY"));
        Table capture = new Table(b2, Table.changeTeStringToInt("+4839GI"));
        assertEquals(b2.getTegomaNum(0) + 1, capture.getTegomaNum(0));  // 前提: 竜を取った
        assertFalse(EngineExplorerMinMax.isReturnMove(b2, capture, List.of(b0), 0));
        //
        // 歩は後ろに下がれないので、前に歩がいたマスへ進んでも (交換の後の別の歩) 往復ではない
        Table before = new Table("sfen 4k4/9/9/9/2P6/9/9/9/4K4 b - 1");  // 少し前: 7五に歩
        Table now = new Table("sfen 4k4/9/9/9/9/2P6/9/9/4K4 b - 1");     // 今: 7六に歩 (交換の後に打った)
        Table pawn = new Table(now, Table.changeTeStringToInt("+7675FU"));
        assertFalse(EngineExplorerMinMax.isReturnMove(now, pawn, List.of(before), 0));
        // 同じ形でも、後ろに下がれる銀なら往復
        Table sBefore = new Table("sfen 4k4/9/9/9/2S6/9/9/9/4K4 b - 1");
        Table sNow = new Table("sfen 4k4/9/9/9/9/2S6/9/9/4K4 b - 1");
        Table silver = new Table(sNow, Table.changeTeStringToInt("+7675GI"));
        assertTrue(EngineExplorerMinMax.isReturnMove(sNow, silver, List.of(sBefore), 0));
    }

    /** 駒を前にいたマスへ戻す手は、評価が少し良くても選ばない (履歴が無ければ選ぶ) */
    @Test
    public void penalizeUndoTest() {
        List<AbstractTable> history = undoHistory();
        Table root = history.get(2).table;
        Table undo = new Table(root, Table.changeTeStringToInt("+4839GI"));
        // 元に戻す手だけを、ほかの手より 1% 良く見る評価関数
        TensoInterface tenso = t -> t.equalsTableOnly(undo) ? 0.51f : 0.5f;
        //
        EngineExplorerMinMax e = new EngineExplorerMinMax(tenso, new HashSet<>());
        e.maxTableFactory(1000000);
        e.maxLevel(1);
        e.maxSon(100);
        e.maxNoChange(1000);
        // 履歴が無ければ、元に戻す手を選ぶ
        EngineResponse noHistory = EngineTestUtil.think(e, EngineTestUtil.request(root, 2, false));
        assertTrue(noHistory.newTable().equalsTableOnly(undo));
        // 履歴があれば、元に戻す手は罰点で 0.48 になるので、ほかの手 (0.5) を選ぶ
        EngineResponse withHistory = EngineTestUtil.think(e,
                new EngineRequest(EngineTestUtil.NOP_LISTENER, 2, history, false, 0));
        assertFalse(withHistory.newTable().equalsTableOnly(undo));
        assertEquals(0.5f, withHistory.eval(), 0f);
        //
        // 詰みの値には罰点を付けない
        assertEquals(EngineExplorerMinMax.MAX_VALUE, e.penalizeUndo(root, undo, EngineExplorerMinMax.MAX_VALUE, true), 0f);
        assertEquals(0.5f - EngineExplorerMinMax.UNDO_PENALTY, e.penalizeUndo(root, undo, 0.5f, true), 1e-6f);
    }
}
