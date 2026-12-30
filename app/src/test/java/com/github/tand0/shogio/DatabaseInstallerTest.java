package com.github.tand0.shogio;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** DatabaseInstaller (定跡のデータベースの取り出し) のテスト */
public class DatabaseInstallerTest {

    /** 内部ストレージの代わり */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** 新しいデータベースの中身 */
    private final byte[] data = new byte[200_000];

    /** 置く場所 (フォルダはまだ無い) */
    private File dest;

    /** 準備 */
    @Before
    public void setUp() {
        new Random(1).nextBytes(data);
        dest = new File(folder.getRoot(), "databases/book.db");
    }

    /** zip を作る
     * @param name 中のファイルの名前
     * @return zip の中身
     * @throws IOException 作れなかった場合
     */
    private byte[] zip(String name) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("other.txt"));
            zip.write(1);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(name));
            zip.write(data);
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    /** フォルダが無くても取り出せること。前のデータベースと書きかけの記録は残らないこと
     * @throws IOException 例外
     */
    @Test
    public void installTest() throws IOException {
        DatabaseInstaller.install(new ByteArrayInputStream(zip("book.db")), dest);
        assertArrayEquals(data, Files.readAllBytes(dest.toPath()));
        //
        data[0]++;
        final File journal = new File(dest.getParentFile(), "book.db-journal");
        assertTrue(journal.createNewFile());
        DatabaseInstaller.install(new ByteArrayInputStream(zip("book.db")), dest);
        assertArrayEquals(data, Files.readAllBytes(dest.toPath()));
        assertFalse(journal.exists());
        assertEquals(1, dest.getParentFile().list().length);
    }

    /** 途中で失敗したら、壊れたデータベースを置かず、前のデータベースを残すこと
     * @throws IOException 例外
     */
    @Test
    public void brokenTest() throws IOException {
        final byte[] all = zip("book.db");
        final byte[] half = Arrays.copyOf(all, all.length / 2);
        assertThrows(IOException.class, () -> DatabaseInstaller.install(new ByteArrayInputStream(half), dest));
        assertFalse(dest.exists());
        assertEquals(0, dest.getParentFile().list().length);
        //
        Files.write(dest.toPath(), new byte[] {1, 2, 3});
        assertThrows(IOException.class, () -> DatabaseInstaller.install(new ByteArrayInputStream(half), dest));
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(dest.toPath()));
        // zip の中に無い
        final byte[] wrong = zip("wrong.db");
        assertThrows(IOException.class, () -> DatabaseInstaller.install(new ByteArrayInputStream(wrong), dest));
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(dest.toPath()));
    }
}
