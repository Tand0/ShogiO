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
    public void testSettingValue() {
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
    public void testCreateNow() {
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
    public void testAlphaBeta() {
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
    public void testChildCache() {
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
    public void testChildCacheNotStoredWhenInterrupted() throws InterruptedException {
        Table table = new Table(null, 0);
        MinMaxEvalTable root = new MinMaxEvalTable(table, 0.5f, 0);
        engine.send(new EngineStop());
        engine.alphaBeta(root, 0, 1, EngineExplorerMinMax.MIN_VALUE, EngineExplorerMinMax.MAX_VALUE, table, null);
        assertNull(root.childCache);
    }

    /** 反復深化の結果は先手なら最大評価、後手なら最小評価の方向になる */
    @Test
    public void testCreateNowDepth1() {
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
    public void testIsTactical() {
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
    public void testResponseClass() {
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
        EnginePnDnImpl checker = new EnginePnDnImpl() {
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
}
