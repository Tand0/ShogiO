package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/** changeDisplayList() のテスト (MinMax と PUCT の両方で同じことを確かめる) */
@RunWith(Parameterized.class)
public class ChangeDisplayListTest {

    /** テストの対象
     * @return 名前、changeDisplayList()、エンジン
     */
    @Parameterized.Parameters(name = "{0}")
    public static Object[][] targets() {
        final BiConsumer<List<AbstractTable>, AbstractTable> minMax = EngineExplorerMinMax::changeDisplayList;
        final BiConsumer<List<AbstractTable>, AbstractTable> puct = EngineExplorerPuct::changeDisplayList;
        return new Object[][] {
                {"MinMax", minMax, new EngineExplorerMinMax(EngineTestUtil.HASH_TENSO, new HashSet<>())},
                {"Puct", puct, new EngineExplorerPuct(EngineTestUtil.HASH_TENSO, new HashSet<>())},
        };
    }

    /** 名前 */
    @Parameterized.Parameter
    public String name;

    /** テストするメソッド */
    @Parameterized.Parameter(1)
    public BiConsumer<List<AbstractTable>, AbstractTable> change;

    /** テストするエンジン */
    @Parameterized.Parameter(2)
    public EngineExplorerMinMax engine;

    /** 指す前の局面 */
    private final AbstractTable root = new AbstractTable(new Table(null, 0));

    /** 表示用リスト (先頭は指す前の局面) */
    private final List<AbstractTable> list = new ArrayList<>(List.of(root));

    /** 指した後の評価テーブルを作る
     * @param te 指し手 (CSA 形式)
     * @param eval 評価値
     * @return 評価テーブル
     */
    private MinMaxEvalTable move(String te, float eval) {
        return new MinMaxEvalTable(new Table(root.table, Table.changeTeStringToInt(te)), eval, 1);
    }

    /** 表示しない場合 (リストが null) と、手が無い場合 (null) は何もしない */
    @Test
    public void nullTest() {
        change.accept(null, move("+7776FU", 0.5f));
        change.accept(list, null);
        assertEquals(1, list.size());
    }

    /** 空のリストにも追加できる */
    @Test
    public void emptyTest() {
        final List<AbstractTable> empty = new ArrayList<>();
        final MinMaxEvalTable a = move("+7776FU", 0.5f);
        change.accept(empty, a);
        assertEquals(1, empty.size());
        assertSame(a, empty.getFirst());
    }

    /** 違う手は、選ばれた順に並ぶ */
    @Test
    public void orderTest() {
        final MinMaxEvalTable a = move("+7776FU", 0.5f);
        final MinMaxEvalTable b = move("+2726FU", 0.6f);
        change.accept(list, a);
        change.accept(list, b);
        assertEquals(3, list.size());
        assertSame(root, list.get(0));
        assertSame(a, list.get(1));
        assertSame(b, list.get(2));
    }

    /** 同じ手は 1 つだけにして、新しい評価値の方を残す */
    @Test
    public void sameMoveTest() {
        final MinMaxEvalTable latest = move("+7776FU", 0.7f);
        change.accept(list, move("+7776FU", 0.5f));
        change.accept(list, latest);
        assertEquals(2, list.size());
        assertSame(latest, list.getLast());
    }

    /** 評価値が同じでも、違う手なら消えない (MinMaxEvalTable.equals() は、評価値が同じだと true になる) */
    @Test
    public void sameEvalTest() {
        final MinMaxEvalTable b = move("+2726FU", 0.5f);
        change.accept(list, move("+7776FU", 0.5f));
        change.accept(list, b);
        assertEquals(3, list.size());
        assertSame(b, list.getLast());
    }

    /** 一度外れた手がまた最善手になったら、末尾に移る (末尾が最後に選んだ手) */
    @Test
    public void returnToBestTest() {
        final MinMaxEvalTable a = move("+7776FU", 0.5f);
        final MinMaxEvalTable b = move("+2726FU", 0.6f);
        change.accept(list, a);
        change.accept(list, b);
        change.accept(list, a);
        assertEquals(3, list.size());
        assertSame(root, list.get(0));
        assertSame(b, list.get(1));
        assertSame(a, list.get(2));
    }

    /** 先頭の「指す前の局面」は、同じ局面を追加しても消えない (入玉宣言では、指す前と同じ局面が最善手になる) */
    @Test
    public void rootTest() {
        final MinMaxEvalTable declaration = new MinMaxEvalTable(root.table, EngineExplorerMinMax.MAX_VALUE, 1);
        change.accept(list, declaration);
        assertEquals(2, list.size());
        assertSame(root, list.getFirst());
        assertSame(declaration, list.getLast());
    }

    /** 実際に探索しても、同じ手が重ならず、末尾が選んだ手になる */
    @Test
    public void searchTest() {
        engine.maxTableFactory(3000);
        engine.maxLevel(3);
        engine.createNow(new EngineRequest(x -> { }, 1, List.of(root), true, 0));
        final EngineResponse now = engine.getNow();
        final Set<Table> tables = new HashSet<>();
        for (AbstractTable x : now.displayList()) {
            assertTrue("同じ手が重なっている", tables.add(x.table));
        }
        assertEquals(now.newTable(), now.displayList().getLast().table);
    }
}
