package com.github.tand0.shogio.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Random;

/**
 * 合法手生成 (Table.createChild) の回帰テスト。
 * 期待値は perft 値 (香の不成の許可と、打ち歩詰め判定の修正の後に採取し直した)。
 */
public class TableMoveGenerationTest {

    /**
     * perft: depth 手先までの末端局面数と、末端局面ハッシュの合計
     * @return [0]=節点数, [1]=ハッシュ合計
     */
    static long[] perft(Table t, int depth) {
        long[] r = new long[2];
        for (AbstractTable a : t.createChild()) {
            if ((depth <= 1) || a.table.equals(t)) {
                r[0]++;
                r[1] += a.table.hashCode();
            } else {
                long[] s = perft(a.table, depth - 1);
                r[0] += s[0];
                r[1] += s[1];
            }
        }
        return r;
    }

    static Table randomPosition(long seed, int moves) {
        Random rand = new Random(seed);
        Table t = new Table(null, 0);
        for (int i = 0; i < moves; i++) {
            List<AbstractTable> c = t.createChild();
            if (c.size() <= 1) {
                break;
            }
            Table next = c.get(rand.nextInt(c.size())).table;
            if (next.equals(t)) {
                break;
            }
            t = next;
        }
        return t;
    }

    @Test
    public void testPerftInit() {
        Table init = new Table(null, 0);
        assertEquals(30, perft(init, 1)[0]);
        assertEquals(900, perft(init, 2)[0]);
        long[] p = perft(init, 3);
        assertEquals(25440, p[0]);
        assertEquals(-563883179142L, p[1]);
    }

    /** {シード, 節点数, ハッシュ合計}。局面は randomPosition(seed, 10 + seed * 4) */
    private static final long[][] PERFT2 = {
            {1L, 500L, -8973499308L},
            {2L, 839L, -15392732567L},
            {3L, 833L, -23704731195L},
            {4L, 783L, 28406851145L},
            {5L, 884L, -28957580219L},
            {6L, 899L, -43511477956L},
            {7L, 1116L, -67100221406L},
            {8L, 761L, -9557885701L},
            {9L, 868L, -48212000319L},
            {10L, 954L, 135685928375L},
            {11L, 1335L, -52337218722L},
            {12L, 1340L, 11912884270L},
            {13L, 1057L, -31929361742L},
            {14L, 1166L, 15339961797L},
            {15L, 2289L, -61488108532L},
            {16L, 985L, 34951760527L},
            {17L, 2237L, 149823232615L},
            {18L, 841L, -30549587387L},
            {19L, 2377L, 104179239397L},
            {20L, 2060L, 38666029193L},
            {21L, 1801L, -6015791194L},
            {22L, 1900L, -15250657979L},
            {23L, 1284L, 110234022187L},
            {24L, 1414L, -20691381794L},
            {25L, 35L, 3061559429L},
            {26L, 3276L, 82610095845L},
            {27L, 2271L, 9760251891L},
            {28L, 2853L, -1747673333L},
            {29L, 174L, 5322723948L},
            {30L, 2162L, -40853390136L},
            {31L, 1384L, 32191296219L},
            {32L, 50L, 18211975908L},
            {33L, 3201L, 20491308073L},
            {34L, 2578L, -41470937986L},
            {35L, 5417L, 164888440461L},
            {36L, 2779L, -48485792171L},
            {37L, 39L, 4968141798L},
            {38L, 2101L, 2436965766L},
            {39L, 104L, 5939863461L},
            {40L, 2016L, -11674301347L},
    };

    @Test
    public void testPerftRandom() {
        for (long[] exp : PERFT2) {
            long seed = exp[0];
            long[] p = perft(randomPosition(seed, (int) (10 + seed * 4)), 2);
            assertEquals("seed=" + seed, exp[1], p[0]);
            assertEquals("seed=" + seed, exp[2], p[1]);
        }
    }

    /** 生成された子局面で、指した側の玉に王手が掛かっていないこと (全利き計算で確認) */
    @Test
    public void testNoSelfCheck() {
        for (long seed = 1; seed <= 200; seed++) {
            Table t = randomPosition(seed, (int) (seed % 150));
            int side = t.getSide();
            for (AbstractTable c : t.createChild()) {
                if (c.table.equals(t)) {
                    continue; // 勝ち宣言
                }
                assertFalse("seed=" + seed + "\n" + c.table,
                        c.table.checkSelfMate(side, new AllBitboard(c.table)));
            }
        }
    }

    /**
     * isDiscoveredCheck() が全利き計算 (checkSelfMate) と一致すること。
     * 王手の掛かっていない局面から、玉以外の自コマを1枚取り除いて比較する。
     */
    @Test
    public void testDiscoveredCheckEquivalence() {
        int compared = 0;
        int discovered = 0;
        for (long seed = 1; seed <= 300; seed++) {
            Table t = randomPosition(seed, (int) (seed % 160));
            for (int side = 0; side <= 1; side++) {
                if (t.checkSelfMate(side, new AllBitboard(t))) {
                    continue; // 前提: 王手が掛かっていない
                }
                for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
                    byte koma = t.getKoma(pos);
                    if ((koma == TableDefine.pNull) || (Table.isSideKoma(koma) != side)
                            || (Table.getKomaOnly(koma) == TableDefine.pK)) {
                        continue;
                    }
                    Table work = t.clone();
                    work.setKoma(TableDefine.pNull, pos);
                    boolean expected = work.checkSelfMate(side, new AllBitboard(work));
                    boolean actual = work.isDiscoveredCheck(
                            side, pos % TableDefine.B_MAX, pos / TableDefine.B_MAX);
                    assertEquals("seed=" + seed + " side=" + side + " pos=" + pos + "\n" + t,
                            expected, actual);
                    compared++;
                    if (expected) {
                        discovered++;
                    }
                }
            }
        }
        // 比較が十分に行われ、空き王手のケースも含まれていること
        assertFalse(compared < 1000);
        assertFalse("空き王手のケースが含まれていない", discovered < 10);
    }

    /** 打ち歩詰めになる歩打ちは生成しない */
    @Test
    public void testNoFuMateDrop() {
        // 後手玉 1一, 後手桂 2一, 後手香 2二 (玉の逃げ道なし), 先手香 1三 (1二に利く), 先手玉 5九, 先手の持ち駒 歩
        Table t = new Table("sfen 7nk/7l1/8L/9/9/9/9/9/4K4 b P 1");
        for (AbstractTable c : t.createChild()) {
            String te = Table.changeTeIntToString(t.getNewTe(c.table));
            assertFalse("打ち歩詰め " + te, "+0012FU".equals(te));
        }
        // 玉の頭に打っても詰みでなければ打てる (香を外して 1二 の歩を玉で取れるようにする)
        Table t2 = new Table("sfen 7nk/7l1/9/9/9/9/9/9/4K4 b P 1");
        boolean found = false;
        for (AbstractTable c : t2.createChild()) {
            found |= "+0012FU".equals(Table.changeTeIntToString(t2.getNewTe(c.table)));
        }
        assertTrue("打ち歩詰めでない歩打ちが生成されない", found);
    }

    /** 合法手が複数ある場合に、指す前と同じ局面 (勝ち宣言) が混ざらない */
    @Test
    public void testNoSameTableChild() {
        for (long seed = 1; seed <= 300; seed++) {
            Table t = randomPosition(seed, (int) (seed % 150));
            List<AbstractTable> children = t.createChild();
            if (children.size() <= 1) {
                continue;
            }
            for (AbstractTable c : children) {
                assertFalse("seed=" + seed + "\n" + t, c.table.equals(t));
            }
        }
    }
}
