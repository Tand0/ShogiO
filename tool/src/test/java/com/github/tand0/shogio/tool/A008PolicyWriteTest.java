package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.MoveLabel;
import com.github.tand0.shogio.util.Table;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A008PolicyWrite (Policy の学習データ) のテスト */
public class A008PolicyWriteTest {
    /** 一時フォルダ */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** 金と玉を往復させる棋譜を作る
     * @param black 先手のレートの行 (無ければ空)
     * @param white 後手のレートの行
     * @param end 終局の理由
     * @return 棋譜
     */
    private static String csa(String black, String white, String end) {
        final StringBuilder text = new StringBuilder("V2\n" + black + "\n" + white + "\nPI\n+\n");
        for (int i = 0; i < 11; i++) {
            text.append("+4948KI,T1\r\n-4142KI,T1\r\n+4849KI,T1\r\n-4241KI,T1\r\n");
        }
        return text.append(end).append('\n').toString();
    }

    /** 指定した使い道になる棋譜の名前を探す
     * @param use 使い道
     * @return 名前
     */
    private static String nameOf(A008PolicyWrite.Use use) {
        for (int i = 0; ; i++) {
            final String name = "2026/wdoor+floodgate+a+b+" + i + ".csa";
            if (A008PolicyWrite.useOf(name) == use) {
                return name;
            }
        }
    }

    /** 書いた 1 局面を InputGen の入力に戻すと、元と同じになる */
    @Test
    public void rowTest() {
        Table table = new Table(null, 0);
        for (String te : List.of("+7776FU", "-3334FU", "+8822UM", "-3122GI")) {
            table = new Table(table, Table.changeTeStringToInt(te));  // 持ち駒ができ、先手番に戻る
        }
        final int te = Table.changeTeStringToInt("+0055KA");
        final InputGen gen = new InputGen();
        final byte[] bytes = A008PolicyWrite.toRow(gen, table, te, 4, A008PolicyWrite.Use.VAL);
        Assert.assertNotNull(bytes);
        Assert.assertEquals(A008PolicyWrite.VAL_BYTES, bytes.length);
        final ByteBuffer row = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        gen.updateTable(table);
        final float[] expected = gen.getInput();
        final int[] max = {18, 4, 4, 4, 4, 2, 2};
        final int input = A006DBWrite.INPUT_BYTES;
        for (int p = 0; p < 81; p++) {
            final int at = p * InputGen.MAX_CHANNEL;
            for (int c = 0; c < 28; c++) {
                Assert.assertEquals(expected[at + c], (row.get(p) % InputGen.PACKED_PIN == c + 1) ? 1f : 0f, 0f);
            }
            for (int c = 0; c < 14; c++) {
                Assert.assertEquals(expected[at + 28 + c], row.get(81 + c) / (float) max[c % 7], 1e-6f);
            }
            for (int d = 0; d < 2; d++) {
                Assert.assertEquals(expected[at + 44 + d], row.get(97 + p * 2 + d) * 0.1f, 1e-6f);
            }
        }
        final int answer = new MoveLabel(table).toIndex(te);
        Assert.assertEquals(answer, row.getShort(input));
        Assert.assertEquals(4, row.getShort(input + 2));
        final int count = row.getShort(input + 4);
        Assert.assertEquals(table.createChild().size(), count);
        boolean found = false;
        for (int i = 0; i < A008PolicyWrite.LEGAL_MAX; i++) {
            final int index = row.getShort(input + 6 + i * 2);
            Assert.assertEquals(i < count, 0 <= index);
            found |= index == answer;
        }
        Assert.assertTrue(found);
    }

    /** レートの高い側の手だけを使う。レートの無い棋譜と、時間切れの棋譜は使わない
     * @throws IOException 書き込めない場合 */
    @Test
    public void rateTest() throws IOException {
        final String high = "'black_rate:a+x:3000.0";
        final String low = "'white_rate:b+y:2499.0";
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int count = A008PolicyWrite.writeGame("g.csa", csa(high, low, "%TORYO"), A008PolicyWrite.Use.TRAIN, out);
        Assert.assertTrue(0 < count);
        Assert.assertEquals(count * A008PolicyWrite.TRAIN_BYTES, out.size());
        final ByteBuffer rows = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            Assert.assertEquals("先手の手だけ", 0, rows.getShort(i * A008PolicyWrite.TRAIN_BYTES + A006DBWrite.INPUT_BYTES + 2) % 2);
        }
        for (String text : List.of(csa("", "", "%TORYO"), csa(high, low, "%TIME_UP"), "V2\nPI\n+\n%TORYO\n")) {
            Assert.assertEquals(0, A008PolicyWrite.writeGame("g.csa", text, A008PolicyWrite.Use.TRAIN, out));
        }
    }

    /** 選ぶ手数は毎回同じで、確認用は序盤、中盤、終盤から 1 つずつ */
    @Test
    public void chooseTest() {
        final List<Integer> train = A008PolicyWrite.choose("a", 100, A008PolicyWrite.Use.TRAIN);
        Assert.assertEquals(A008PolicyWrite.POSITIONS, train.size());
        Assert.assertEquals(train, A008PolicyWrite.choose("a", 100, A008PolicyWrite.Use.TRAIN));
        final List<Integer> val = A008PolicyWrite.choose("a", 100, A008PolicyWrite.Use.VAL);
        Assert.assertEquals(3, val.size());
        Assert.assertTrue((val.get(0) < 30) && (30 <= val.get(1)) && (val.get(1) < 60) && (60 <= val.get(2)));
    }

    /** 使うのは floodgate の CSA の棋譜だけ */
    @Test
    public void targetTest() {
        final String name = nameOf(A008PolicyWrite.Use.TRAIN);
        Assert.assertTrue(A008PolicyWrite.isTarget(name, false));
        Assert.assertFalse(A008PolicyWrite.isTarget(name, true));
        Assert.assertFalse(A008PolicyWrite.isTarget(nameOf(A008PolicyWrite.Use.NONE), false));
        for (int i = 0; i < 100; i++) {
            Assert.assertFalse(A008PolicyWrite.isTarget("buoy_self-600-0+" + i + ".csa", false));
        }
    }

    /** 棋譜の割合は、確認用が約 1%、学習用が約 50% */
    @Test
    public void useTest() {
        final int[] counts = new int[3];
        for (int i = 0; i < 20000; i++) {
            counts[A008PolicyWrite.useOf("x/" + i + ".csa").ordinal()]++;
        }
        Assert.assertEquals(200, counts[A008PolicyWrite.Use.VAL.ordinal()], 60);
        Assert.assertEquals(10000, counts[A008PolicyWrite.Use.TRAIN.ordinal()], 400);
    }

    /** zip から 2 つのファイルを作り、2 回目は飛ばす。棋譜が新しくなれば作り直す
     * @throws IOException 読み書きできない場合 */
    @Test
    public void archiveTest() throws IOException {
        final File zip = folder.newFile("w.zip");
        final String text = csa("'black_rate:a:3000", "'white_rate:b:3000", "%TORYO");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip.toPath()))) {
            for (A008PolicyWrite.Use use : A008PolicyWrite.Use.values()) {
                out.putNextEntry(new ZipEntry(nameOf(use)));
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        }
        final Path dir = folder.newFolder("bin").toPath();
        A008PolicyWrite.write(zip, dir, false);
        final Path train = dir.resolve("train_w.bin");
        final Path val = dir.resolve("val_w.bin");
        Assert.assertEquals(A008PolicyWrite.POSITIONS * A008PolicyWrite.TRAIN_BYTES, Files.size(train));
        Assert.assertEquals(2L * A008PolicyWrite.VAL_BYTES, Files.size(val));  // 44 手なので終盤は無い
        try (var files = Files.list(dir)) {
            Assert.assertEquals("作りかけのファイルは残らない", 2, files.count());
        }
        Files.write(train, new byte[0]);
        A008PolicyWrite.write(zip, dir, false);
        Assert.assertEquals("新しければ飛ばす", 0, Files.size(train));
        A008PolicyWrite.write(zip, dir, true);
        Assert.assertNotEquals("形が違えば、新しくても作り直す", 0, Files.size(train));
        Files.write(train, new byte[0]);
        Assert.assertTrue(zip.setLastModified(val.toFile().lastModified() + 10_000));
        A008PolicyWrite.write(zip, dir, false);
        Assert.assertNotEquals("棋譜が新しければ作り直す", 0, Files.size(train));
    }

    /** 形の印が無い (前の形で書いた) フォルダと、印が違うフォルダは、作り直しになる
     * @throws IOException 読み書きできない場合 */
    @Test
    public void isOtherFormatTest() throws IOException {
        // A004_create_policy.py の FORMAT_TEXT と同じ (違うと、Python 側が学習を止める)
        Assert.assertEquals("input=uint8 train=263 val=1465", A008PolicyWrite.format());
        final Path dir = folder.newFolder("format").toPath();
        Assert.assertTrue(A008PolicyWrite.isOtherFormat(dir));
        final Path file = dir.resolve(A008PolicyWrite.FORMAT_FILE);
        Files.writeString(file, A008PolicyWrite.format() + "\n", StandardCharsets.UTF_8);
        Assert.assertFalse(A008PolicyWrite.isOtherFormat(dir));
        Files.writeString(file, "input=float16 train=423 val=1625\n", StandardCharsets.UTF_8);
        Assert.assertTrue(A008PolicyWrite.isOtherFormat(dir));
    }
}
