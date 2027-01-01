package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableInfo;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;

/** A006DBWrite の固定長レコードの出力のテスト */
public class A006DBWriteRecordTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** GZIP のファイルを展開して読む
     * @param file ファイル
     * @return 展開した中身
     * @throws IOException 読めなかった場合
     */
    private static byte[] readGzip(Path file) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            return in.readAllBytes();
        }
    }

    /** レコードの大きさは 入力 + 教師信号 + 重み */
    @Test
    public void recordBytesTest() {
        Assert.assertEquals(81 + 14 + 2 + 81 * 2, A006DBWrite.INPUT_BYTES);  // 駒の番号、持ち駒、王手、利き
        Assert.assertEquals(A006DBWrite.INPUT_BYTES + 8, A006DBWrite.RECORD_BYTES);
    }

    /** 上限の件数ごとにファイルを分け、GZIP で展開するとレコードがそのまま並んでいる */
    @Test
    public void recordWriterTest() throws IOException {
        Path dir = tmp.getRoot().toPath();
        ByteBuffer rec = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        try (A006DBWrite.RecordWriter w = new A006DBWrite.RecordWriter(dir, "train_", 2)) {
            for (int i = 0; i < 5; i++) {
                rec.clear();
                rec.putFloat(i).putFloat(i + 0.5f).putFloat(1.0f);
                w.write(rec.array(), 12);
            }
            Assert.assertEquals(5, w.getCount());
            Assert.assertEquals(3, w.getFileCount());
        }
        Assert.assertEquals(24, readGzip(dir.resolve("train_0000000.gz")).length);
        Assert.assertEquals(24, readGzip(dir.resolve("train_0000001.gz")).length);
        byte[] last = readGzip(dir.resolve("train_0000002.gz"));
        Assert.assertEquals(12, last.length);
        ByteBuffer b = ByteBuffer.wrap(last).order(ByteOrder.LITTLE_ENDIAN);
        Assert.assertEquals(4.0f, b.getFloat(), 0f);
        Assert.assertEquals(4.5f, b.getFloat(), 0f);
        Assert.assertEquals(1.0f, b.getFloat(), 0f);
        Assert.assertFalse(Files.exists(dir.resolve("train_0000003.gz")));
    }

    /** 振り分けはキーだけで決まり、約 1/VALIDATION_BUCKETS が推定用になる */
    @Test
    public void isValidationTest() {
        Random r = new Random(1);
        final int n = 200000;
        int val = 0;
        for (int i = 0; i < n; i++) {
            long[] key = {r.nextLong(), r.nextLong(), r.nextLong(), r.nextLong()};
            boolean v = A006DBWrite.isValidation(key);
            Assert.assertEquals(v, A006DBWrite.isValidation(key.clone()));
            if (v) {
                val++;
            }
        }
        final double expected = (double) n / A006DBWrite.VALIDATION_BUCKETS;
        Assert.assertEquals(expected, val, expected * 0.05);
        //
        // 1 ビットだけ違うキー (よく似た局面) でも偏らない
        int near = 0;
        for (int i = 0; i < n; i++) {
            if (A006DBWrite.isValidation(new long[] {i, 0, 0, 0})) {
                near++;
            }
        }
        Assert.assertEquals(expected, near, expected * 0.05);
    }

    /** count.json の中身 */
    @Test
    public void countJsonTest() {
        Assert.assertEquals("{\"record_bytes\": " + A006DBWrite.RECORD_BYTES + ", \"input_dtype\": \"uint8\""
                        + ", \"channel_max\": " + InputGen.MAX_CHANNEL + ", \"train\": 10, \"val\": 2}\n",
                A006DBWrite.toCountJson(10, 2));
    }

    /** 入力の値は float16 にしても誤差が小さい (0、1、利きの数 × 0.1、持ち駒の枚数 / 最大枚数) */
    @Test
    public void float16PrecisionTest() {
        for (int den : new int[] {2, 4, 18}) {
            for (int num = 0; num <= den; num++) {
                final float v = (float) num / den;
                Assert.assertEquals(v, Float.float16ToFloat(Float.floatToFloat16(v)), 0.0003f);
            }
        }
        for (int n = 0; n <= 20; n++) {
            final float v = n * 0.1f;
            Assert.assertEquals(v, Float.float16ToFloat(Float.floatToFloat16(v)), 0.001f);
        }
        Assert.assertEquals(1.0f, Float.float16ToFloat(Float.floatToFloat16(1.0f)), 0f);
        Assert.assertEquals(0.0f, Float.float16ToFloat(Float.floatToFloat16(0.0f)), 0f);
    }

    /** 作り直すときは、このクラスのファイルと古い形式の zip を消してフォルダも消す */
    @Test
    public void cleanSaveDirTest() throws IOException {
        Path dir = tmp.newFolder("bin_mytable_total").toPath();
        for (String name : new String[] {"train_0000000.gz", "val_0000000.gz", "count.json",
                "inp_0000000.zip", "out_0000000.zip", "wgt_0131072.zip"}) {
            Files.writeString(dir.resolve(name), "x");
        }
        A006DBWrite.cleanSaveDir(dir);
        Assert.assertFalse(Files.exists(dir));
    }

    /** 知らないファイルは消さずに例外にする */
    @Test
    public void cleanSaveDirKeepsUnknownTest() throws IOException {
        Path dir = tmp.newFolder("bin_mytable_small").toPath();
        Files.writeString(dir.resolve("train_0000000.gz"), "x");
        Files.writeString(dir.resolve("memo.txt"), "x");
        try {
            A006DBWrite.cleanSaveDir(dir);
            Assert.fail();
        } catch (DirectoryNotEmptyException e) {
            // OK
        }
        Assert.assertTrue(Files.exists(dir.resolve("memo.txt")));
        Assert.assertFalse(Files.exists(dir.resolve("train_0000000.gz")));
    }

    /** 圧縮レベルを変えても、ふつうの gzip として元のとおりに読める。レベル 1 はレベル 6 より大きいが、圧縮はされる */
    @Test
    public void gzipLevelTest() throws IOException {
        final byte[] data = new byte[200_000];
        final Random rnd = new Random(1);
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) ((rnd.nextInt(8) == 0) ? rnd.nextInt(4) : 0);  // 学習データのように 0 が多い
        }
        final int[] sizes = new int[2];
        final int[] levels = {java.util.zip.Deflater.BEST_SPEED, 6};
        for (int i = 0; i < levels.length; i++) {
            final java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            try (java.util.zip.GZIPOutputStream out = A006DBWrite.newGzip(bo, 1 << 16, levels[i])) {
                out.write(data);
            }
            sizes[i] = bo.size();
            try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(bo.toByteArray()))) {
                Assert.assertArrayEquals(data, in.readAllBytes());
            }
        }
        Assert.assertEquals(java.util.zip.Deflater.BEST_SPEED, A006DBWrite.GZIP_LEVEL);
        Assert.assertTrue("level1=" + sizes[0] + " level6=" + sizes[1], sizes[1] < sizes[0]);
        Assert.assertTrue("level1=" + sizes[0], sizes[0] < data.length / 2);
    }

    /** 詰めた入力を戻すと、InputGen の入力と同じになる (float16 で比べる。学習で使う精度) */
    @Test
    public void packTest() {
        final int[] handMax = {18, 4, 4, 4, 4, 2, 2};
        final Random random = new Random(5);
        final InputGen inputGen = new InputGen();
        final ByteBuffer row = ByteBuffer.allocate(A006DBWrite.RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        int hands = 0;
        for (int game = 0; game < 20; game++) {
            Table table = new Table(null, 0);
            for (int turn = 0; turn < 150; turn++) {
                inputGen.updateTable(table);
                final float[] input = inputGen.getInput();
                row.clear();
                inputGen.pack(table, row.array());  // 前の局面の中身が残っていても、消して書く
                row.position(A006DBWrite.INPUT_BYTES);
                Assert.assertEquals(A006DBWrite.INPUT_BYTES, row.position());
                for (int p = 0; p < 81; p++) {
                    for (int c = 0; c < InputGen.MAX_CHANNEL; c++) {
                        final float value;
                        if (c < InputGen.TEGOMA_CHANNEL) {
                            value = (row.get(p) % InputGen.PACKED_PIN == c + 1) ? 1f : 0f;
                        } else if (c < InputGen.CHECK_CHANNEL) {
                            final int i = c - InputGen.TEGOMA_CHANNEL;
                            value = (float) row.get(81 + i) / handMax[i % 7];
                            hands += row.get(81 + i);
                        } else if (c < InputGen.DANGER_CHANNEL) {
                            final int side = c - InputGen.CHECK_CHANNEL;
                            final boolean pin = (InputGen.PACKED_PIN <= row.get(p))
                                    && ((14 < row.get(p) % InputGen.PACKED_PIN) == (side == 1));
                            value = row.get(81 + 14 + side) * 0.5f + (pin ? 0.25f : 0f);
                        } else {
                            value = row.get(81 + 14 + 2 + p * 2 + c - InputGen.DANGER_CHANNEL) * 0.1f;
                        }
                        Assert.assertEquals(Float.floatToFloat16(input[p * InputGen.MAX_CHANNEL + c]),
                                Float.floatToFloat16(value));
                    }
                }
                final List<TableInfo> children = new ArrayList<>(table.createChild());
                if (children.isEmpty()) {
                    break;
                }
                table = children.get(random.nextInt(children.size())).table;
            }
        }
        Assert.assertTrue(0 < hands);
    }

    /** レコードの形が違う学習データは作り直す */
    @Test
    public void isOtherFormatTest() throws IOException {
        final Path dir = tmp.newFolder("bin_format").toPath();
        Assert.assertFalse(A006DBWrite.isOtherFormat(dir));  // 無ければ、どのみち作る
        final Path count = dir.resolve(A006DBWrite.COUNT_FILE);
        Files.writeString(count, A006DBWrite.toCountJson(10, 2));
        Assert.assertFalse(A006DBWrite.isOtherFormat(dir));
        Files.writeString(count, "{\"record_bytes\": 7136, \"input_dtype\": \"float16\", \"channel_max\": 44, \"train\": 10, \"val\": 2}\n");
        Assert.assertTrue(A006DBWrite.isOtherFormat(dir));
    }
}
