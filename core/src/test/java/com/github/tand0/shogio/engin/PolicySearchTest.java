package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.MoveLabel;
import com.github.tand0.shogio.util.PolicyTenso;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Policy を探索の有望さに混ぜる処理のテスト */
public class PolicySearchTest {

    /** 合法手だけの確率に直し、選ばれた手の足し分が一番大きくなる */
    @Test
    public void setPolicyTest() {
        final Table table = new Table(null, 0);
        final EngineExplorerPuct.Node x = new EngineExplorerPuct.Node(table, 0.5f);
        final List<EngineExplorerPuct.Node> list = new ArrayList<>();
        final MoveLabel label = new MoveLabel(table);
        final float[] policy = new float[81 * 27];
        int best = -1;
        for (TableInfo c : table.createChild()) {
            if (table.getNewTe(c.table) == Table.changeTeStringToInt("+2726FU")) {
                best = list.size();
            }
            list.add(new EngineExplorerPuct.Node(c.table, 0.5f));
        }
        Assert.assertTrue(0 <= best);
        java.util.Arrays.fill(policy, 100f);  // 合法手でない手の値は、大きくても無視する
        for (EngineExplorerPuct.Node y : list) {
            policy[label.toIndex(table.getNewTe(y.table))] = 0f;
        }
        policy[label.toIndex(table.getNewTe(list.get(best).table))] = 3f;
        EngineExplorerPuct.setPolicy(x, list, policy);
        double sum = 0;
        for (int i = 0; i < list.size(); i++) {
            Assert.assertTrue((i == best) || (list.get(i).policyBias < list.get(best).policyBias));
            sum += Math.exp(list.get(i).policyBias / EngineExplorerPuct.POLICY_RATE);
        }
        Assert.assertEquals(1.0, sum, 1e-6);
        Assert.assertEquals(EngineExplorerPuct.POLICY_TEMPERATURE, x.temperature, 0.0);
    }

    /** 決まった Policy を返す推論。勝率を頼まれた局面を覚える */
    private static final class FakeTenso implements PolicyTenso {
        /** true: Policy を先に求める */
        private final boolean first;
        /** true: Policy を頼んだ局面の勝率も返す */
        private final boolean withValue;
        /** 勝率を頼まれた局面の数 */
        private int values = 0;
        /** 1 回に頼むと速い局面の数 */
        private int leaves = DEFAULT_LEAVES;
        /** Policy を頼まれた局面 (頼まれた順) */
        private final List<Table> policies = new ArrayList<>();
        /** Policy を 1 回に頼まれた局面の数の最大 */
        private int maxPolicies = 0;

        /** コンストラクタ
         * @param first true: Policy を先に求める */
        FakeTenso(boolean first) {
            this(first, !first);
        }

        /** コンストラクタ
         * @param first true: Policy を先に求める
         * @param withValue true: Policy を頼んだ局面の勝率も返す */
        FakeTenso(boolean first, boolean withValue) {
            this.first = first;
            this.withValue = withValue;
        }

        @Override
        public boolean hasPolicy() {
            return true;
        }

        @Override
        public boolean isPolicyFirst() {
            return first;
        }

        @Override
        public boolean isValueWithPolicy() {
            return withValue;
        }

        @Override
        public int leaves() {
            return leaves;
        }

        @Override
        public Float runCompiledModel(Table table) {
            values++;
            return EngineTestUtil.MATERIAL_TENSO.runCompiledModel(table);
        }

        @Override
        public List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables) {
            maxPolicies = Math.max(maxPolicies, policyTables.size());
            policies.addAll(policyTables);
            final List<Out> outs = new ArrayList<>();
            for (Table t : policyTables) {
                final float[] policy = new float[MoveLabel.SIZE];
                for (int i = 0; i < policy.length; i++) {
                    policy[i] = ((i * 31 + t.hashCode()) & 0xFF) / 64f;
                }
                // 一緒に求める推論では、頼まれた数には数えない
                outs.add(new Out(withValue ? EngineTestUtil.MATERIAL_TENSO.runCompiledModel(t) : null, policy));
            }
            for (Table t : tables) {
                outs.add(new Out(runCompiledModel(t), null));
            }
            return outs;
        }
    }

    /** 上位の手と、駒を取る手、王手、勝ち負けが決まった手は残る。王手されている局面では絞らない */
    @Test
    public void dropByPolicyTest() {
        // 角道が開いていて、▲２二角成と▲３三角成 (駒を取る手) がある局面
        final Table table = EngineTestUtil.play("+7776FU", "-3334FU");
        final EngineExplorerPuct.Node x = new EngineExplorerPuct.Node(table, 0.5f);
        final List<EngineExplorerPuct.Node> list = new ArrayList<>();
        int captures = 0;
        for (TableInfo c : table.createChild()) {
            final EngineExplorerPuct.Node y = new EngineExplorerPuct.Node(c.table, 0.5f);
            y.policyBias = -list.size();
            if (EngineExplorerMinMax.isTactical(table, c.table)) {
                y.policyBias = -1000;  // Policy では一番下
                captures++;
            }
            list.add(y);
        }
        Assert.assertTrue(0 < captures);
        final int size = list.size();
        Assert.assertTrue("Policy を付けていない節では絞らない", EngineExplorerPuct.dropByPolicy(x, list).isEmpty());
        final EngineExplorerPuct.Node lost = list.stream().filter(y -> -1000 < y.policyBias).toList().getLast();
        lost.proof = -1;
        x.temperature = EngineExplorerPuct.POLICY_TEMPERATURE;
        final List<EngineExplorerPuct.Node> dropped = EngineExplorerPuct.dropByPolicy(x, list);
        Assert.assertEquals(EngineExplorerPuct.POLICY_MOVES + captures + 1, list.size());
        Assert.assertEquals(size, list.size() + dropped.size());
        Assert.assertTrue(list.contains(lost));
        for (EngineExplorerPuct.Node y : dropped) {
            Assert.assertFalse(EngineExplorerMinMax.isTactical(table, y.table));
            Assert.assertTrue(y.policyBias < list.get(EngineExplorerPuct.POLICY_MOVES - 1).policyBias);
        }
    }

    /** 王手されている局面では、受けの手を絞らない */
    @Test
    public void dropByPolicyInCheckTest() throws java.io.IOException {
        // 5 筋の飛車の王手。持ち駒が多く、合駒の手がたくさんある
        final String csa = String.join("\n", "V2.2",
                "P1-OU *  *  * -HI *  *  *  * ", "P2 *  *  *  *  *  *  *  *  * ", "P3 *  *  *  *  *  *  *  *  * ",
                "P4 *  *  *  *  *  *  *  *  * ", "P5 *  *  *  *  *  *  *  *  * ", "P6 *  *  *  *  *  *  *  *  * ",
                "P7 *  *  *  *  *  *  *  *  * ", "P8 *  *  *  *  *  *  *  *  * ", "P9 *  *  *  * +OU *  *  *  * ",
                "P+00FU00KY00KE00GI00KI00KA", "P-", "+", "");
        final List<com.github.tand0.shogio.util.DatabaseInfo> read = new ArrayList<>();
        com.github.tand0.shogio.util.TableDefine.runFile("check.csa", new java.io.ByteArrayInputStream(
                csa.getBytes(java.nio.charset.StandardCharsets.UTF_8)), read, false, 0);
        final Table check = read.getLast().table;
        Assert.assertTrue(EngineExplorerPuct.isInCheck(check));
        Assert.assertTrue(EngineExplorerPuct.POLICY_MOVES < check.createChild().size());
        final EngineExplorerPuct.Node x = new EngineExplorerPuct.Node(check, 0.5f);
        x.temperature = EngineExplorerPuct.POLICY_TEMPERATURE;
        final List<EngineExplorerPuct.Node> list = new ArrayList<>();
        for (TableInfo c : check.createChild()) {
            list.add(new EngineExplorerPuct.Node(c.table, 0.5f));
        }
        final int size = list.size();
        Assert.assertTrue(EngineExplorerPuct.dropByPolicy(x, list).isEmpty());
        Assert.assertEquals(size, list.size());
    }

    /** Policy を先に求めても、一緒に求めても、同じ木になる。先に求めると、勝率の推論が減る */
    @Test
    public void policyFirstTest() {
        final int[] values = policyFirst(false);
        Assert.assertTrue(values[0] + " < " + values[1], values[0] < values[1] * 0.8);
    }

    /** 勝率を後回しにするときも、Policy を先に求める推論 (端末) と、一緒に求める推論 (PC) で、同じ木になる */
    @Test
    public void lazyPolicyFirstTest() {
        final int[] values = policyFirst(true);
        Assert.assertTrue(0 < values[0]);
        Assert.assertTrue(0 < values[1]);
    }

    /** Policy と一緒に勝率も求まる推論 (端末) なら、読む局面の勝率をほとんど別に頼まない。選ぶ手は変わらない */
    @Test
    public void lazyValueWithPolicyTest() {
        final Table table = EngineTestUtil.randomPosition(5, 40);
        final FakeTenso apart = new FakeTenso(true, false);
        final FakeTenso together = new FakeTenso(true, true);
        Assert.assertEquals(think(apart, true, table, 3000), think(together, true, table, 3000));
        Assert.assertTrue(together.values + " < " + apart.values, together.values < apart.values / 4);
    }

    /** Policy を先に求める推論と、一緒に求める推論で読み、同じ木になることを確かめる
     * @param lazy true: 勝率を、読み進めた局面だけ推論する
     * @return 勝率を推論した局面数 (先に求める、一緒に求める)
     */
    private static int[] policyFirst(boolean lazy) {
        final Table table = EngineTestUtil.randomPosition(5, 40);
        final int[] values = new int[2];
        final int[] sizes = new int[2];
        final String[] moves = new String[2];
        for (int i = 0; i < 2; i++) {
            final FakeTenso tenso = new FakeTenso(i == 0);
            final EngineExplorerPuct engine = new EngineExplorerPuct(tenso, new java.util.HashSet<>());
            engine.useMateProver(false);
            engine.lazyValue(lazy);
            engine.maxTableFactory(3000);  // 時間ではなく、局面数で終わらせる
            moves[i] = EngineTestUtil.teString(EngineTestUtil.think(engine, EngineTestUtil.request(table, 40, true)));
            values[i] = tenso.values;
            sizes[i] = engine.getFactorySize();
        }
        Assert.assertEquals(sizes[1], sizes[0]);
        Assert.assertEquals(moves[1], moves[0]);
        return values;
    }

    /** 決めた局面数まで読む
     * @param tenso 推論
     * @param lazy true: 勝率を、読み進めた局面だけ推論する
     * @param table 局面
     * @param max 局面数の上限
     * @return 選んだ手
     */
    private static String think(TensoInterface tenso, boolean lazy, Table table, int max) {
        final EngineExplorerPuct engine = new EngineExplorerPuct(tenso, new java.util.HashSet<>());
        engine.useMateProver(false);
        engine.lazyValue(lazy);
        engine.maxTableFactory(max);
        return EngineTestUtil.teString(EngineTestUtil.think(engine, EngineTestUtil.request(table, 40, true)));
    }

    /** 勝率を後回しにすると、同じ大きさの木を読むのに要る勝率の推論が、大きく減る */
    @Test
    public void lazyValueTest() {
        final Table table = EngineTestUtil.randomPosition(5, 40);
        final FakeTenso all = new FakeTenso(true);
        think(all, false, table, 3000);
        final FakeTenso lazy = new FakeTenso(true);
        think(lazy, true, table, 3000);
        Assert.assertTrue(0 < lazy.values);
        Assert.assertTrue(lazy.values + " < " + all.values, lazy.values < all.values / 4);
    }

    /** 推論が多くの局面をまとめると速いときは、その数まで選んでから頼む。
     * 勝率を後回しにしないときは、展開する局面ごとに子を全部推論するので、増やさない */
    @Test
    public void leavesTest() {
        final Table table = EngineTestUtil.randomPosition(5, 40);
        for (boolean lazy : new boolean[]{true, false}) {
            final FakeTenso tenso = new FakeTenso(true, true);
            tenso.leaves = 64;
            think(tenso, lazy, table, 20000);
            Assert.assertEquals(lazy ? 64 : EngineExplorerPuct.LEAVES, tenso.maxPolicies);
        }
    }

    /** 手順が違っても同じ局面なら、Policy を推論し直さない。結果を残さない設定なら、推論し直す */
    @Test
    public void knownPolicyTest() {
        final Table table = EngineTestUtil.randomPosition(5, 40);
        final int[] again = new int[2];
        for (int i = 0; i < 2; i++) {
            final FakeTenso tenso = new FakeTenso(true, true);
            final EngineExplorerPuct engine = new EngineExplorerPuct(tenso, new java.util.HashSet<>());
            engine.useMateProver(false);
            engine.maxTableFactory(30000);
            if (i == 1) {
                engine.maxEvalCache(0);
            }
            final String move = EngineTestUtil.teString(
                    EngineTestUtil.think(engine, EngineTestUtil.request(table, 40, true)));
            Assert.assertFalse(move.isEmpty());
            again[i] = tenso.policies.size() - new java.util.HashSet<>(tenso.policies).size();
        }
        // 1 回に頼む 8 局面の中に同じ局面があるときだけは、推論し直しになる
        Assert.assertTrue(again[0] + " < " + again[1], again[0] * 5 < again[1]);
    }

    /** 推論に時間がかかり、どのスレッドから呼ばれたかを覚える推論 */
    private static final class SlowTenso implements PolicyTenso {
        /** 推論の結果を作るもの */
        private final FakeTenso fake = new FakeTenso(true, true);
        /** 推論を呼んだスレッドの名前 */
        private final java.util.Set<String> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
        /** この回数を超えたら失敗する */
        private int failAfter = Integer.MAX_VALUE;
        /** 呼ばれた回数 */
        private int calls = 0;

        @Override
        public boolean hasPolicy() {
            return true;
        }

        @Override
        public int leaves() {
            return 64;
        }

        @Override
        public Float runCompiledModel(Table table) {
            return EngineTestUtil.MATERIAL_TENSO.runCompiledModel(table);
        }

        @Override
        public synchronized List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables) {
            threads.add(Thread.currentThread().getName());
            if (failAfter < ++calls) {
                throw new IllegalStateException("test");
            }
            final long end = System.nanoTime() + 10_000_000L;
            while (System.nanoTime() < end) {
                Thread.onSpinWait();
            }
            return fake.runPolicyBatch(policyTables, tables);
        }
    }

    /** 対局の要求を作る
     * @param table 局面
     * @param millis 考える時間
     * @return 要求 */
    private static EngineRequest match(Table table, long millis) {
        final long end = System.currentTimeMillis() + millis;
        return new EngineRequest(EngineTestUtil.NOP_LISTENER, 1, List.of(new TableInfo(table)), false, end, end);
    }

    /** 探索が終わったら、途中の末端が残っていない (仮の負けと、展開待ちの印が全部戻っている)
     * @param x 調べる節
     * @return 調べた節の数 */
    private static int checkSettled(EngineExplorerPuct.Node x) {
        Assert.assertEquals(0, x.virtualLoss);
        Assert.assertFalse(x.pending);
        int count = 1;
        for (EngineExplorerPuct.Node y : (x.children == null) ? new EngineExplorerPuct.Node[0] : x.children) {
            count += checkSettled(y);
        }
        return count;
    }

    /** 推論の計算中に次を選んでも、時間を守り、選びかけの末端を残さない。続けて次の局面も読める */
    @Test(timeout = 30_000)
    public void asyncInferTest() {
        final Table table = EngineTestUtil.play("+7776FU", "-3334FU", "+8822UM");
        for (boolean async : new boolean[]{true, false}) {
            final SlowTenso tenso = new SlowTenso();
            final EngineExplorerPuct engine = new EngineExplorerPuct(tenso, new java.util.HashSet<>());
            engine.useMateProver(false);
            engine.asyncInfer(async);
            for (int i = 0; i < 2; i++) {
                final long start = System.currentTimeMillis();
                final String move = EngineTestUtil.teString(EngineTestUtil.think(engine, match(table, 1000)));
                Assert.assertTrue("時間を守る", System.currentTimeMillis() - start < 1500);
                Assert.assertTrue(move, move.contains("22"));
                Assert.assertTrue(100 < checkSettled(engine.root()));
            }
            Assert.assertEquals(async, tenso.threads.stream().anyMatch(x -> x.endsWith("_infer")));
            engine.onQuit();
        }
    }

    /** 別のスレッドの推論が失敗したら、今まで通りエンジンの失敗になり、その後はまた読める */
    @Test(timeout = 30_000)
    public void asyncInferFailureTest() {
        final Table table = EngineTestUtil.play("+7776FU", "-3334FU", "+8822UM");
        final SlowTenso tenso = new SlowTenso();
        tenso.failAfter = 6;
        final EngineExplorerPuct engine = new EngineExplorerPuct(tenso, new java.util.HashSet<>());
        engine.useMateProver(false);
        final IllegalStateException e = Assert.assertThrows(IllegalStateException.class,
                () -> EngineTestUtil.think(engine, match(table, 1000)));
        Assert.assertEquals("test", e.getMessage());
        engine.onFailure(e);
        tenso.failAfter = Integer.MAX_VALUE;
        final String move = EngineTestUtil.teString(EngineTestUtil.think(engine, match(table, 1000)));
        Assert.assertTrue(move, move.contains("22"));
        checkSettled(engine.root());
        engine.onQuit();
    }

    /** 勝率を後回しにしても、取られた駒は取り返す */
    @Test
    public void lazyValueMoveTest() {
        // ▲７六歩 △３四歩 ▲２二角成 の後は、角を取り返す
        final Table table = EngineTestUtil.play("+7776FU", "-3334FU", "+8822UM");
        final String move = think(new FakeTenso(true), true, table, 20000);
        Assert.assertTrue(move, move.contains("22"));
    }

    /** Policy が使えない推論では、後回しにしない (今までと同じ手を選び、同じ数を推論する) */
    @Test
    public void lazyWithoutPolicyTest() {
        final Table table = EngineTestUtil.randomPosition(5, 40);
        final int[] values = new int[2];
        final String[] moves = new String[2];
        for (int i = 0; i < 2; i++) {
            final int at = i;
            final TensoInterface tenso = t -> {
                values[at]++;
                return EngineTestUtil.MATERIAL_TENSO.runCompiledModel(t);
            };
            moves[i] = think(tenso, i == 0, table, 3000);
        }
        Assert.assertEquals(values[1], values[0]);
        Assert.assertEquals(moves[1], moves[0]);
    }

    /** Policy の推論に失敗した節では、子の勝率を推論する */
    @Test
    public void lazyPolicyFailureTest() {
        final Table table = EngineTestUtil.play("+7776FU", "-3334FU", "+8822UM");
        final int[] values = {0};
        final PolicyTenso tenso = new PolicyTenso() {
            @Override
            public boolean hasPolicy() {
                return true;
            }

            @Override
            public Float runCompiledModel(Table t) {
                values[0]++;
                return EngineTestUtil.MATERIAL_TENSO.runCompiledModel(t);
            }

            @Override
            public List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables) {
                final List<Out> outs = new ArrayList<>();
                policyTables.forEach(t -> outs.add(new Out(null, null)));
                tables.forEach(t -> outs.add(new Out(runCompiledModel(t), null)));
                return outs;
            }
        };
        final String move = think(tenso, true, table, 5000);
        Assert.assertTrue(move, move.contains("22"));
        Assert.assertTrue("子も推論する: " + values[0], 1000 < values[0]);
    }

    /** Policy の無い推論では、足し分は 0 で、温度は今までと同じ */
    @Test
    public void noPolicyTest() {
        final EngineExplorerPuct.Node x = new EngineExplorerPuct.Node(new Table(null, 0), 0.5f);
        Assert.assertEquals(0.0, x.policyBias, 0.0);
        Assert.assertEquals(EngineExplorerPuct.PRIOR_TEMPERATURE, x.temperature, 0.0);
        Assert.assertNull(new PolicyTenso.Out(0.5f, null).policy());
    }
}
