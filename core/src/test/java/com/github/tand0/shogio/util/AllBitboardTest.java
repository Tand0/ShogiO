package com.github.tand0.shogio.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Assert;
import org.junit.Test;

/** 全てのビットテーブルのテスト */
public class AllBitboardTest {
    /** コンストラクタのテスト */
    @Test
    public void testConstructor() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        Assert.assertNotNull(a);
    }
    /** クリアのテスト */
    @Test
    public void testClear() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        Assert.assertNotNull(a);
        //
        a.clear(table); // エラーなく呼び出せるか？
    }
    /** GetBitboard のテスト */
    @Test
    public void testGetBitboard() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        Assert.assertNotNull(a);
        //
        long[] result = new long[2];
        long[] expected = new long[2];
        //
        table.getBitboard(result, 0);
        expected[0] = 0b0111111111000000000000000000000000000000000000000000000000000000L;
        expected[1] = 0b11111111101000001L;
        Assert.assertArrayEquals(expected, result);
        //
        table.getBitboard(result, 1);
        expected[0] = 0b111111111010000010111111111L;
        expected[1] = 0L;
        Assert.assertArrayEquals(expected, result);
    }

    /** get bitのテスト */
    @Test
    public void testGetBit() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        long[] spaceX = a.getSpaceBitboard();
        long data;
        data = AllBitboard.getBit(spaceX,82);
        Assert.assertEquals(0, data);
        data = AllBitboard.getBit(spaceX,-1);
        Assert.assertEquals(0, data);
        data = AllBitboard.getBit(spaceX,130);
        Assert.assertEquals(0, data);
    }

    /** getEffect のテスト */
    @Test
    public void testGetEffect() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        Assert.assertNotNull(a);
        //
        long[] result;
        long[] expected = new long[2];
        //
        result = a.getEffect(0);
        expected[0] = 0b1101000111111111111000000000000000000000000000000000000000000000L;
        expected[1] = 0b10111111011111111L;
        Assert.assertArrayEquals(expected, result);
        //
        result = a.getEffect(1);
        expected[0] = 0b111111111111000101111111111011111101L;
        expected[1] = 0L;
        Assert.assertArrayEquals(expected, result);
    }
    /**
     * 王手の効きを乗せるテスト
     */
    @Test
    public void testGetEffectOute() {
        Table table = new Table(null, 0);
        table.moveKoma(TableDefine.pB, 7,7, 2, 2); // 無理やり王手
        table.setSide(0);  // 先手番に戻す
        //
        AllBitboard a = new AllBitboard(table);
        Assert.assertNotNull(a);
        //
        long[] result;
        long[] expected;
        //
        a.clear(table);
        result = a.getEffectOute(0);
        expected = createTargetBitboard(
                0b000000000,
                0b000001000,
                0b000000100,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000);
        Assert.assertArrayEquals(expected, result);
        //
        a.clear(table);
        result = a.getEffectOute(1);
        expected = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000);
        Assert.assertArrayEquals(expected, result);
        //
        Assert.assertEquals(1, a.getEffectNum(0));
        Assert.assertEquals(0, a.getEffectNum(1));
        //
        table.moveKoma(TableDefine.pR, 1,7, 4, 2); // 無理やり王手
        table.setSide(0);  // 先手番に戻す
        a.clear(table);  // 動いたので一旦消す
        Assert.assertEquals(2, a.getEffectNum(0));
        Assert.assertEquals(0, a.getEffectNum(1));
    }

    /**
     * ビットのテスト
     */
    @Test
    public void testBit() {
        long[] target = new long[2];
        int pos;
        //
        pos = 0;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setBit(target,pos);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 1;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setBit(target,pos);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 63;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setBit(target,pos);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 64;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setBit(target,pos);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 80;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setBit(target,pos);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        target[0] = 0L;
        target[1] = 0L;
        //
        pos = 0;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,1);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 1;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,1);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 63;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,1);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 64;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,1);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        pos = 80;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,1);
        Assert.assertEquals(1, AllBitboard.getBit(target,pos));
        //
        target[0] = 0L;
        target[1] = 0L;
        //
        pos = 0;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,0);
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        //
        pos = 1;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,0);
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        //
        pos = 63;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,0);
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        //
        pos = 64;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,0);
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        //
        pos = 80;
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        AllBitboard.setOrBit(target, pos,0);
        Assert.assertEquals(0, AllBitboard.getBit(target,pos));
        //
    }

    /**
     * shiftBit()のテスト
     */
    @Test
    public void testShiftBit() {
        long[] target = new long[2];
        Table table = new Table(null, 0);
        long low = 0b1111111111111111111111111111111111111111111111111111111111111111L;
        long hi = 0b11111111111111111L;
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, -123);
        Assert.assertEquals(0, target[0]);
        Assert.assertEquals(0, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, -82);
        Assert.assertEquals(0, target[0]);
        Assert.assertEquals(0, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, -81);
        Assert.assertEquals(0, target[0]);
        Assert.assertEquals(0, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, +81);
        Assert.assertEquals(0, target[0]);
        Assert.assertEquals(0, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, -80);
        Assert.assertEquals(1L, target[0]);
        Assert.assertEquals(0L, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, +80);
        Assert.assertEquals(0L, target[0]);
        Assert.assertEquals(0b10000000000000000L, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, 0);
        Assert.assertEquals(low, target[0]);
        Assert.assertEquals(hi, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, 64);
        Assert.assertEquals(0, target[0]);
        Assert.assertEquals(hi, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, 63);
        Assert.assertEquals(low << 63, target[0]);
        Assert.assertEquals(((hi << 1) & 0x1FFFFL) + 1L, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, -64);
        Assert.assertEquals(hi, target[0]);
        Assert.assertEquals(0, target[1]);
        //
        target[0] = low;
        target[1] = hi;
        AllBitboard.shiftBit(target, -63);
        Assert.assertEquals(0x3FFFFL, target[0]);
        Assert.assertEquals(0, target[1]);
        //
        target[0] = ~(table.occupiedLo());
        target[1] = ~(table.occupiedHi());
        target[1] = target[1] & 0x1FFFFL;  // 空白マスを作る
        //
        Assert.assertEquals(
                0b1000000000111111111111111111111111111000000000101111101000000000L,
                target[0]);
        Assert.assertEquals(
                0b10111110L,
                target[1]);
        AllBitboard.shiftBit(target, -9);
        Assert.assertEquals(
                0b0101111101000000000111111111111111111111111111000000000101111101L,
                target[0]);
        Assert.assertEquals(
                0L,
                target[1]);
    }

    /**
     * koma 用のbitboardを取得する
     */
    @Test
    public void testGetKomaBitboard() {
        Table table = new Table(null, 0);
        table.moveKoma(TableDefine.pB,7,7, 8,7);
        table.setSide(0);
        table.moveKoma(TableDefine.pP,7,6, 7,5);
        table.setSide(0);
        AllBitboard a = new AllBitboard(table);
        //
        final long[] space = a.getSpaceBitboard();
        long[] result = a.createKomaBitboard(space, 0, TableDefine.pP, 0, 6);
        long[] target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000001,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        result = a.createKomaBitboard(space, 0, TableDefine.pR, 1, 7);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b011111101, // 角を一つ左にずらしているのでこれであっている
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        result = a.createKomaBitboard(space, 0, TableDefine.pB, 8, 7); // 角は上でズラした
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000001000,
                0b000010000,
                0b000100000,
                0b001000000,
                0b010000000,
                0b000000000, // 角を一つ左にずらしているのでこれであっている
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        result = a.createKomaBitboard(
                space, 0, Table.addNariKoma(TableDefine.pB), 8, 7); // 角は上でズラした
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000001000,
                0b000010000,
                0b000100000,
                0b001000000,
                0b010000000,
                0b010000000, // 角を一つ左にずらしているのでこれであっている
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        result = a.createKomaBitboard(space, 1, TableDefine.pL, 0, 0);
        target = createTargetBitboard(
                0b000000000,
                0b000000001,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        result = a.createKomaBitboard(space, 0, TableDefine.pK, 4, 8);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000111000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
    }
    /**
     * koma 用のbitboardを取得する
     */
    @Test
    public void testGetKomaBitboardEffect() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        long[] target;
        long[] result;
        final long[] space = a.getSpaceBitboard();
        result = a.createKomaBitboardEffect(space, 1, TableDefine.ps, 2, 0);
        target = createTargetBitboard(
                0b000000000,
                0b000001110,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pK, 4, 8);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000111000,
                0b000101000
        );
        Assert.assertArrayEquals(target, result);
        //
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pK, 3 + 8*TableDefine.B_MAX);
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pK, 3, 8);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000011100,
                0b000010100
        );
        Assert.assertArrayEquals(target, result);
        //
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pK, 2+ 8*TableDefine.B_MAX);
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pK, 2, 8);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000001110,
                0b000001010
        );
        Assert.assertArrayEquals(target, result);
        //
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pK, 1 + 8*TableDefine.B_MAX);
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pK, 1, 8);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000111,
                0b000000101
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pK, 8*TableDefine.B_MAX);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pK, 0, 8);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000011,
                0b000000010
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pG, 4 + 4*TableDefine.B_MAX);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pG, 4, 4);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000111000,
                0b000101000,
                0b000010000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pG, 4);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pG, 4, 0);
        target = createTargetBitboard(
                0b000101000,
                0b000010000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pG, 6);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pG, 6, 0);
        target = createTargetBitboard(
                0b010100000,
                0b001000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pG, 7);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pG, 7, 0);
        target = createTargetBitboard(
                0b101000000,
                0b010000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(TableDefine.pG, 8);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(space, 0, TableDefine.pG, 8, 0);
        target = createTargetBitboard(
                0b010000000,
                0b100000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);
        //
        table = Table.createNullTable();
        table.setKoma(Table.addNariKoma(TableDefine.pS), 4 + 4*TableDefine.B_MAX);
        a.clear(table); // 初期化
        result = a.createKomaBitboardEffect(
                space, 0, Table.addNariKoma(TableDefine.pS), 4, 4);
        target = createTargetBitboard(
                0b000000000,
                0b000000000,
                0b000000000,
                0b000111000,
                0b000101000,
                0b000010000,
                0b000000000,
                0b000000000,
                0b000000000
        );
        Assert.assertArrayEquals(target, result);

    }
    public long[] createTargetBitboard(long... x) {
        long[] result = new long[2];
        int y = 0;
        for (long xx : x) {
            for (int i = 0 ; i < TableDefine.B_MAX ; i++) {
                AllBitboard.setOrBit(result, y*TableDefine.B_MAX+ i,(xx>>>i) &0b1L);
            }
            y++;
        }
        return result;
    }

    /** getBitBoardNext のテスト */
    @Test
    public void testGetBitBoardNext() {
        long[] b = new long[2];
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, -1));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 0));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 1));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 63));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 64));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 65));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 66));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 80));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 81));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 82));
        b[0] = 1L;
        Assert.assertEquals(0, AllBitboard.getBitBoardNext(b, -1));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 0));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 1));
        Assert.assertEquals(81, AllBitboard.getBitBoardNext(b, 1));
        b[0] = 1L;
        b[1] = 0b10000000000000000L;
        Assert.assertEquals(0, AllBitboard.getBitBoardNext(b, -1));
        Assert.assertEquals(80, AllBitboard.getBitBoardNext(b, 0));
        Assert.assertEquals(80, AllBitboard.getBitBoardNext(b, 1));
        Assert.assertEquals(80, AllBitboard.getBitBoardNext(b, 1));
        b[0] = 0;
        b[1] = 0b1000000000000000L;
        Assert.assertEquals(79, AllBitboard.getBitBoardNext(b, -1));
        Assert.assertEquals(79, AllBitboard.getBitBoardNext(b, 0));
        Assert.assertEquals(79, AllBitboard.getBitBoardNext(b, 1));
        Assert.assertEquals(79, AllBitboard.getBitBoardNext(b, 63));
        Assert.assertEquals(79, AllBitboard.getBitBoardNext(b, 64));
        Assert.assertEquals(79, AllBitboard.getBitBoardNext(b, 65));
    }

    /** toString(String, long[]) のテスト */
    @Test
    public void testToStringPart() {
        AllBitboard a = new AllBitboard(new Table(null, 0));
        Assert.assertEquals("", a.toString("key=", null));
        // value[1] は 17 桁、value[0] は 64 桁の2進数で、改行で終わる
        Assert.assertEquals("key=" + "0".repeat(17) + "0".repeat(63) + "1\n",
                a.toString("key=", new long[]{1L, 0L}));
        Assert.assertEquals("key=" + "0".repeat(16) + "1" + "1" + "0".repeat(63) + "\n",
                a.toString("key=", new long[]{Long.MIN_VALUE, 1L}));
    }

    /** toString() のテスト */
    @Test
    public void testToString() {
        Table table = new Table(null, 0);
        AllBitboard a = new AllBitboard(table);
        // 未生成の bitboard は表示しない
        Assert.assertEquals(table.toString(), a.toString());
        //
        a.getEffect(0); // 生成する
        a.getEffect(1);
        String s = a.toString();
        Assert.assertTrue(s.startsWith(table.toString()));
        Assert.assertTrue(s.contains("effectBitboard[0]="));
        Assert.assertTrue(s.contains("effectOuteKoma[0]="));
        Assert.assertTrue(s.contains("effectOuteBit [0]="));
        Assert.assertTrue(s.contains("effectBitboard[1]="));
        Assert.assertTrue(s.contains("effectOuteKoma[1]="));
        Assert.assertTrue(s.contains("effectOuteBit [1]="));
    }

    /** clear() で別の局面にしたら、空白盤も作り直される */
    @Test
    public void testClearResetsSpace() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(t1, Table.changeTeStringToInt("+7776FU"));
        AllBitboard a = new AllBitboard(t1);
        a.getSpaceBitboard();
        a.getEffect(0);
        a.clear(t2);
        AllBitboard fresh = new AllBitboard(t2);
        Assert.assertArrayEquals(fresh.getSpaceBitboard(), a.getSpaceBitboard());
        Assert.assertArrayEquals(fresh.getEffect(0), a.getEffect(0));
        Assert.assertArrayEquals(fresh.getEffect(1), a.getEffect(1));
    }

    /** isAttacked() / isKingAttacked() が全ての効きを作る checkSelfMate() と一致する */
    @Test
    public void testIsAttackedMatchesCheckSelfMate() {
        int checked = 0;
        for (int seed = 0; seed < 500; seed++) {
            Table t = TableTest.randomPosition(seed, 10 + (seed % 120));
            for (int side = 0; side < 2; side++) {
                boolean expected = t.checkSelfMate(side, new AllBitboard(t));
                checked += expected ? 1 : 0;
                String msg = "seed=" + seed + " side=" + side;
                Assert.assertEquals(msg, expected,
                        AllBitboard.isAttacked(t, t.getMyOu(side), 1 - side));
                Assert.assertEquals(msg, expected, new AllBitboard(t).isKingAttacked(side));
                // 効きを先に作った場合も同じ
                AllBitboard a = new AllBitboard(t);
                a.getEffect(1 - side);
                Assert.assertEquals(msg, expected, a.isKingAttacked(side));
            }
        }
        Assert.assertTrue("王手の局面も含まれていること", checked > 0);
        Assert.assertFalse(AllBitboard.isAttacked(new Table(null, 0), -1, 0));
        Assert.assertFalse(AllBitboard.isAttacked(new Table(null, 0), 81, 0));
    }

    /** clear() で王手のキャッシュも消える */
    @Test
    public void testClearResetsKingAttacked() {
        // 王手が掛かっている局面を探す
        Table t1 = null;
        for (int seed = 0; t1 == null; seed++) {
            Table t = TableTest.randomPosition(seed, 10 + (seed % 120));
            if (t.checkSelfMate(t.getSide(), new AllBitboard(t))) {
                t1 = t;
            }
        }
        Table t2 = new Table(null, 0);
        AllBitboard a = new AllBitboard(t1);
        Assert.assertTrue(a.isKingAttacked(t1.getSide()));
        a.clear(t2);
        Assert.assertFalse(a.isKingAttacked(0));
        Assert.assertFalse(a.isKingAttacked(1));
    }

    /** 走りの効きを、1マスずつ進める素朴な実装と比べる */
    @Test
    public void testSlidingEffectMatchesNaive() {
        final int[][] rook = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        final int[][] bishop = {{1, -1}, {1, 1}, {-1, -1}, {-1, 1}};
        final int[][] up = {{0, -1}};
        final int[][] down = {{0, 1}};
        final int[][] none = {};
        final byte ryu = Table.addNariKoma(TableDefine.pR);
        final byte uma = Table.addNariKoma(TableDefine.pB);
        AllBitboard a = new AllBitboard(new Table(null, 0));
        java.util.Random rand = new java.util.Random(1);
        for (int n = 0; n < 300; n++) {
            // ランダムな空白盤 (およそ 2/3 が空白)
            long[] space = {rand.nextLong() | rand.nextLong(), (rand.nextLong() | rand.nextLong()) & 0x1FFFFL};
            for (int pos = 0; pos < 81; pos++) {
                int x = pos % 9;
                int y = pos / 9;
                for (int side = 0; side < 2; side++) {
                    assertNaive(a, space, side, TableDefine.pL, x, y, side == 0 ? up : down, none);
                    assertNaive(a, space, side, TableDefine.pR, x, y, rook, none);
                    assertNaive(a, space, side, TableDefine.pB, x, y, bishop, none);
                    assertNaive(a, space, side, ryu, x, y, rook, bishop);
                    assertNaive(a, space, side, uma, x, y, bishop, rook);
                }
            }
        }
    }

    /**
     * 素朴な実装との比較
     * @param slides 走る方向
     * @param steps 1マスだけ進める方向
     */
    private static void assertNaive(AllBitboard a, long[] space, int side, byte koma,
                                    int x, int y, int[][] slides, int[][] steps) {
        long[] expected = new long[2];
        for (int[] d : slides) {
            for (int xx = x + d[0], yy = y + d[1];
                 (0 <= xx) && (xx < 9) && (0 <= yy) && (yy < 9);
                 xx += d[0], yy += d[1]) {
                AllBitboard.setBit(expected, yy * 9 + xx);
                if (AllBitboard.getBit(space, yy * 9 + xx) == 0) {
                    break; // コマに当たったらそこまで
                }
            }
        }
        for (int[] d : steps) {
            int xx = x + d[0];
            int yy = y + d[1];
            if ((0 <= xx) && (xx < 9) && (0 <= yy) && (yy < 9)) {
                AllBitboard.setBit(expected, yy * 9 + xx);
            }
        }
        Assert.assertArrayEquals("koma=" + koma + " side=" + side + " x=" + x + " y=" + y,
                expected, a.createKomaBitboardEffect(space, side, koma, x, y));
    }

    // ---------------------------------------------------------------- 旧 AllBitboardAttackTest
    /*
     * AllBitboard.isAttacked (表引きで効きを判定する) のテスト。
     * 全てのコマの効きを作って調べる素朴な判定と、結果が一致することを確かめる。
     */

    /** 素朴な判定: bySide の全てのコマの効きを作り、sq に効いているか
     * @param t 局面テーブル
     * @param sq 調べるマス
     * @param bySide 効きを持つ側の手番
     * @return 効いていれば true
     */
    static boolean naiveAttacked(Table t, int sq, int bySide) {
        long[] space = new long[2];
        t.occupiedBoard(space);
        AllBitboard.notBit(space);
        long[] w = new long[2];
        for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
            byte koma = t.getKoma(pos);
            if ((koma == TableDefine.pNull) || (Table.isSideKoma(koma) != bySide)) {
                continue;
            }
            AllBitboard.createKomaBitboardEffect(w, space, bySide, koma, pos);
            if (AllBitboard.getBit(w, sq) != 0) {
                return true;
            }
        }
        return false;
    }

    /** ランダムな局面の全てのマスで、isAttacked が素朴な判定と一致する */
    @Test
    public void testRandomEquivalence() {
        int attacked = 0;
        int count = 0;
        for (long seed = 1; seed <= 300; seed++) {
            Table t = TableTest.randomPosition(seed, (int) (seed % 150) + 1);
            for (int bySide = 0; bySide <= 1; bySide++) {
                for (int sq = 0; sq < TableDefine.B_MAX * TableDefine.B_MAX; sq++) {
                    boolean expected = naiveAttacked(t, sq, bySide);
                    assertEquals("seed=" + seed + " sq=" + sq + " bySide=" + bySide + "\n" + t,
                            expected, AllBitboard.isAttacked(t, sq, bySide));
                    count++;
                    if (expected) {
                        attacked++;
                    }
                }
            }
        }
        assertTrue("効いているマスが少なすぎる: " + attacked + "/" + count, 1000 < attacked);
    }

    /** 香の向き、成香、竜の斜め、馬の縦横、桂の向きを確かめる */
    @Test
    public void testPieces() {
        // 後手の香 5一: 5二～5八 に効く。先手の香 1九: 1八～1一 に効く (後ろには効かない)
        Table t = new Table("sfen 4l3k/9/9/9/9/9/9/9/K7L b - 1");
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 8), 1));
        assertEquals(false, AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 1), 1));
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(1, 2), 0));
        // 後手の成香 5一: 金と同じ動きなので 5三には効かない
        t = new Table("sfen 4+l3k/9/9/9/9/9/9/9/K8 b - 1");
        assertEquals(false, AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 3), 1));
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 2), 1));
        // 先手の竜 5五: 斜めは隣だけ。先手の馬 5五 (別局面): 縦横は隣だけ
        t = new Table("sfen 8k/9/9/9/4+R4/9/9/9/K8 b - 1");
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(4, 4), 0));
        assertEquals(false, AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(3, 3), 0));
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 1), 0));
        t = new Table("sfen 8k/9/9/9/4+B4/9/9/9/K8 b - 1");
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 4), 0));
        assertEquals(false, AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(5, 3), 0));
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(1, 1), 0));
        // 先手の桂 5五: 4三と6三に効く。後手の桂 5五: 4七と6七に効く。成桂は跳べない
        t = new Table("sfen 8k/9/9/9/4N4/9/9/9/K8 b - 1");
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(4, 3), 0));
        assertEquals(false, AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(4, 7), 0));
        t = new Table("sfen 8k/9/9/9/4n4/9/9/9/K8 b - 1");
        assertTrue(AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(6, 7), 1));
        t = new Table("sfen 8k/9/9/9/4+N4/9/9/9/K8 b - 1");
        assertEquals(false, AllBitboard.isAttacked(t, AllBitboardTestUtil.pos(4, 3), 0));
    }

    /** テスト用の位置の変換 */
    static final class AllBitboardTestUtil {
        /** コンストラクタ (使わない) */
        private AllBitboardTestUtil() {
        }

        /** 筋と段を盤面の位置にする
         * @param suji 筋 (1～9)
         * @param dan 段 (1～9)
         * @return 盤面の位置 (x + y * B_MAX)
         */
        static int pos(int suji, int dan) {
            return (suji - 1) + (dan - 1) * TableDefine.B_MAX;
        }
    }
}
