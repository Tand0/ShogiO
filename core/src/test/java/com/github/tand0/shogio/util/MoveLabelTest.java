package com.github.tand0.shogio.util;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

/** MoveLabel (指し手の番号付け) のテスト */
public class MoveLabelTest {

    /** 乱数の対局の局面 (成った駒、持ち駒、後手番、王手の局面も入る) */
    private static final List<Table> TABLES = RegressionHelper.randomTables(60, 200);

    /** 指し手を左右反転・上下反転する
     * @param te 指し手
     * @param h true: 左右反転
     * @param v true: 上下反転 (先手と後手も入れ替える)
     * @return 反転した指し手
     */
    private static int flip(int te, boolean h, boolean v) {
        final boolean beat = Table.changeTeToOldY(te) == TableDefine.BEAT;
        final int oldX = Table.changeTeToOldX(te);
        final int oldY = Table.changeTeToOldY(te);
        final int newX = Table.changeTeToNewX(te);
        final int newY = Table.changeTeToNewY(te);
        byte koma = Table.changeTeToKoma(te);
        if (v) {
            koma = Table.addSideKoma(koma, 1 - Table.isSideKoma(koma));
        }
        return Table.changeTeToInt(koma, (h && !beat) ? 8 - oldX : oldX, (v && !beat) ? 8 - oldY : oldY,
                h ? 8 - newX : newX, v ? 8 - newY : newY);
    }

    /** 全部の合法手が別々の番号になり、番号から元の手に戻せる */
    @Test
    public void roundTripTest() {
        final Set<Integer> kinds = new HashSet<>();
        long moves = 0;
        for (Table t : TABLES) {
            final MoveLabel label = new MoveLabel(t);
            final Set<Integer> used = new HashSet<>();
            for (AbstractTable c : t.createChild()) {
                final int te = t.getNewTe(c.table);
                if (te == TableDefine.WIN) {
                    assertEquals(-1, label.toIndex(te));
                    continue;
                }
                final int index = label.toIndex(te);
                assertTrue(Table.changeTeIntToString(te), (0 <= index) && (index < MoveLabel.SIZE));
                assertTrue("番号が重なった " + Table.changeTeIntToString(te), used.add(index));
                assertEquals(Table.changeTeIntToString(te), te, label.toTe(index));
                kinds.add(index % MoveLabel.KINDS);
                moves++;
            }
        }
        assertEquals("全部の動き方を確かめた", MoveLabel.KINDS, kinds.size());
        assertTrue(100_000 < moves);
    }

    /** 左右反転や、先手と後手を入れ替えた局面でも、同じ手は同じ番号になる */
    @Test
    public void flipTest() {
        for (Table t : TABLES) {
            final Table fv = (t.getSide() == 0) ? t : t.flippingVertical();
            if (fv.equals(fv.flippingHorizontal())) {
                continue;  // 左右対称の局面は、どちらの向きか決まらない
            }
            final MoveLabel base = new MoveLabel(t);
            final MoveLabel h = new MoveLabel(t.flippingHorizontal());
            final MoveLabel v = new MoveLabel(t.flippingVertical());
            final MoveLabel hv = new MoveLabel(t.flippingVertical().flippingHorizontal());
            for (AbstractTable c : t.createChild()) {
                final int te = t.getNewTe(c.table);
                if (te == TableDefine.WIN) {
                    continue;
                }
                final int index = base.toIndex(te);
                assertEquals(index, h.toIndex(flip(te, true, false)));
                assertEquals(index, v.toIndex(flip(te, false, true)));
                assertEquals(index, hv.toIndex(flip(te, true, true)));
            }
        }
    }

    /** 番号の向きが、モデルの入力の向きと同じ (入力から戻した局面でその番号の手を指すと、同じ結果になる) */
    @Test
    public void inputDirectionTest() {
        final InputGen gen = new InputGen();
        for (int i = 0; i < TABLES.size(); i += 7) {
            final Table t = TABLES.get(i);
            gen.updateTable(t);
            final Table input = gen.get3DToTable();  // 必ず先手番
            for (AbstractTable c : t.createChild()) {
                final int te = t.getNewTe(c.table);
                if (te == TableDefine.WIN) {
                    continue;
                }
                // モデルから見た盤で、番号のマスと動き方をそのまま読む
                final int index = new MoveLabel(t).toIndex(te);
                final int x = index / MoveLabel.KINDS / 9;
                final int y = index / MoveLabel.KINDS % 9;
                Table after = c.table;
                if (t.getSide() != 0) {
                    after = after.flippingVertical();
                }
                final Table fv = (t.getSide() == 0) ? t : t.flippingVertical();
                if (!fv.equals(input)) {
                    assertEquals(input, fv.flippingHorizontal());
                    after = after.flippingHorizontal();
                }
                assertEquals("移動先に自分の駒がある", 0, Table.isSideKoma(after.getKoma(x + y * 9)));
                assertNotEquals(TableDefine.pNull, after.getKoma(x + y * 9));
                assertNotEquals(input.getKoma(x + y * 9), after.getKoma(x + y * 9));
            }
        }
    }

    /** 投了と宣言は番号にできない。駒の無い動きは LOS になる */
    @Test
    public void invalidTest() {
        final MoveLabel label = new MoveLabel(new Table(null, 0));
        assertEquals(-1, label.toIndex(TableDefine.LOS));
        assertEquals(-1, label.toIndex(TableDefine.WIN));
        int legal = 0;
        for (int i = 0; i < MoveLabel.SIZE; i++) {
            final int te = label.toTe(i);
            if (te != TableDefine.LOS) {
                assertEquals(i, label.toIndex(te));
                legal++;
            }
        }
        assertTrue(30 <= legal);  // 平手の合法手は 30 手 (動けない駒の動きも含むので、それ以上になる)
    }
}
