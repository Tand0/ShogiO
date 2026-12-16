package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** EngineDatabase (定跡の DB から手を選ぶ) のテスト */
public class EngineDatabaseTest {

    /** 勝ち数と負け数から、DB に入る値を作る (先手から見た値)
     * @param senteWin 先手の勝ち数
     * @param goteWin 後手の勝ち数
     * @return {win, los}
     */
    private static long[] value(long senteWin, long goteWin) {
        return new long[]{
                TableDefine.ONE_WIN * senteWin + TableDefine.ONE_LOS * goteWin,
                TableDefine.ONE_LOS * senteWin + TableDefine.ONE_WIN * goteWin};
    }

    /** winCount() は DB の値から勝ち数を取り出す */
    @Test
    public void winCountTest() {
        final long[] v = value(3, 50);
        assertEquals(3.0, EngineDatabase.winCount(v[0], v[1]), 1e-9);  // 先手の勝ち数
        assertEquals(50.0, EngineDatabase.winCount(v[1], v[0]), 1e-9); // 後手の勝ち数
        assertEquals(0.0, EngineDatabase.winCount(0, 0), 1e-9);
        // 値を少し下げた局面などで負になる場合は 0
        assertEquals(0.0, EngineDatabase.winCount(1, 10), 1e-9);
    }

    /** 初期局面の子局面に DB の値を入れて、EngineDatabase に選ばせる
     * @param values 子局面の番号 → DB の値
     * @return 選ばれた手の局面 (選ばれなければ null)
     */
    private static Table choose(Map<Integer, long[]> values) {
        final Table root = new Table(null, 0);
        final List<AbstractTable> children = root.createChild();
        final Map<String, long[]> db = new HashMap<>();
        for (Map.Entry<Integer, long[]> e : values.entrySet()) {
            db.put(java.util.Arrays.toString(new TableKey(children.get(e.getKey()).table).getKey()), e.getValue());
        }
        final MainDatabase base = key -> db.get(java.util.Arrays.toString(key));
        final EngineDatabase engine = new EngineDatabase(base, new HashSet<>());
        final List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(root));
        final EngineRequest r = new EngineRequest(x -> { }, 1, list, false, Long.MAX_VALUE);
        engine.createNow(r);
        return engine.getNow().newTable();
    }

    /** 重み付きの合計は大きくても、勝ち数が少ない手は選ばない */
    @Test
    public void chooseByWinCountTest() {
        final Table root = new Table(null, 0);
        final List<AbstractTable> children = root.createChild();
        final Map<Integer, long[]> values = new HashMap<>();
        // 0 番: 先手 10 勝 200 敗 → win の値は 300 (以前はこちらが選ばれていた)
        values.put(0, value(10, 200));
        // 1 番: 先手 20 勝 0 敗 → win の値は 200
        values.put(1, value(20, 0));
        assertEquals(children.get(1).table, choose(values));
    }

    /** 勝ち数が 0 の手しか無ければ、DB は手を選ばない (ほかのエンジンに任せる) */
    @Test
    public void noWinTest() {
        final Map<Integer, long[]> values = new HashMap<>();
        values.put(0, value(0, 30));
        assertNull(choose(values));
    }
}
