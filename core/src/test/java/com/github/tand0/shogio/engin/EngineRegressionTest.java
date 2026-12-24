package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;

import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.HashSet;

/**
 * 高速化の回帰テスト。
 * 期待値は高速化前のコードで採取したもの。探索結果 (指し手・評価値・表示件数) が
 * 変わっていないことを確認する。
 * ただし EngineExplorerMinMax の期待値 (MINMAX_EXPECTED, MINMAX_RANDOM_EXPECTED) は、置換表を入れた後のコードで
 * 採取し直したもの (前の最善手を先に読むので、maxSon で絞る手が変わり、結果も変わる)。
 */
public class EngineRegressionTest {

    /** {ディレクトリ, ファイル, 期待する指し手, 期待する評価値, 表示件数 (詰みのときは、元の局面と詰みの手の 2 件)} */
    private static final Object[][] PNDN_EXPECTED = {
            {"mate", "001詰み_歩ひも.csa", "%TORYO", 0.5f, 0},
            {"mate", "002詰み.csa", "%TORYO", 0.5f, 0},
            {"mate", "003詰み_空き王手.csa", "%TORYO", 0.5f, 0},
            {"mate", "004詰み.csa", "%TORYO", 0.5f, 0},
            {"mate", "005詰み_桂角.csa", "%TORYO", 0.5f, 0},
            {"mate", "006詰み_桂角.csa", "%TORYO", 0.5f, 0},
            {"mate", "007詰み_飛空.csa", "%TORYO", 0.5f, 0},
            {"mate", "008詰み_飛空.csa", "%TORYO", 0.5f, 0},
            {"mate_engine", "0手詰め先手+.csa", "%KACHI", 1.0f, 2},
            {"mate_engine", "0手詰め先手-.csa", "%TORYO", 0.5f, 0},
            {"mate_engine", "0手詰め後手+.csa", "%TORYO", 0.5f, 0},
            {"mate_engine", "0手詰め後手-.csa", "%KACHI", 0.0f, 2},
            {"mate_engine", "27点法先手勝ち.csa", "%TORYO", 0.5f, 0},
            {"mate_engine", "27点法後手勝ち.csa", "%KACHI", 0.0f, 2},
            {"mate_engine", "test_01_tume.csa", "+0012KI", 1.0f, 2},
            {"mate_engine", "test_02_tume.csa", "+2312KI", 1.0f, 2},
            {"mate_engine", "test_03_tume.csa", "+2312KI", 1.0f, 2},
            // -7788UM は詰まない (同玉で取れる)。EnginePnDnImpl が調べ途中の受けを集計から落として
            // 詰みと誤判定していた不具合の修正で、正しい 3 手詰め (-0098GI) を返すようになった
            {"mate_engine", "test_04_tume.csa", "-0098GI", 0.0f, 2},
            {"mate_engine", "test_05_tume.csa", "+0012GI", 1.0f, 2},
            {"mate_engine", "test_06_tume.csa", "-0098GI", 0.0f, 2},
            // +3122UM は 21 手以内に詰まない (総当たりで確認)。EnginePnDnImpl が調べ途中の受けを集計から
            // 落として詰みと誤判定していた不具合の修正で、11 手詰めの +3113UM を返すようになった
            {"mate_engine", "test_07_tume.csa", "+3113UM", 1.0f, 2},
            {"mate_engine", "test_08_tume_両王手.csa", "%TORYO", 0.5f, 0},
            {"mate_engine", "test_09_tume_移動NG.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "101不詰み_ひもなし.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "102不詰み.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "103不詰み_王移動.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "104不詰み.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "105不詰み_周囲取り.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "106不詰み.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "107不詰み_周囲取り.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "108不詰み.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "109不詰み_桂馬.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "110不詰み_桂馬.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "111不詰み_両王手.csa", "%TORYO", 0.5f, 0},
            {"mate_not", "112不詰み_竜で防ぐ.csa", "%TORYO", 0.5f, 0},
    };

    @Test
    public void pnDnAssetsTest() throws Exception {
        for (Object[] exp : PNDN_EXPECTED) {
            Table t = EngineTestUtil.loadCsa((String) exp[0], (String) exp[1]);
            EngineResponse res = EngineTestUtil.think(new EnginePnDn(), EngineTestUtil.request(t, -1, true));
            String msg = exp[0] + "/" + exp[1];
            assertEquals(msg, exp[2], EngineTestUtil.teString(res));
            assertEquals(msg, (float) exp[3], res.eval(), 0f);
            assertEquals(msg, (int) exp[4], res.displayList().size());
        }
    }

    @Test
    public void pnDnRandomTest() {
        // ランダム局面のハッシュも固定しておく (合法手生成が変わったら検出する)
        int[] hash = {1120836776, 939181213, -1603049219, 888366820, -114360420, -796603713};
        for (int seed = 1; seed <= hash.length; seed++) {
            Table t = EngineTestUtil.randomPosition(seed, 80);
            assertEquals("seed=" + seed, hash[seed - 1], t.hashCode());
            EngineResponse res = EngineTestUtil.think(new EnginePnDn(), EngineTestUtil.request(t, -1, true));
            assertEquals("%TORYO", EngineTestUtil.teString(res));
        }
    }

    /** {指し手列, 期待する指し手, 期待する評価値, 表示件数 (同じ手は 1 つに数える)} */
    private static final Object[][] MINMAX_EXPECTED = {
            {new String[]{}, "+2726FU", 0.063309684f, 7},
            {new String[]{"+7776FU"}, "-3334FU", 0.7676051f, 5},
            {new String[]{"+7776FU", "-3334FU"}, "+2848HI", 0.31377128f, 8},
            {new String[]{"+7776FU", "-3334FU", "+2726FU", "-8384FU"}, "+8822UM", 0.33839932f, 6},
    };

    @Test
    public void minMaxTest() {
        for (Object[] exp : MINMAX_EXPECTED) {
            String[] seq = (String[]) exp[0];
            EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>());
            e.maxTableFactory(1000000);
            e.maxLevel(4);
            e.maxSon(8);
            e.maxNoChange(1000);
            EngineResponse res = EngineTestUtil.think(e, EngineTestUtil.request(EngineTestUtil.play(seq), seq.length, true));
            String msg = String.join(",", seq);
            assertEquals(msg, exp[1], EngineTestUtil.teString(res));
            assertEquals(msg, (float) exp[2], res.eval(), 0f);
            assertEquals(msg, (int) exp[3], res.displayList().size());
        }
    }

    /** {シード, 期待する指し手, 期待する評価値, 表示件数 (同じ手は 1 つに数える)} */
    private static final Object[][] MINMAX_RANDOM_EXPECTED = {
            {1, "+3433TO", 0.73330283f, 5},
            {2, "+9796FU", 0.63042647f, 10},
            {3, "+6564FU", 0.8564431f, 9},
            {4, "+8786FU", 0.7593347f, 10},
    };

    @Test
    public void minMaxRandomTest() {
        for (Object[] exp : MINMAX_RANDOM_EXPECTED) {
            int seed = (int) exp[0];
            EngineExplorerMinMax e = new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>());
            e.maxTableFactory(1000000);
            e.maxLevel(5);
            e.maxSon(6);
            e.maxNoChange(1000);
            EngineResponse res = EngineTestUtil.think(e,
                    EngineTestUtil.request(EngineTestUtil.randomPosition(seed, 40), 40, true));
            String msg = "seed=" + seed;
            assertEquals(msg, exp[1], EngineTestUtil.teString(res));
            assertEquals(msg, (float) exp[2], res.eval(), 0f);
            assertEquals(msg, (int) exp[3], res.displayList().size());
        }
    }
}
