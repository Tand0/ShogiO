package com.github.tand0.shogio;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 定跡のデータベースを zip から取り出して、使う場所に置く */
final class DatabaseInstaller {

    /** 取り出している途中のファイルに付ける名前 */
    static final String TEMP_SUFFIX = ".tmp";

    /** インスタンスは作らない */
    private DatabaseInstaller() {
    }

    /** zip から取り出して置き換える。
     * 途中で止まっても壊れたデータベースを使わないように、別の名前で取り出し、全部できてから置き換える
     * @param stream zip のストリーム
     * @param dest 置く場所 (zip の中の同じ名前のファイルを取り出す)
     * @throws IOException 取り出せなかった場合 (dest は元のまま)
     */
    static void install(InputStream stream, File dest) throws IOException {
        final Path parent = dest.getAbsoluteFile().toPath().getParent();
        Files.createDirectories(parent);
        final Path temp = parent.resolve(dest.getName() + TEMP_SUFFIX);
        try {
            extract(stream, dest.getName(), temp);
            // 前のデータベースの書きかけの記録が残っていると、新しいほうに当てられて壊れる
            for (String suffix : new String[] {"-journal", "-wal", "-shm"}) {
                Files.deleteIfExists(parent.resolve(dest.getName() + suffix));
            }
            Files.move(temp, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** zip の中のファイルを 1 つ取り出す
     * @param stream zip のストリーム
     * @param name zip の中の名前
     * @param temp 書き込む先
     * @throws IOException 読み書きに失敗した場合や、zip の中に無い場合
     */
    private static void extract(InputStream stream, String name, Path temp) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(stream)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equals(name)) {
                    Files.copy(zip, temp, StandardCopyOption.REPLACE_EXISTING);
                    zip.closeEntry();
                    return;
                }
            }
        }
        throw new IOException("not found in zip: " + name);
    }
}
