package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** EngineDbMove (合法手それぞれの定跡の評価) のテスト */
public class EngineDbMoveTest {

    /** 初期局面の子局面の一部だけを DB に入れて、表示用リストを作る
     * @param values 子局面の番号 → DB の値
     * @return 表示用リスト
     */
    private static List<? extends AbstractTable> display(Map<Integer, long[]> values) {
        final Table root = new Table(null, 0);
        final List<AbstractTable> children = root.createChild();
        final Map<String, long[]> db = new HashMap<>();
        values.forEach((i, v) ->
                db.put(Arrays.toString(new TableKey(children.get(i).table).getKey()), v));
        final EngineDbMove engine = new EngineDbMove(key -> db.get(Arrays.toString(key)));
        engine.createNow(new EngineRequest(
                x -> { }, 1, List.of(new AbstractTable(root)), true, Long.MAX_VALUE));
        assertNull(engine.getNow().newTable());  // 指し手は作らない
        return engine.getNow().displayList();
    }

    /** 評価値は、最後に調べた手ではなく、手番の側にとって一番良い手の勝率 (先手から見た値) にする */
    @Test
    public void bestEvalTest() {
        final Table sente = new Table(null, 0);
        final Table gote = sente.createChild().getFirst().table;
        for (Table root : List.of(sente, gote)) {
            final List<AbstractTable> children = root.createChild();
            final Map<String, long[]> db = new HashMap<>();
            final long[][] values = {{200, 200}, {300, 100}, {100, 300}, {210, 190}};
            for (int i = 0; i < values.length; i++) {
                db.put(Arrays.toString(new TableKey(children.get(i).table).getKey()), values[i]);
            }
            final EngineDbMove engine = new EngineDbMove(key -> db.get(Arrays.toString(key)));
            engine.createNow(new EngineRequest(
                    x -> { }, -1, List.of(new AbstractTable(root)), true, Long.MAX_VALUE));
            final boolean first = root.getSide() == 0;
            final DatabaseTable top = (DatabaseTable) engine.getNow().displayList().get(1);
            assertEquals(children.get(first ? 1 : 2).table, top.table);
            assertEquals(DatabaseTable.getWinLosToRate(top.win, top.los), engine.getNow().eval(), 0f);
            assertEquals(first, 0.5f < engine.getNow().eval());
        }
    }

    /** 定跡に無い手があっても、定跡にある手だけを、手番側に良い順に並べる */
    @Test
    public void partOfMovesTest() {
        final Table root = new Table(null, 0);
        final List<AbstractTable> children = root.createChild();
        final List<? extends AbstractTable> list =
                display(Map.of(0, new long[]{100, 300}, 3, new long[]{300, 100}));
        assertEquals(3, list.size());
        assertEquals(root, list.get(0).table);  // 先頭は今の局面
        assertEquals(children.get(3).table, list.get(1).table);
        assertEquals(children.get(0).table, list.get(2).table);
    }
}
