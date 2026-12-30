package com.github.tand0.shogio;

import com.github.tand0.shogio.util.MainDatabase;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.Assert.assertEquals;

/** 定跡を差し替えたときに、MainDatabaseHelper.DATABASE_VERSION の上げ忘れを見つけるテスト */
public class DatabaseVersionTest {

    /** 下の SHA256 の定跡を入れたときの DATABASE_VERSION */
    private static final int VERSION = 23;

    /** VERSION のときの定跡 (assets の zip) の SHA-256 */
    private static final String SHA256 = "aa62330f2262d46c382b39b5fb447d678666166c459bc09934efdb445f5a691d";

    /** 定跡とバージョンの組が、ここに書いたものと同じこと
     * @throws Exception 例外
     */
    @Test
    public void versionTest() throws Exception {
        final byte[] zip = Files.readAllBytes(Path.of("src/main/assets", MainDatabase.DATABASE_ZIP_NAME));
        assertEquals("定跡が変わりました。MainDatabaseHelper.DATABASE_VERSION を 1 つ上げて、"
                        + "このテストの VERSION と SHA256 も書き換えてください",
                VERSION + " " + SHA256,
                MainDatabaseHelper.DATABASE_VERSION + " "
                        + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip)));
    }
}
