package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** createChild(creator, true) (王手を掛け得ない手を省く) のテスト */
public class CreateChildOnlyCheckTest {

    /** 子局面で、指した側が相手の玉に王手を掛けているか (EnginePnDnImpl.findTable と同じ判定)
     * @param x 指した後の局面
     * @return 王手なら true
     */
    private static boolean isCheck(Table x) {
        return new AllBitboard(x).isKingAttacked(x.getSide());
    }

    /** 王手の局面だけを残す creator (勝ちの局面は元の局面がそのまま来るので残す)
     * @param parent 元の局面
     * @return creator
     */
    private static kotlin.jvm.functions.Function1<Table, AbstractTable> checkOnly(Table parent) {
        return (x) -> (parent.equals(x) || isCheck(x)) ? new AbstractTable(x.clone()) : null;
    }

    /** 省いても、王手になる手は全部同じ順番で残る (乱数で作った局面と、王手を掛けられている局面) */
    @Test
    public void sameAsFilterTest() {
        final List<Table> tables = new ArrayList<>(RegressionHelper.randomTables(40, 120));
        int checks = 0;
        int skipped = 0;
        for (Table t : tables) {
            final List<AbstractTable> all = t.createChild(checkOnly(t), false);
            final List<AbstractTable> only = t.createChild(checkOnly(t), true);
            Assert.assertEquals(all.size(), only.size());
            for (int i = 0; i < all.size(); i++) {
                Assert.assertEquals(all.get(i).table, only.get(i).table);
            }
            checks += all.size();
            // 王手にならない手は省かれ、creator に渡らない
            final int[] called = new int[2];
            t.createChild((x) -> { called[0]++; return null; }, false);
            t.createChild((x) -> { called[1]++; return null; }, true);
            Assert.assertTrue(called[1] <= called[0]);
            skipped += called[0] - called[1];
        }
        Assert.assertTrue("王手の手があること", 0 < checks);
        Assert.assertTrue("省いた手があること", 0 < skipped);
    }

    /** 開き王手と、成ると王手になる手も残る */
    @Test
    public void discoveredAndPromoteTest() {
        // 先手: 1九香、1五銀 (香の前をふさぐ)。後手: 1一玉。銀が動くと香の開き王手
        final Table t = new Table(null, 0);
        for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
            t.setKoma(TableDefine.pNull, pos);
        }
        for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
            t.setTegoma(koma, 0, 0);
            t.setTegoma(koma, 1, 0);
        }
        t.setKoma(Table.addSideKoma(TableDefine.pK, 1), 0);           // 1一 後手玉
        t.setKoma(Table.addSideKoma(TableDefine.pL, 0), 8 * 9);       // 1九 香
        t.setKoma(Table.addSideKoma(TableDefine.pS, 0), 4 * 9);       // 1五 銀
        t.setKoma(Table.addSideKoma(TableDefine.pK, 0), 8 * 9 + 8);   // 9九 先手玉
        t.setKoma(Table.addSideKoma(TableDefine.pP, 0), 3 * 9 + 2);   // 3四 歩 (成ると王手にならない位置)
        t.endForCSAProtocol();
        t.setSide(0);
        final List<AbstractTable> all = t.createChild(checkOnly(t), false);
        final List<AbstractTable> only = t.createChild(checkOnly(t), true);
        Assert.assertEquals(all.size(), only.size());
        Assert.assertTrue("銀を動かす開き王手があること", 0 < all.size());
        for (int i = 0; i < all.size(); i++) {
            Assert.assertEquals(all.get(i).table, only.get(i).table);
        }
    }
}
