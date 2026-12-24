package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * StatusManager.getBadMove() の JUnit4 テスト
 */
public class StatusManagerBadTableTest {

    /** 悪手の対象にしない序盤の手 (BAD_MOVE_SKIP_TURNS 手) */
    private static final String[] OPENING = {
            "+9796FU", "-9394FU", "+1716FU", "-1314FU", "+4746FU",
            "-6364FU", "+3736FU", "-7374FU", "+5756FU", "-5354FU"
    };

    /** 序盤の手の数 (record() の棋譜では、MOVES の i 手目が SKIP + i 番目になる) */
    private static final int SKIP = StatusManager.BAD_MOVE_SKIP_TURNS;

    /** 序盤の後の指し手 (先手, 後手, 先手, 後手, ...) */
    private static final String[] MOVES = {
            "+7776FU", "-3334FU", "+2726FU", "-8384FU", "+2625FU", "-8485FU"
    };

    /**
     * 初期局面から OPENING と MOVES を指した棋譜に、先手視点の評価値を付ける
     * @param evals MOVES の各局面の評価値 (指す前の局面を含め MOVES.length + 1 個)。OPENING の間は evals[0] のまま
     * @return 評価値付き棋譜
     */
    private static List<AbstractTable> record(float... evals) {
        assertEquals(MOVES.length + 1, evals.length);
        List<AbstractTable> list = new ArrayList<>();
        Table t = EngineTestUtil.initTable();
        list.add(new MinMaxEvalTable(t, evals[0], 0));
        assertEquals(SKIP, OPENING.length);
        for (String move : OPENING) {
            t = new Table(t, Table.changeTeStringToInt(move));
            list.add(new MinMaxEvalTable(t, evals[0], list.size()));
        }
        for (int i = 0; i < MOVES.length; i++) {
            t = new Table(t, Table.changeTeStringToInt(MOVES[i]));
            list.add(new MinMaxEvalTable(t, evals[i + 1], list.size()));
        }
        return list;
    }

    /** 負けの原因になった手を指した直後の局面 (無ければ null) */
    private static AbstractTable getBadTable(List<AbstractTable> list, int losSide) {
        StatusManager.BadMove bad = StatusManager.getBadMove(list, losSide);
        if (bad == null) {
            return null;
        }
        assertSame(list.get(bad.turn()), bad.table());
        return bad.table();
    }

    /** 先手負け: 先手の手で先手勝率が最も下がった手を選ぶ */
    @Test
    public void senteLosesTest() {
        //                                   初期  ▲    △    ▲    △    ▲    △
        List<AbstractTable> list = record(0.5f, 0.5f, 0.5f, 0.2f, 0.3f, 0.25f, 0.2f);
        AbstractTable bad = getBadTable(list, 0);
        assertSame(list.get(SKIP + 3), bad); // ▲2六歩 (指す前 0.5 → 相手が応じた後 0.3)
    }

    /** 後手負け: 後手の手で先手勝率が最も上がった手を選ぶ */
    @Test
    public void goteLosesTest() {
        List<AbstractTable> list = record(0.5f, 0.5f, 0.6f, 0.6f, 0.9f, 0.9f, 0.95f);
        AbstractTable bad = getBadTable(list, 1);
        assertSame(list.get(SKIP + 4), bad); // △8四歩 (0.6 → 0.9)
    }

    /** 相手の応手で評価が大きく下がったときは、相手の手ではなく、その前に自分が指した手を選ぶ */
    @Test
    public void dropAfterReplyTest() {
        // 先手負け。▲7六歩 (1 手目) の直後は変わらず、△3四歩 (2 手目) で先手勝率が大きく下がる
        List<AbstractTable> list = record(0.5f, 0.5f, 0.1f, 0.1f, 0.1f, 0.0f, 0.0f);
        AbstractTable bad = getBadTable(list, 0);
        assertSame(list.get(SKIP + 1), bad); // ▲7六歩 (0.5 → 0.1)
    }

    /** 序盤の BAD_MOVE_SKIP_TURNS 手までは、評価が大きく下がっても悪手にしない */
    @Test
    public void ignoreOpeningTest() {
        List<AbstractTable> list = record(0.2f, 0.2f, 0.2f, 0.2f, 0.2f, 0.2f, 0.2f);
        for (int i = 0; i < SKIP - 1; i++) { // 9 手目 (先手) で 0.7 → 0.2 に下がる
            list.set(i, new MinMaxEvalTable(list.get(i).table, 0.7f, i));
        }
        assertNull(getBadTable(list, 0));
        // 11 手目 (先手) で下がったなら悪手
        list = record(0.7f, 0.2f, 0.2f, 0.2f, 0.2f, 0.2f, 0.2f);
        assertSame(list.get(SKIP + 1), getBadTable(list, 0));
    }

    /** 手番側を高く見る偏りだけで評価が上下しても、悪手にしない */
    @Test
    public void ignoreSideToMoveBiasTest() {
        List<AbstractTable> list = record(0.65f, 0.35f, 0.65f, 0.35f, 0.65f, 0.35f, 0.65f);
        assertNull(getBadTable(list, 0));
        assertNull(getBadTable(list, 1));
    }

    /** 相手が応じていない最後の手は比べない */
    @Test
    public void ignoreLastMoveWithoutReplyTest() {
        // 後手の最後の手 (6 手目) で先手勝率が大きく上がるが、その後の局面が無い
        List<AbstractTable> list = record(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 1.0f);
        assertNull(getBadTable(list, 1));
    }

    /** 低下量が閾値未満なら null */
    @Test
    public void belowThresholdTest() {
        float d = StatusManager.BAD_MOVE_THRESHOLD / 4;
        List<AbstractTable> list = record(0.5f, 0.5f - d, 0.5f - d, 0.5f - 2 * d,
                0.5f - 2 * d, 0.5f - 3 * d, 0.5f - 3 * d);
        assertNull(getBadTable(list, 0));
    }

    /** 負けが決まった後の手は、低下量が大きくても選ばず、その前の原因になった手を選ぶ */
    @Test
    public void ignoreAfterLostTest() {
        List<AbstractTable> list = record(0.5f, 0.5f, 0.3f, 0.3f, 0.3f, 0.0f, 0.0f);
        assertSame(list.get(SKIP + 1), getBadTable(list, 0)); // ▲7六歩 (0.5 → 0.3)。▲2五歩 (0.3 → 0.0) ではない
        // 初めから負けているなら、悪手は無い
        assertNull(getBadTable(record(0.3f, 0.3f, 0.3f, 0.3f, 0.3f, 0.0f, 0.0f), 0));
        // 後手負けでも同じ
        list = record(0.5f, 0.5f, 0.5f, 0.7f, 0.7f, 1.0f, 1.0f);
        assertSame(list.get(SKIP + 2), getBadTable(list, 1));
    }

    /** 一時的に下がってすぐ戻った手より、下がったままの手を選ぶ */
    @Test
    public void ignoreTemporaryDropTest() {
        // ▲7六歩で 0.6 → 0.4 に下がるが 0.6 に戻る。▲2五歩で 0.6 → 0.35 に下がる
        List<AbstractTable> list = record(0.6f, 0.6f, 0.4f, 0.4f, 0.6f, 0.6f, 0.35f);
        assertSame(list.get(SKIP + 5), getBadTable(list, 0));
    }

    /** MinMaxEvalTable 以外や空リストは null */
    @Test
    public void emptyOrOtherTypeTest() {
        assertNull(getBadTable(new ArrayList<>(), 0));
        List<AbstractTable> list = new ArrayList<>();
        Table t = EngineTestUtil.initTable();
        list.add(new AbstractTable(t));
        list.add(new AbstractTable(new Table(t, Table.changeTeStringToInt(MOVES[0]))));
        assertNull(getBadTable(list, 0));
    }

    /** 新しく登録したダメな手だけを GUI に知らせる */
    @Test
    public void registerNotifiesOnlyNewTest() throws InterruptedException {
        StatusManager manager = new StatusManager();
        List<Object> gui = new ArrayList<>();
        manager.forGUI(gui::add);
        List<AbstractTable> list = record(0.5f, 0.5f, 0.6f, 0.6f, 0.9f, 0.9f, 0.95f);
        //
        manager.registerBadTable(list, 1); // △8四歩 (0.6 → 0.9)
        assertEquals(1, manager.topObBadTeTableSet().size());
        assertTrue(manager.topObBadTeTableSet().contains(list.get(SKIP + 4)));
        assertEquals(1, gui.size());
        String message = (String) gui.getFirst();
        assertTrue(message, message.startsWith("bad move added: 14 turn "));
        assertTrue(message, message.endsWith("/-8384FU 0.550 -> 0.900 (total=1)"));
        //
        // 同じ棋譜でもう一度負けても、登録済みなので知らせない
        manager.registerBadTable(record(0.5f, 0.5f, 0.6f, 0.6f, 0.9f, 0.9f, 0.95f), 1);
        assertEquals(1, manager.topObBadTeTableSet().size());
        assertEquals(1, gui.size());
    }

    /** ダメな手が無ければ登録も通知もしない */
    @Test
    public void registerNothingTest() throws InterruptedException {
        StatusManager manager = new StatusManager();
        List<Object> gui = new ArrayList<>();
        manager.forGUI(gui::add);
        manager.registerBadTable(record(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f), 0);
        assertTrue(manager.topObBadTeTableSet().isEmpty());
        assertTrue(gui.isEmpty());
    }
}
