package com.github.tand0.shogio;

import static org.junit.Assert.assertEquals;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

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
