package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Table Define のテスト */
public class TableDefineTest {

    /** 定義が存在するか？ */
    @Test
    public void defineTest() {
        String[] keyword = {
                TableDefine.STRING_LOS,
                TableDefine.STRING_WIN,
                TableDefine.STRING_DRAW,
                TableDefine.EXTENSION_CSA,
                TableDefine.EXTENSION_DB
        };
        for (String key : keyword) {
            Assert.assertNotNull(key);
        }
    }

    /** getRate の test */
    @Test
    public void getRateTest() {
        // 'black_rate:Kristallweizen-Core2Duo-P7450+81dc9bdb52d04dc20036dbd8313ed055:3780.0
        // 'white_rate:gikou2_1c+4849c06b4665cfdb26a86eaa9439dd53:3300.0
        float x;
        x = TableDefine.getRate(
                "'black_rate:Kristallweizen-Core2Duo-P7450+81dc6dbd8313ed055:3780.0");
        Assert.assertEquals(3780.0, x , 0.001f);
        x = TableDefine.getRate(
                "'white_rate:gikou2_1c+4849c06b4665cfdb26a86eaa9439dd53:3300.0");
        Assert.assertEquals(3300.0, x , 0.001f);
    }

    /** 子が空 → 詰み判定（先手） */
    @Test
    public void senteTsumiTest() {
        Table table = new Table(null, 0) {
            @SuppressWarnings("unused")
            public List<TableInfo> createChild() {
                super.createChild();
                return new ArrayList<>();
            }
        }; // 子なし → 詰み
        EvalMoveResult result = TableDefine.getEvalMoveList(null, table, 0, 0);

        Assert.assertEquals(0, result.win());
        Assert.assertEquals(1, result.los());
    }

    /** 子が空 → 詰み判定（後手） */
    @Test
    public void goteTsumiTest() {
        Table table = new Table(null, 0) {
            @SuppressWarnings("unused")
            public List<TableInfo> createChild() {
                return new ArrayList<>();
            }
        }; // 子なし → 詰み
        table.setSide(1);
        EvalMoveResult result = TableDefine.getEvalMoveList(null, table, 0, 0);

        Assert.assertEquals(1, result.win());
        Assert.assertEquals(0, result.los());
    }

    /** heckWinTeTableList が true → 勝ち判定（先手） */
    @Test
    public void checkWinSenteTest() {
        Table table = new Table(null, 0) {
            @SuppressWarnings("unused")
            public List<TableInfo> createChild() {
                List<TableInfo> list = new ArrayList<>();
                list.add(new TableInfo(new Table(null,0)));
                return list;
            }
        };
        EvalMoveResult result = TableDefine.getEvalMoveList(null, table, 0, 0);
        Assert.assertEquals(1, result.win());
        Assert.assertEquals(0, result.los());
    }

    /** データが全く無い → win/los をそのまま返す */
    @Test
    public void noDataTest() {
        Table table = new Table(null, 0);

        MainDatabase base = (key -> null);
        EvalMoveResult result = TableDefine.getEvalMoveList(base, table, 7, 3);

        Assert.assertEquals(7, result.win());
        Assert.assertEquals(3, result.los());
    }

    /** 最良の EvalTeTable を選択する */
    @Test
    public void bestEvalSelectionTest() {
        // 子を2つ用意
        TableInfo child1 = new TableInfo(new Table(null, 0));
        TableInfo child2 = new TableInfo(
                new Table(child1.table,
                        Table.changeTeStringToInt("+2726FU")));
        TableKey key2 = new TableKey(child2.table);

        Table table = new Table(null, 0);

        MainDatabase base = (key -> {
            long[] result = null;
            if ((new TableKey(key)).equals(key2)) {
                result = new long[2];
                result[0] = 9;
                result[1] = 1;
            }
            return result;
        });
        EvalMoveResult result = TableDefine.getEvalMoveList(base, table, 0, 0);
        //
        Assert.assertEquals(9, result.win());
        Assert.assertEquals(1, result.los());
    }

    // ---------------------------------------------------------------- runFileCsaStream (棋譜から勝敗を決める)

    /** 盤面の 1 段を CSA の P 行にする
     * @param row 段 (1～9)
     * @param cells 9 マス分 (9 筋から 1 筋の順。空白は null)
     * @return CSA の P 行
     */
    private static String row(int row, String... cells) {
        StringBuilder sb = new StringBuilder("P").append(row);
        for (String cell : cells) {
            sb.append(cell == null ? " * " : cell);
        }
        return sb.toString();
    }

    /** 盤面 (P1～P9 と持ち駒、手番) に指し手と終わり方をつなげて、CSA の棋譜にする
     * @param position 盤面の行
     * @param moves 指し手と終わり方 (%TORYO など)
     * @return CSA の棋譜
     */
    private static String csa(List<String> position, String... moves) {
        final List<String> lines = new ArrayList<>(position);
        lines.addAll(List.of(moves));
        lines.add("");
        return String.join("\n", lines);
    }

    /** CSA の棋譜を学習用に読み込む (learn = true, rate = 0)
     * @param csa CSA の棋譜
     * @return 読み込んだ局面のリスト (学習しない棋譜は空)
     * @throws IOException 読み込めない場合
     */
    private static List<DatabaseInfo> readCsa(String csa) throws IOException {
        List<DatabaseInfo> eval = new ArrayList<>();
        TableDefine.runFileCsaStream(eval, true,
                new ByteArrayInputStream(csa.getBytes(StandardCharsets.UTF_8)), 0);
        return eval;
    }

    /** 後手玉 5一、先手の歩 5三、先手玉 5九で、先手が金を持っている局面 (先手番) */
    private static final List<String> SIMPLE_POSITION = List.of(
            "V2.2",
            row(1, null, null, null, null, "-OU", null, null, null, null),
            row(2, null, null, null, null, null, null, null, null, null),
            row(3, null, null, null, null, "+FU", null, null, null, null),
            row(4, null, null, null, null, null, null, null, null, null),
            row(5, null, null, null, null, null, null, null, null, null),
            row(6, null, null, null, null, null, null, null, null, null),
            row(7, null, null, null, null, null, null, null, null, null),
            row(8, null, null, null, null, null, null, null, null, null),
            row(9, null, null, null, null, "+OU", null, null, null, null),
            "P+00KI",
            "+");

    /** SIMPLE_POSITION から始まる棋譜を読み込む
     * @param moves 指し手と終わり方 (%TORYO など)
     * @return 読み込んだ局面のリスト
     * @throws IOException 読み込めない場合
     */
    private static List<DatabaseInfo> read(String... moves) throws IOException {
        List<DatabaseInfo> eval = readCsa(csa(SIMPLE_POSITION, moves));
        Assert.assertFalse("局面が記録されていない", eval.isEmpty());
        return eval;
    }

    /** 全ての局面で先手が勝ち (または負け) になっているか確かめる
     * @param eval 読み込んだ局面のリスト
     * @param senteWin 先手勝ちなら true
     */
    private static void assertWinner(List<DatabaseInfo> eval, boolean senteWin) {
        for (DatabaseInfo t : eval) {
            // win は先手の勝ち数、los は先手の負け数
            Assert.assertEquals("勝敗の向きが違う: win=" + t.win + " los=" + t.los,
                    senteWin, t.los < t.win);
        }
    }

    /** 先手が詰ませた棋譜は、先手勝ちとして記録される (詰まされた側を勝ちにしない)。
     * 詰み手順の局面は勝ち確定の (1, 0) になる
     */
    @Test
    public void senteMateTest() throws IOException {
        // 5二に金を打つと頭金で詰み
        List<DatabaseInfo> eval = read("+0052KI", "%TORYO");
        assertWinner(eval, true);
        Assert.assertEquals(2, eval.size());
        for (DatabaseInfo t : eval) {
            Assert.assertEquals(1, t.win);
            Assert.assertEquals(0, t.los);
        }
    }

    /** 後手が投了した棋譜 (詰んでいない) は、先手勝ちとして記録される。
     * 詰みは読まないので、全ての局面が通常の重み (勝ち ONE_WIN、負け ONE_LOS) になる
     */
    @Test
    public void goteResignTest() throws IOException {
        List<DatabaseInfo> eval = read("+5958OU", "%TORYO");
        assertWinner(eval, true);
        for (DatabaseInfo t : eval) {
            Assert.assertEquals(TableDefine.ONE_WIN, t.win);
            Assert.assertEquals(TableDefine.ONE_LOS, t.los);
        }
    }

    /** 先手が投了した棋譜は、後手勝ち (win = ONE_LOS, los = ONE_WIN) として記録される */
    @Test
    public void senteResignTest() throws IOException {
        List<DatabaseInfo> eval = read("+5958OU", "-5141OU", "%TORYO");
        assertWinner(eval, false);
        for (DatabaseInfo t : eval) {
            Assert.assertEquals(TableDefine.ONE_LOS, t.win);
            Assert.assertEquals(TableDefine.ONE_WIN, t.los);
        }
    }

    /** 勝敗も終わり方も書いていない棋譜は、引き分けとして同じ数を記録する */
    @Test
    public void drawTest() throws IOException {
        for (DatabaseInfo t : read("+5958OU", "-5141OU")) {
            Assert.assertEquals(TableDefine.ONE_LOS, t.win);
            Assert.assertEquals(TableDefine.ONE_LOS, t.los);
        }
    }

    /** 全ての局面が、通常の重みの後手勝ち (または先手勝ち) になっている
     * @param eval 読み込んだ局面
     * @param size 局面の数
     * @param senteWin true:先手勝ち
     */
    private static void assertAll(List<DatabaseInfo> eval, int size, boolean senteWin) {
        Assert.assertEquals(size, eval.size());
        for (DatabaseInfo t : eval) {
            Assert.assertEquals(senteWin ? TableDefine.ONE_WIN : TableDefine.ONE_LOS, t.win);
            Assert.assertEquals(senteWin ? TableDefine.ONE_LOS : TableDefine.ONE_WIN, t.los);
        }
    }

    /** 千日手は、最後の手番がどちらでも後手の勝ちにする。駒の並びが同じに戻っても、後手の数は下げない */
    @Test
    public void repetitionTest() throws IOException {
        assertAll(read("+5958OU", "-5141OU", "%SENNICHITE"), 3, false);
        assertAll(read("+5958OU", "-5141OU", "+5859OU", "%SENNICHITE"), 4, false);
        assertAll(read("+5958OU", "-5141OU", "+5859OU", "-4151OU",
                "+5958OU", "-5141OU", "+5859OU", "-4151OU", "%SENNICHITE"), 9, false);
    }

    /** 連続王手の千日手 (% の行が無い) は、結果の行に書いてある勝敗にする */
    @Test
    public void checkRepetitionTest() throws IOException {
        final String head = "'summary:oute_sennichite:";
        assertAll(read("+5958OU", "-5141OU", head + "a win:b lose"), 3, true);
        assertAll(read("+5958OU", "-5141OU", head + "a lose:b win"), 3, false);
        assertAll(read("+5958OU", head + "a win:b lose"), 2, true);
        // ほかの終わり方の結果の行は使わない。勝敗が読めなければ引き分けのまま
        for (String line : new String[] {"'summary:max_moves:a win:b lose", head + "a draw:b draw", head}) {
            for (DatabaseInfo t : read("+5958OU", "-5141OU", line)) {
                Assert.assertEquals(line, t.win, t.los);
            }
        }
    }

    /** 時間切れ (%TIME_UP) と反則 (%+ILLEGAL_ACTION / %-ILLEGAL_ACTION) で終わった棋譜は、学習対象から外す */
    @Test
    public void excludedEndTest() throws IOException {
        for (String end : new String[] {"%TIME_UP", "%+ILLEGAL_ACTION", "%-ILLEGAL_ACTION"}) {
            Assert.assertTrue(end, readCsa(csa(SIMPLE_POSITION, "+5958OU", "-5141OU", end)).isEmpty());
        }
    }

    /** 学習用でない読み込み (learn = false。アプリで棋譜を開く場合) は、時間切れの棋譜も読み込む */
    @Test
    public void excludedEndNotLearnTest() throws IOException {
        List<DatabaseInfo> eval = new ArrayList<>();
        TableDefine.runFileCsaStream(eval, false, new ByteArrayInputStream(
                csa(SIMPLE_POSITION, "+5958OU", "-5141OU", "%TIME_UP").getBytes(StandardCharsets.UTF_8)), 0);
        Assert.assertEquals(3, eval.size());
    }

    /** 先手が 1八に金を打ち、後手の金に取られて元の盤面に戻る (先手は金を 1 枚損した) 棋譜。
     * 0: 最初の局面、1: 1八金打、2: 同金、3: 5八玉、4: 1七金、5: 4九玉、6: 4一玉、7: 5九玉、
     * 8: 5一玉 (0 と同じ盤面で同じ先手番。equalsTableOnly は手番も比べる)
     */
    private static final List<String> SAME_BOARD_GAME = List.of(
            "V2.2",
            row(1, null, null, null, null, "-OU", null, null, null, null),
            row(2, null, null, null, null, null, null, null, null, null),
            row(3, null, null, null, null, null, null, null, null, null),
            row(4, null, null, null, null, null, null, null, null, null),
            row(5, null, null, null, null, null, null, null, null, null),
            row(6, null, null, null, null, null, null, null, null, null),
            row(7, null, null, null, null, null, null, null, null, "-KI"),
            row(8, null, null, null, null, null, null, null, null, null),
            row(9, null, null, null, null, "+OU", null, null, null, null),
            "P+00KI",
            "+",
            "+0018KI",  // 先手 1八金打
            "-1718KI",  // 後手 同金
            "+5958OU",
            "-1817KI",  // 後手の金が 1七に戻る
            "+5849OU",
            "-5141OU",
            "+4959OU",
            "-4151OU");  // 盤面と手番が最初と同じになる (先手の持ち駒の金が無い)

    /** 先手が投了して後手が勝った場合は、後手の駒の並びが前と同じに戻った間の局面の負け数 (後手の数) を下げる。
     * 後手の駒 (5一玉と 1七金) は、0・4・8 局面 (先手番) と 1・5 局面 (後手番) で同じ並びになるので、
     * 1 ～ 8 局面を下げる。先手の数 (負けた側) はそのまま
     */
    @Test
    public void sameBoardDecreaseGoteWinTest() throws IOException {
        List<DatabaseInfo> eval = readCsa(csa(SAME_BOARD_GAME, "%TORYO"));  // 先手投了
        assertWinner(eval, false);
        Assert.assertEquals(9, eval.size());
        for (int i = 0; i < eval.size(); i++) {
            long los = (i == 0) ? TableDefine.ONE_WIN : TableDefine.ONE_WIN - TableDefine.ONE_LOS;
            Assert.assertEquals("負け数 " + i, los, eval.get(i).los);
            Assert.assertEquals("勝ち数 " + i, TableDefine.ONE_LOS, eval.get(i).win);
        }
    }

    /** 後手が投了して先手が勝った場合は、先手の駒の並びが前と同じに戻った間の局面の勝ち数 (先手の数) を下げる。
     * 先手の駒は、0・2・8 局面 (5九玉だけ) と 3・9 局面 (5八玉だけ) で同じ並びになるので、1 ～ 9 局面を下げる
     */
    @Test
    public void sameBoardDecreaseSenteWinTest() throws IOException {
        List<DatabaseInfo> eval = readCsa(csa(SAME_BOARD_GAME, "+5958OU", "%TORYO"));  // 後手投了
        assertWinner(eval, true);
        Assert.assertEquals(10, eval.size());
        for (int i = 0; i < eval.size(); i++) {
            long win = (i == 0) ? TableDefine.ONE_WIN : TableDefine.ONE_WIN - TableDefine.ONE_LOS;
            Assert.assertEquals("勝ち数 " + i, win, eval.get(i).win);
            Assert.assertEquals("負け数 " + i, TableDefine.ONE_LOS, eval.get(i).los);
        }
    }

    /** 負けた側 (後手) の駒の並びだけが前と同じに戻っても、どの局面も下げない。
     * 先手の玉は 5九 → 5八 → 5七 → 5六 と進み、後手の玉は 5一 → 4一 → 5一 と戻る
     */
    @Test
    public void sameBoardLoserOnlyTest() throws IOException {
        final List<String> game = new ArrayList<>(SAME_BOARD_GAME.subList(0, 10));  // 盤面だけ (持ち駒なし)
        game.add("+");
        game.addAll(List.of("+5958OU", "-5141OU", "+5857OU", "-4151OU", "+5756OU"));
        List<DatabaseInfo> eval = readCsa(csa(game, "%TORYO"));  // 後手投了
        assertWinner(eval, true);
        Assert.assertEquals(6, eval.size());
        for (DatabaseInfo t : eval) {
            Assert.assertEquals(TableDefine.ONE_WIN, t.win);
            Assert.assertEquals(TableDefine.ONE_LOS, t.los);
        }
    }

    /** 引き分け (%HIKIWAKE。後手の勝ちとして読む) は、駒の並びが同じに戻っても下げない */
    @Test
    public void sameBoardDrawTest() throws IOException {
        for (DatabaseInfo t : readCsa(csa(SAME_BOARD_GAME, "%HIKIWAKE"))) {
            Assert.assertEquals(TableDefine.ONE_WIN, t.los);
            Assert.assertEquals(TableDefine.ONE_LOS, t.win);
        }
    }

    /** getSideBoard() は、その側の盤上の駒だけを取り出す */
    @Test
    public void getSideBoardTest() {
        final Table t = new Table(null, 0);  // 平手
        final byte[] black = t.getSideBoard(0);
        final byte[] white = t.getSideBoard(1);
        int b = 0;
        int w = 0;
        for (int pos = 0; pos < black.length; pos++) {
            if (black[pos] != TableDefine.pNull) {
                b++;
                Assert.assertEquals(0, Table.isSideKoma(black[pos]));
                Assert.assertEquals(TableDefine.pNull, white[pos]);
            }
            if (white[pos] != TableDefine.pNull) {
                w++;
                Assert.assertEquals(1, Table.isSideKoma(white[pos]));
            }
        }
        Assert.assertEquals(20, b);
        Assert.assertEquals(20, w);
    }

    /** 高速化の前に記録した regressionEvalMoveTest() の値 */
    private static final String GOLDEN_EVAL_MOVE =
            "85abcb38968d6d4a5879448a3861c2420537fe3caf32376c4d41863f1e536200";

    /** regressionCsaTest() の値。
     * 同じ盤面で勝率を下げる処理を、勝った側の駒の並びが同じに戻ったときだけ下げる (打開を促す) 形に
     * 変えたときに記録し直した (高速化の前に記録した値は d3449d2d…6245) */
    private static final String GOLDEN_CSA =
            "067263418deef548ebf7b03f8691b3ccb6ffd0d74959aeb6ca0009b2741f967d";

    /** 高速化の前後で、DB の手の選び方の結果が変わらないことを確かめる (DB の値は key から決める) */
    @Test
    public void regressionEvalMoveTest() {
        final List<Table> tables = RegressionHelper.randomTables(20, 100);
        final MainDatabase base = key -> {
            final long h = key[0] ^ (key[1] * 31) ^ (key[2] * 17) ^ (key[3] * 7);
            if ((h & 3) == 0) {
                return null;
            }
            return new long[] {(h >>> 8) & 0x3FF, (h >>> 20) & 0x3FF};
        };
        final String actual = RegressionHelper.digest(out -> {
            for (Table t : tables) {
                final EvalMoveResult e = TableDefine.getEvalMoveList(base, t, 5, 7);
                out.writeLong(e.win());
                out.writeLong(e.los());
                out.writeBoolean(TableDefine.checkWinTeTableList(t, t.createChild()));
            }
        });
        Assert.assertEquals(GOLDEN_EVAL_MOVE, actual);
    }

    /** %HIKIWAKE で終わった棋譜は、どちらが宣言しても後手の勝ちとして読む */
    @Test
    public void hikiwakeTest() throws IOException {
        for (int side = 0; side <= 1; side++) {
            final List<DatabaseInfo> eval = readCsa(csa(TableTest.declarationPosition(side, 24), "%HIKIWAKE"));
            Assert.assertFalse(eval.isEmpty());
            Assert.assertTrue("side=" + side, eval.getLast().win < eval.getLast().los);
        }
        // 盤面からは宣言できるか分からない場合も同じ
        final List<DatabaseInfo> eval = readCsa(csa(List.of("V2.2", "PI", "+"), "+7776FU", "%HIKIWAKE"));
        Assert.assertFalse(eval.isEmpty());
        Assert.assertTrue(eval.getLast().win < eval.getLast().los);
    }

    /** 宣言できる局面のすぐ手前の局面 (手番側の歩が敵陣の 1 段手前にいて、成ると 1 点増える)
     * @param side 手番 (0:先手, 1:後手)
     * @param point 今の点数
     * @return 盤面の行
     */
    private static List<String> beforeDeclaration(int side, int point) {
        // 後手の持ち駒は「残り」で決まるので、盤に置く歩の分だけ 1 枚減る
        final List<String> lines = new ArrayList<>(TableTest.declarationPosition(side, point + side));
        final int y = (side == 0) ? 4 : 6;
        lines.set(y - 1, "P" + y + ((side == 0) ? "+FU" : "-FU") + " * ".repeat(8));
        return lines;
    }

    /** 各局面が勝敗の確定した局面 (勝ち数か負け数が 0) かと、勝った側を確かめる
     * @param eval 読み込んだ局面のリスト
     * @param senteWin 先手勝ちなら true
     * @param from 勝敗が確定している最初の番号
     */
    private static void assertDecidedFrom(List<DatabaseInfo> eval, boolean senteWin, int from) {
        assertWinner(eval, senteWin);
        for (int i = 0; i < eval.size(); i++) {
            final DatabaseInfo t = eval.get(i);
            Assert.assertEquals("局面 " + i, from <= i, (t.win == 0) || (t.los == 0));
        }
    }

    /** 最後の局面で 24 点法の宣言ができる棋譜は、宣言できるようになった局面から後ろを、勝敗の確定した局面にする */
    @Test
    public void declareBackTest() throws IOException {
        // 先手: 30 点 (引き分け) から 31 点 (勝ち) になり、玉を動かしても 31 点のまま
        List<DatabaseInfo> eval = readCsa(csa(beforeDeclaration(0, 30),
                "+9493TO", "-1514OU", "+5251OU", "-1415OU", "%KACHI"));
        Assert.assertEquals(5, eval.size());
        assertDecidedFrom(eval, true, 2);
        // 後手: 23 点から 24 点 (後手は 24 点から勝ちとして扱う) になる
        eval = readCsa(csa(beforeDeclaration(1, 23),
                "-9697TO", "+1514OU", "-5859OU", "+1415OU", "%KACHI"));
        Assert.assertEquals(5, eval.size());
        assertDecidedFrom(eval, false, 2);
    }

    /** 最後の局面で先手が 24 ～ 30 点なら、27 点法で勝ちを宣言した (%KACHI) 棋譜でも、後手の勝ちで確定にする */
    @Test
    public void declareBackSenteDrawTest() throws IOException {
        // 23 点から 24 点になる
        assertDecidedFrom(readCsa(csa(beforeDeclaration(0, 23),
                "+9493TO", "-1514OU", "+5251OU", "-1415OU", "%KACHI")), false, 2);
        // 29 点から 30 点になる (最初から 24 点以上なので、最初の局面から確定)
        assertDecidedFrom(readCsa(csa(beforeDeclaration(0, 29),
                "+9493TO", "-1514OU", "+5251OU", "-1415OU", "%KACHI")), false, 0);
    }

    /** 最後に指した側が指す前に宣言できた棋譜も、同じようにさかのぼる */
    @Test
    public void declareBackLastMoverTest() throws IOException {
        // 後手が投了
        assertDecidedFrom(readCsa(csa(beforeDeclaration(0, 30),
                "+9493TO", "-1514OU", "+5251OU", "%TORYO")), true, 2);
        // 千日手も、宣言していればその前に終わっていたので、宣言できた側の勝ちにする
        assertDecidedFrom(readCsa(csa(beforeDeclaration(0, 30),
                "+9493TO", "-1514OU", "+5251OU", "%SENNICHITE")), true, 2);
        assertDecidedFrom(readCsa(csa(beforeDeclaration(1, 23),
                "-9697TO", "+1514OU", "-5859OU", "%SENNICHITE")), false, 2);
        // 先手の 24 ～ 30 点は引き分けの宣言しかできない。指し続けて勝ったなら、実際の勝敗のまま
        final List<DatabaseInfo> eval = readCsa(csa(TableTest.declarationPosition(0, 24), "+5251OU", "%TORYO"));
        assertDecidedFrom(eval, true, eval.size());
    }

    /** 高速化の前後で、棋譜の読み込み (勝敗・詰み・同じ局面の処理) の結果が変わらないことを確かめる */
    @Test
    public void regressionCsaTest() {
        final String actual = RegressionHelper.digest(out -> {
            for (int seed = 1; seed <= 30; seed++) {
                final java.util.Random r = new java.util.Random(seed);
                final List<String> moves = new ArrayList<>();
                Table t = new Table(null, 0);
                for (int ply = 0; ply < 150; ply++) {
                    final List<TableInfo> ch = t.createChild();
                    if (ch.isEmpty() || ch.getFirst().table.equals(t)) {
                        break;
                    }
                    final Table next = ch.get(r.nextInt(ch.size())).table;
                    moves.add(Table.changeTeIntToString(t.getNewTe(next)));
                    t = next;
                }
                moves.add((seed % 3 == 0) ? "%KACHI" : "%TORYO");
                final List<String> position = List.of("V2.2", "PI", "+");
                final List<DatabaseInfo> eval = new ArrayList<>();
                TableDefine.runFileCsaStream(eval, true, new ByteArrayInputStream(
                        csa(position, moves.toArray(new String[0])).getBytes(StandardCharsets.UTF_8)), 0);
                out.writeInt(eval.size());
                for (DatabaseInfo d : eval) {
                    RegressionHelper.writeLongs(out, d.table.createUndo());
                    out.writeLong(d.win);
                    out.writeLong(d.los);
                }
            }
        });
        Assert.assertEquals(GOLDEN_CSA, actual);
    }

    /** 局面の行が途中で切れていても、例外を出さず、読める所までを置くこと */
    @Test
    public void shortPositionLineTest() {
        final String line = "P1-KY-KE-GI-KI-OU-KI-GI-KE-KY";
        for (int n = 0; n <= line.length(); n++) {
            final Table table = Table.createNullTable();
            TableDefine.readCsaPositionLine(table, line.substring(0, n));
            for (int x = 0; x < 9; x++) {
                if (n == x * 3 + 4) {
                    continue;  // 駒の名前の 1 文字目まで (OU のように、1 文字目で決まる駒は置かれる)
                }
                Assert.assertEquals(n + " " + x, (x * 3 + 5) <= n, table.getKoma(8 - x) != TableDefine.pNull);
            }
        }
        final Table table = Table.createNullTable();
        TableDefine.readCsaPositionLine(table, "P+00KI00F");
        Assert.assertEquals(1, table.getTegoma(TableDefine.pG, 0));
        Assert.assertEquals(0, table.getTegoma(TableDefine.pP, 0));
    }
}
