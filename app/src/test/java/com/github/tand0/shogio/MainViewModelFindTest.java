package com.github.tand0.shogio;

import static org.junit.Assert.assertEquals;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** グラフの位置を、評価の一覧で選んだ局面に合わせる処理のテスト */
public class MainViewModelFindTest {

    /** 平手の局面と、その次の局面のリスト */
    private static List<AbstractTable> list() {
        final Table init = new Table(null, 0);
        final List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(init));
        for (AbstractTable child : init.createChild()) {
            // 評価値は全部同じにする (MinMaxEvalTable.equals() は評価値が同じでも true になるので、局面で探すことを確かめる)
            list.add(new MinMaxEvalTable(child.table.clone(), 0.5f, 0));
        }
        return list;
    }

    /** どの行も、その局面の位置が見つかる。位置がずれていても局面で探す */
    @Test
    public void findTest() {
        final List<AbstractTable> list = list();
        for (int i = 0; i < list.size(); i++) {
            final Table table = list.get(i).table;
            assertEquals(i, MainViewModel.findTable(list, table, i));
            assertEquals(i, MainViewModel.findTable(list, table, (i + 1) % list.size()));
            assertEquals(i, MainViewModel.findTable(list, table, -1));
            assertEquals(i, MainViewModel.findTable(list, table, list.size()));
        }
    }

    /** 同じ局面が 2 回出るときは、選んだ行を優先する */
    @Test
    public void samePositionTest() {
        final List<AbstractTable> list = list();
        list.add(new AbstractTable(new Table(null, 0)));
        final int last = list.size() - 1;
        assertEquals(last, MainViewModel.findTable(list, list.getLast().table, last));
        assertEquals(0, MainViewModel.findTable(list, list.getLast().table, 0));
    }

    /** 盤の局面が棋譜の何手目か。同じ局面が 2 回出るときは、1 つ前の局面で見分ける。棋譜に無ければ -1 */
    @Test
    public void findTurnTest() {
        final Table a = new Table(null, 0);
        final Table b = a.createChild().getFirst().table;
        final Table c = b.createChild().getFirst().table;
        final List<AbstractTable> kifu = Stream.of(a, b, c, a, b).map(AbstractTable::new).toList();
        assertEquals(1, MainViewModel.findTurn(kifu, new OldNewTable(null, a)));
        assertEquals(2, MainViewModel.findTurn(kifu, new OldNewTable(a, b)));
        assertEquals(3, MainViewModel.findTurn(kifu, new OldNewTable(b, c)));
        assertEquals(4, MainViewModel.findTurn(kifu, new OldNewTable(c, a)));
        assertEquals(-1, MainViewModel.findTurn(kifu, new OldNewTable(c, c.createChild().getFirst().table)));
        assertEquals(-1, MainViewModel.findTurn(null, new OldNewTable(null, a)));
        assertEquals(-1, MainViewModel.findTurn(kifu, null));
    }

    /** 一覧に無い局面と、一覧が無いときは -1 */
    @Test
    public void notFoundTest() {
        final List<AbstractTable> list = list();
        final Table second = list.get(1).table.createChild().getFirst().table;
        assertEquals(-1, MainViewModel.findTable(list, second, 0));
        assertEquals(-1, MainViewModel.findTable(null, second, 0));
        assertEquals(-1, MainViewModel.findTable(List.of(), second, 0));
    }
}
