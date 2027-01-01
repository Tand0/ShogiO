package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** レイヤ用のテスト */
public class InputGenTest {
    /** テーブルを展開後、もとに戻せるか確認する */
    @Test
    public void basicTest() {
        Table table = new Table(null, 0);
        myCheck(table);
        //
        table = new Table(table,Table.changeTeStringToInt("+7776FU"));
        myCheck(table);
        //
        table = new Table(table,Table.changeTeStringToInt("-3334FU"));
        myCheck(table);
        //
        table = new Table(table,Table.changeTeStringToInt("+8822KA"));
        myCheck(table);
    }

    /** テーブルを展開後、もとに戻せるか確認する
     * @param table 確認するテーブル
     */
    public void myCheck(Table table) {
        TableKey tableKey = new TableKey(table);
        long[] key = tableKey.getKey();
        //
        InputGen inputGen = new InputGen();
        inputGen.updateTable((new TableKey(key)).createTable());
        Table reverse = inputGen.get3DToTable();
        //
        // もしも後手番の時は反転させる
        reverse = (tableKey.getSide() == 0)? reverse : reverse.flippingVertical();
        //
        if (! table.equals(reverse)) {
            // 一致しないときは左右反転させる
            reverse = reverse.flippingHorizontal();
            // それでも一致しないならおかしい
            Assert.assertEquals(table,reverse);
        }
        //
    }
    /** 手コマがきちんと置かれているかを確認する
     */
    @Test
    public void tegomaTest() {
        // コマをすべて片側の持ちコマにする
        Table table = new Table(null, 0);
        table.clearForCSAProtocol();
        table.endForCSAProtocol();
        myCheck(table);
        //
        // 持ちコマを反転させる
        table = new Table(null, 0);
        table.setSide(1 - table.getSide());
        table.endForCSAProtocol();
        myCheck(table);
    }

    /** レイヤが生成するテーブルキーがあっているか？ */
    @Test
    public void createInputGenKeyTest() {
        InputGen inputGen = new InputGen();
        //
        Table table1 = new Table(null, 0);
        Table table2 = new Table(table1,Table.changeTeStringToInt("+7776FU"));
        //
        Assert.assertNotEquals(table1, table2);
        //
        TableKey key1 = new TableKey(table1);
        TableKey key2 = new TableKey(table2);
        //
        TableKey key11 = inputGen.createInputGenKey(key1);
        checkTestCreateInputGenKey(key1 , key11);
        checkTestCreateInputGenKey(key11, key1 );
        //
        Table table21 = inputGen.createInputGenKey(key2)
                .createTable().flippingVertical();
        TableKey key21 =
                new TableKey(table21);
        checkTestCreateInputGenKey(key2, key21);
        checkTestCreateInputGenKey(key21, key2);
        //

    }

    /**
     * Key が左右反転するか確認する
     * @param key1 元となるキー
     * @param key11 左右反転したかもしれないキー
     */
    public void checkTestCreateInputGenKey(TableKey key1, TableKey key11) {
        if (! key1.equals(key11)) {
            // 左右反転
            TableKey key11New = new TableKey(key11.createTable().flippingHorizontal());
            // キーは一致するはず
            Assert.assertEquals(key1, key11New);
        }
    }

    /**
     * createInputGenKey のテスト (NGだったやつ)
     */
    @Test
    public void createInputGenKeyStringTest() {
        String keyString;
        //
        keyString = "89c3f80468cb60001000019fbc7cc700bd0524805e2ad3eb88f23b819a042cbf";
        checkCreateInputGenKeyString(keyString);
        //
        keyString = "c92f6800452800000004018f869dc005c0d2120072910004c3400092f7777bff";
        checkCreateInputGenKeyString(keyString);
    }

    /** 持ち駒の正常反転テスト
     * @param keyString テーブルのキー
     */
    public void checkCreateInputGenKeyString(String keyString) {
        InputGen inputGen = new InputGen();
        TableKey tableKey = TableTestHelper.fromHex(keyString);
        //
        //
        Table table = tableKey.createTable();
        TableKey tableNewKey = new TableKey(table);
        Table tableNew = tableNewKey.createTable();
        Assert.assertEquals(table, tableNew);
        //
        if (table.getSide() != 0) {  // 上下反転
            Table reverseTable = table.flippingVertical();
            TableKey reverseTableKey = new TableKey(reverseTable);
            Table reverseTableFromKey = reverseTableKey.createTable();
            Assert.assertEquals(reverseTable, reverseTableFromKey);
            //
            TableKey inputKey = inputGen.createInputGenKey(reverseTableKey);
            Assert.assertNotNull(inputKey);
        }
        //
        TableKey inputKey = inputGen.createInputGenKey(tableKey);
        Assert.assertNotNull(inputKey);
    }

    /** getInput() のテスト */
    @Test
    public void getInputTest() {
        InputGen inputGen = new InputGen();
        float[] input = inputGen.getInput();
        Assert.assertEquals(TableDefine.B_MAX * TableDefine.B_MAX * InputGen.MAX_CHANNEL,
                input.length);
        // updateTable() で書き込んだ値が、同じ getInput() の配列に入る
        inputGen.updateTable(new Table(null, 0));
        Assert.assertSame(input, inputGen.getInput());
        int nonZero = 0;
        for (float v : input) {
            if (v != 0f) {
                nonZero++;
            }
        }
        Assert.assertTrue(0 < nonZero);
    }

    /** 初期局面のチャネルの中身を確認する */
    @Test
    public void channelLayoutTest() {
        Assert.assertEquals(46, InputGen.MAX_CHANNEL);
        InputGen inputGen = new InputGen();
        inputGen.updateTable(new Table(null, 0));
        // 先手の歩は 7 段目 (y=6)、後手の歩は 3 段目 (y=2)
        int sentePawn = InputGen.getKomaChannel(TableDefine.pP);
        int gotePawn = InputGen.getKomaChannel(TableDefine.pp);
        Assert.assertEquals(0, sentePawn);
        Assert.assertEquals(InputGen.KOMA_TYPE_NUM, gotePawn);
        for (int x = 0; x < TableDefine.B_MAX; x++) {
            Assert.assertEquals(1f, inputGen.get(x, 6, sentePawn), 0f);
            Assert.assertEquals(1f, inputGen.get(x, 2, gotePawn), 0f);
            Assert.assertEquals(0f, inputGen.get(x, 2, sentePawn), 0f);
        }
        // 王
        Assert.assertEquals(1f, inputGen.get(4, 8, InputGen.getKomaChannel(TableDefine.pK)), 0f);
        Assert.assertEquals(1f, inputGen.get(4, 0, InputGen.getKomaChannel(TableDefine.pk)), 0f);
        // 持ちコマはない
        for (int c = InputGen.TEGOMA_CHANNEL; c < InputGen.DANGER_CHANNEL; c++) {
            Assert.assertEquals(0f, inputGen.get(4, 4, c), 0f);
        }
        // 先手の効き: 歩の前 (y=5) には 1 枚効いている
        Assert.assertEquals(0.1f, inputGen.get(0, 5, InputGen.DANGER_CHANNEL), 1e-6f);
    }

    /** 成りゴマと持ちコマのチャネルを確認する */
    @Test
    public void nariAndTegomaChannelTest() {
        // 先手が角を取って成る
        Table table = new Table(null, 0);
        table = new Table(table, Table.changeTeStringToInt("+7776FU"));
        table = new Table(table, Table.changeTeStringToInt("-3334FU"));
        table = new Table(table, Table.changeTeStringToInt("+8822UM"));
        // 後手が銀で馬を取り返す
        table = new Table(table, Table.changeTeStringToInt("-3122GI"));
        // 先手番: 先手は角を 1 枚持っている、後手は角を 1 枚持っている
        Assert.assertEquals(0, table.getSide());
        Assert.assertEquals(1, table.getTegoma(TableDefine.pB, 0));
        Assert.assertEquals(1, table.getTegoma(TableDefine.pB, 1));
        InputGen inputGen = new InputGen();
        inputGen.updateTable(table);
        int senteKaku = InputGen.getTegomaChannel(TableDefine.pB, 0);
        int goteKaku = InputGen.getTegomaChannel(TableDefine.pB, 1);
        for (int x = 0; x < TableDefine.B_MAX; x++) {
            for (int y = 0; y < TableDefine.B_MAX; y++) {
                // 全てのマスに 1枚 / 最大2枚 が入る
                Assert.assertEquals(0.5f, inputGen.get(x, y, senteKaku), 0f);
                Assert.assertEquals(0.5f, inputGen.get(x, y, goteKaku), 0f);
            }
        }
        // 馬のチャネルは取られて無くなっている
        int uma = InputGen.getKomaChannel(Table.addNariKoma(TableDefine.pB));
        for (int x = 0; x < TableDefine.B_MAX; x++) {
            for (int y = 0; y < TableDefine.B_MAX; y++) {
                Assert.assertEquals(0f, inputGen.get(x, y, uma), 0f);
            }
        }
        // 成りゴマのチャネルは成っていないコマと別になる
        Assert.assertNotEquals(InputGen.getKomaChannel(TableDefine.pB), uma);
        Assert.assertEquals(-1, InputGen.getKomaChannel(TableDefine.pNull));
    }

    /** ランダムな対局の局面で、展開後にもとに戻せるか、1 マスに 1 コマだけか確認する */
    @Test
    public void randomRoundTripTest() {
        java.util.Random random = new java.util.Random(4321);
        InputGen inputGen = new InputGen();
        int count = 0;
        for (int game = 0; game < 20; game++) {
            Table table = new Table(null, 0);
            for (int turn = 0; turn < 150; turn++) {
                myCheck(table);
                inputGen.updateTable(table);
                for (int x = 0; x < TableDefine.B_MAX; x++) {
                    for (int y = 0; y < TableDefine.B_MAX; y++) {
                        float sum = 0f;
                        for (int c = InputGen.KOMA_CHANNEL; c < InputGen.TEGOMA_CHANNEL; c++) {
                            sum += inputGen.get(x, y, c);
                        }
                        Assert.assertTrue("1 マスに 1 コマまで", sum <= 1f);
                    }
                }
                count++;
                java.util.List<TableInfo> children = table.createChild();
                if (children.isEmpty()) {
                    break;
                }
                Table next = children.get(random.nextInt(children.size())).table;
                if (next.equals(table)) {
                    break; // WIN
                }
                table = next;
            }
        }
        Assert.assertTrue(500 < count);
    }

    /** 王手とピンのチャネルが、全部のコマの効きを 1 つずつ作って数えた結果と同じか、ランダムな対局の局面で確認する */
    @Test
    public void checkAndPinTest() {
        final java.util.Random random = new java.util.Random(77);
        final InputGen inputGen = new InputGen();
        final int[] found = new int[3];  // 王手、両王手、ピン
        for (int game = 0; game < 150; game++) {
            Table table = new Table(null, 0);
            for (int turn = 0; turn < 200; turn++) {
                inputGen.updateTable(table);
                final Table work = InputGen.normalize(table, Table.createNullTable(), Table.createNullTable());
                for (int side = 0; side <= 1; side++) {
                    final int check = countAttacker(work, side, -1);
                    found[0] += (check == 1) ? 1 : 0;
                    found[1] += (check == 2) ? 1 : 0;
                    for (int pos = 0; pos < 81; pos++) {
                        final byte koma = work.getKoma(pos);
                        // そのコマが無ければ王手をかけるコマが増えるなら、ピンされている
                        final boolean pin = (koma != TableDefine.pNull) && (Table.isSideKoma(koma) == side)
                                && (pos != work.getMyOu(side)) && (check < countAttacker(work, side, pos));
                        found[2] += pin ? 1 : 0;
                        Assert.assertEquals(check * 0.5f + (pin ? 0.25f : 0f),
                                inputGen.get(pos % 9, pos / 9, InputGen.CHECK_CHANNEL + side), 0f);
                    }
                }
                final java.util.List<TableInfo> children = table.createChild();
                if (children.isEmpty()) {
                    break;
                }
                final Table next = children.get(random.nextInt(children.size())).table;
                if (next.equals(table)) {
                    break; // WIN
                }
                table = next;
            }
        }
        Assert.assertTrue(java.util.Arrays.toString(found), (100 < found[0]) && (0 < found[1]) && (100 < found[2]));
    }

    /** 玉に効いている相手のコマを数える (without のコマは無いものとする) */
    private static int countAttacker(Table table, int side, int without) {
        final int king = table.getMyOu(side);
        final long[] space = {~table.occupiedLo(), ~table.occupiedHi() & 0x1FFFFL};
        if (0 <= without) {
            AllBitboard.setBit(space, without);
        }
        final long[] effect = new long[2];
        int count = 0;
        for (int pos = 0; pos < 81; pos++) {
            final byte koma = table.getKoma(pos);
            if ((koma == TableDefine.pNull) || (Table.isSideKoma(koma) == side)) {
                continue;
            }
            AllBitboard.createKomaBitboardEffect(effect, space, 1 - side, koma, pos);
            count += (AllBitboard.getBit(effect, king) != 0) ? 1 : 0;
        }
        return count;
    }

    /** toString() のテスト */
    @Test
    public void toStringTest() {
        InputGen inputGen = new InputGen();
        inputGen.updateTable(new Table(null, 0));
        String s = inputGen.toString();
        String[] lines = s.split("\n");
        // チャネルごとに見出し 1 行 + 盤面 B_MAX 行
        Assert.assertEquals(InputGen.MAX_CHANNEL * (1 + TableDefine.B_MAX), lines.length);
        Assert.assertEquals("Channel=0", lines[0]);
        Assert.assertEquals("Channel=" + (InputGen.MAX_CHANNEL - 1),
                lines[(InputGen.MAX_CHANNEL - 1) * (1 + TableDefine.B_MAX)]);
        // 1 マスあたり 3 文字 ("0.0" など)
        Assert.assertEquals(TableDefine.B_MAX * 3, lines[1].length());
    }

    /** 高速化の前に記録した regressionTest() の値 */
    private static final String GOLDEN_INPUT =
            "f2998cff1f2271ed77ec02c4d8d63c66c97f548d83192c882a8e021841840d0a";

    /**
     * 1 つの InputGen を使い回しても、毎回新しく作った InputGen と同じ入力になる
     * (持ちコマのチャネルは値が変わったときだけ書き直すので、前の局面の値が残らないことを確かめる)
     */
    @Test
    public void reuseSameAsFreshTest() {
        final java.util.List<Table> tables = RegressionHelper.randomTables(20, 120);
        final InputGen reused = new InputGen();
        // 持ちコマが増える順と減る順の両方を通す (後ろから戻る)
        final java.util.List<Table> order = new java.util.ArrayList<>(tables);
        java.util.Collections.reverse(order);
        order.addAll(0, tables);
        for (Table t : order) {
            reused.updateTable(t);
            final InputGen fresh = new InputGen();
            fresh.updateTable(t);
            Assert.assertArrayEquals(fresh.getInput(), reused.getInput(), 0f);
        }
    }

    /**
     * createInputGenKey() が、入力を作ってから局面に戻す場合と同じキーになることを確かめる
     * (getInput() の中身を変えないことと、続けて呼んでも前の局面の影響が残らないことも確かめる)
     */
    @Test
    public void createInputGenKeySameAsInputTest() {
        final InputGen gen = new InputGen();
        final InputGen expect = new InputGen();
        gen.updateTable(new Table(null, 0));
        final float[] before = gen.getInput().clone();
        int gote = 0;
        for (Table t : RegressionHelper.randomTables(40, 120)) {
            gote += t.getSide();
            expect.updateTable(t);
            final TableKey expectKey = new TableKey(expect.get3DToTable());
            Assert.assertEquals(expectKey, gen.createInputGenKey(new TableKey(t)));
            // 左右反転した局面も、同じキーになる
            Assert.assertEquals(expectKey, gen.createInputGenKey(new TableKey(t.flippingHorizontal())));
        }
        Assert.assertTrue(0 < gote);  // 後手番の局面も確かめている
        Assert.assertArrayEquals(before, gen.getInput(), 0f);
    }

    /**
     * 高速化の前後で、評価関数の入力が変わらないことを確かめる
     * (1 つの InputGen を使い回して、前の局面の値が残らないことも確かめる)
     */
    @Test
    public void regressionTest() {
        final java.util.List<Table> tables = RegressionHelper.randomTables(40, 120);
        final InputGen gen = new InputGen();
        final String actual = RegressionHelper.digest(out -> {
            out.writeInt(tables.size());
            for (Table t : tables) {
                gen.updateTable(t);
                final float[] input = gen.getInput();
                for (int i = 0; i < input.length; i++) {
                    final int channel = i % InputGen.MAX_CHANNEL;
                    // 後から足した王手のチャネルは除く (checkAndPinTest() で確かめる)
                    if ((channel < InputGen.CHECK_CHANNEL) || (InputGen.DANGER_CHANNEL <= channel)) {
                        out.writeInt(Float.floatToIntBits(input[i]));
                    }
                }
            }
        });
        Assert.assertEquals(GOLDEN_INPUT, actual);
    }
}
