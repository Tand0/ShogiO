package com.github.tand0.shogio.engin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.github.tand0.shogio.util.DatabaseInfo;
import com.github.tand0.shogio.util.PnDnInfo;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableInfo;

import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 詰みエンジンが正常に動くかテスト */
public class EnginePnDnTest {
    /** 詰みエンジン */
    private static EnginePnDn mate;

    /**
     * クラスのテストが実行される前に１度だけ実行されるもの。
     * ここではエンジンをインスタンス化する
     */
    @BeforeClass
    public static void setUpBeforeClass() {
        mate = new EnginePnDn();
    }

    /** セットアップができているかテストする */
    @Test
    public void setupTest() {
        // mateがインスタンス化されているか？
        assertNotNull(mate);
        //
        // createNow に null を渡しても問題なく動くか？
        mate.createNow(null);
        Assert.assertNotNull(mate.getNow());
        Assert.assertEquals(TableDefine.LOS, mate.getNow().te());
        //
    }
    /**
     * 初期画面から不詰めが得られること
     */
    @Test
    public void firstTest() {
        Table table = new Table(null, 0);
        //
        List<TableInfo> addTableList = new ArrayList<>();
        addTableList.add(new TableInfo(table));
        EngineRequest req = new EngineRequest(
                null, -1, addTableList, false, 0);
        mate.fail(req);
        mate.createNow(req);
        // 不詰めが取れる
        EngineResponse res = mate.getNow();
        Assert.assertNotNull(res);
        Assert.assertEquals(TableDefine.LOS, res.te());
        //
        String teString = "+4736FU"; // 一手進める
        table = new Table(table, Table.changeTeStringToInt(teString));
        addTableList.clear();
        addTableList.add(new TableInfo(table));
        req = new EngineRequest(null, -1, addTableList, false, 0);
        mate.createNow(req);
        // 不詰めが取れる
        res = mate.getNow();
        Assert.assertNotNull(res);
        Assert.assertEquals(TableDefine.LOS, res.te());
    }

    /**
     * 実践データを使って詰みを検出できるかの評価
     * @throws IOException 例外
     */
    @Test
    public void mateShogiTest() throws IOException {
        mateEngine("test_07_tume.csa", false, true);
        //
        mateEngine("27点法先手勝ち.csa", false, false); // 先手負け宣言
        mateEngine("27点法後手勝ち.csa", true, true);
        //
        mateEngine("0手詰め後手-.csa", false, true);
        mateEngine("0手詰め後手+.csa", false, false);
        mateEngine("0手詰め先手-.csa", false, false);
        mateEngine("0手詰め先手+.csa", false, true);
        //
        mateEngine("test_01_tume.csa", false, true);
        mateEngine("test_02_tume.csa", false, true);
        mateEngine("test_03_tume.csa", false, true);
        mateEngine("test_04_tume.csa", false, true);
        mateEngine("test_05_tume.csa", false, true);
        mateEngine("test_06_tume.csa", false, true);
        mateEngine("test_08_tume_両王手.csa", false, false);
        mateEngine("test_09_tume_移動NG.csa", false, false);
        //
    }

    /** 詰みの局面と、その 1 手前 (相手の手番) の局面 */
    private record MatePosition(Table before, Table mate) {
    }

    /**
     * 後手の手番の局面 (1 手前) と、後手が △9六歩 と指した後の、先手に詰みがある局面。
     * 詰みの形は test_01_tume.csa と同じで、後手の歩を 1 枚足して、後手の応手を少なくしてある
     * @return 1 手前の局面と詰みの局面
     * @throws IOException 例外
     */
    private static MatePosition matePosition() throws IOException {
        final String csa = String.join("\n",
                "V2.2",
                "P1 *  *  *  *  *  *  * -KE-OU",
                "P2 *  *  *  *  *  *  * -KY * ",
                "P3 *  *  *  *  *  *  * +KI * ",
                "P4 *  *  *  *  *  *  *  *  * ",
                "P5-FU *  *  *  *  *  *  *  * ",
                "P6 *  *  *  *  *  *  *  *  * ",
                "P7 *  *  *  *  *  *  *  *  * ",
                "P8 *  *  *  *  *  *  *  *  * ",
                "P9 *  *  *  *  *  *  *  * +OU",
                "P+00KI",
                "P-",
                "-",
                "");
        List<DatabaseInfo> eval = new ArrayList<>();
        try (InputStream in = new ByteArrayInputStream(csa.getBytes(StandardCharsets.UTF_8))) {
            Assert.assertTrue(TableDefine.runFile("ponder.csa", in, eval, false, 0));
        }
        final Table before = eval.getLast().table;
        assertEquals(1, before.getSide());  // 後手の手番
        final Table mate = new Table(before, Table.changeTeStringToInt("-9596FU"));
        return new MatePosition(before, mate);
    }

    /** 時間切れの要求で 1 回読む (探索はすぐに止まるので、覚えている結果だけが返る)
     * @param e 詰みエンジン
     * @param table 局面
     * @return 応答
     */
    private static EngineResponse thinkWithoutTime(EnginePnDn e, Table table) {
        List<TableInfo> list = new ArrayList<>();
        list.add(new TableInfo(table));
        EngineRequest req = new EngineRequest(null, -1, list, true, 0);
        e.targetTime(1);  // もう時間を過ぎている
        e.fail(req);
        e.createNow(req);
        return e.getNow();
    }

    /** 先読みで見つけた詰みを、相手が指した後に探索せずに返す */
    @Test
    public void ponderTest() throws IOException {
        MatePosition p = matePosition();
        //
        // 先読みしていなければ、時間が無いので詰みは見つからない
        EnginePnDn plain = new EnginePnDn();
        assertEquals(TableDefine.LOS, thinkWithoutTime(plain, p.mate()).te());
        //
        // 先読みで、相手の応手の後の詰みを見つけておく
        EnginePnDn pondered = new EnginePnDn();
        List<TableInfo> list = new ArrayList<>();
        list.add(new TableInfo(p.before()));
        pondered.ponder(new EnginePonder(list, 1));
        EngineResponse res = thinkWithoutTime(pondered, p.mate());
        assertNotEquals(TableDefine.LOS, res.te());
        assertEquals((p.mate().getSide() == 0) ? 1.0f : 0.0f, res.eval(), 0f);
        // 表示の一覧は、元の局面と詰みの手の 2 件
        assertEquals(2, res.displayList().size());
        assertTrue(res.displayList().getLast() instanceof PnDnInfo);
        //
        // 時間があるときに探索した手と同じ手を返す
        EnginePnDn normal = new EnginePnDn();
        List<TableInfo> list2 = new ArrayList<>();
        list2.add(new TableInfo(p.mate()));
        EngineRequest req = new EngineRequest(null, -1, list2, false, 0);
        normal.fail(req);
        normal.createNow(req);
        assertEquals(normal.getNow().te(), res.te());
    }

    /** 覚えている詰みの手に、探索した局面をつなげて残さない (残すと、勝っている終盤でメモリが足りなくなる) */
    @Test
    public void mateCacheTest() throws IOException {
        final MatePosition p = matePosition();
        final EnginePnDn e = new EnginePnDn();
        e.ponder(new EnginePonder(List.of(new TableInfo(p.before())), 1));
        final PnDnInfo mate = (PnDnInfo) thinkWithoutTime(e, p.mate()).displayList().getLast();
        assertEquals(0, mate.getPn(0));
        Assert.assertNull(mate.getChildCache(0));
        Assert.assertNull(mate.getChildCache(1));
        // メモリが足りなくなったら、覚えている結果を捨てる
        e.onFailure(new OutOfMemoryError("test"));
        assertEquals(TableDefine.LOS, thinkWithoutTime(e, p.mate()).te());
    }

    /** 次の要求が来ていたら、先読みはすぐにやめる */
    @Test
    public void ponderInterruptTest() throws Exception {
        MatePosition p = matePosition();
        EnginePnDn e = new EnginePnDn();
        e.send(new EngineStop());  // 次の要求が来ている (スレッドは動かしていないのでキューに残る)
        List<TableInfo> list = new ArrayList<>();
        list.add(new TableInfo(p.before()));
        long start = System.currentTimeMillis();
        e.ponder(new EnginePonder(list, 1));
        assertTrue(System.currentTimeMillis() - start < 1000);
        // 何も読んでいないので、覚えている詰みは無い
        assertEquals(TableDefine.LOS, thinkWithoutTime(e, p.mate()).te());
    }

    /**
	 * mate エンジンが正しく動いているか確認する
	 * @param fileNameString 詰めろファイル
     * @param teWin true: 入玉勝ちのとき
     * @param tumi true: 詰み、 false: 不詰み(自分が詰んでいるなど)
	 * @throws IOException 例外パターン
	 */
    protected void mateEngine(
            String fileNameString,boolean teWin, boolean tumi) throws IOException {
        //
        // ファイル名確定
        File file = new File(".").getAbsoluteFile();
        file = new File(file, "src/test/assets/mate_engine");
        file = new File(file, fileNameString);
        System.out.println(file.getAbsoluteFile());
        List<DatabaseInfo> eval = new ArrayList<>();
        //
        // データ構築
        try (FileInputStream fr = new FileInputStream(file)) {
            boolean result = TableDefine.runFile(file.getAbsolutePath(), fr, eval, false, 0);
            Assert.assertTrue(result);
        }
        assertNotNull(eval);
        assertFalse(eval.isEmpty());
        Table table = eval.getLast().table;
        //
        // 学習
        List<TableInfo> tableList = new ArrayList<>();
        tableList.add(new TableInfo(table));
        EngineRequest req = new EngineRequest(
                null, -1, tableList, true, 0);
        mate.fail(req); // まず失敗状態にする
        mate.createNow(req); // 詰めがあるかチェックする
        //
        // 詰めが取れる
        Assert.assertNotNull(mate.getNow());
        Assert.assertNotNull(mate.getNow().displayList());
        if (tumi) {
            // 詰んでいる
            Assert.assertFalse(mate.getNow().displayList().isEmpty());
            // 表示の一覧は、元の局面 (先頭) と詰みの手 (最後) の 2 件
            Assert.assertEquals(2, mate.getNow().displayList().size());
            Assert.assertTrue(mate.getNow().displayList().getFirst().table.equalsTableOnly(table));
            Assert.assertTrue(mate.getNow().displayList().getLast() instanceof PnDnInfo);
            PnDnInfo pnDnTable = (PnDnInfo) mate.getNow().displayList().getLast();
            Assert.assertNotNull(pnDnTable);
            if (teWin) {
                // mateで確認する
                Assert.assertEquals(TableDefine.WIN, mate.getNow().te());
            } else {
                // LOSでない＝詰み手を得られている
                Assert.assertNotEquals(TableDefine.LOS, mate.getNow().te());
            }
        } else {
            // 詰んでいない
            if (! mate.getNow().displayList().isEmpty()) {
                // 一個も取れないのは正常なので条件で弾く
                // 一個でも取れた場合は負け宣言か確認する
                int te = mate.getNow().te();
                System.out.println("te=" + Table.changeTeIntToKangiString(te));
                Assert.assertEquals(TableDefine.LOS, te);
            }
        }
    }

}
