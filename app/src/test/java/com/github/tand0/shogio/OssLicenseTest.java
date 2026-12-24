package com.github.tand0.shogio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** OSS ライセンスの一覧 (OssLicense) のテスト */
public class OssLicenseTest {

    /** assets のフォルダ (テストは app フォルダで動く) */
    private static final File ASSETS = new File("src/main/assets");

    /** 列を読み分け、空の行と # の行と、列の足りない行は読み飛ばす */
    @Test
    public void parseTest() {
        final List<OssLicense> list = OssLicense.parse(String.join("\n",
                "# コメント",
                "",
                "Guava\tcom.google.guava:guava\tApache License 2.0\tapache-2.0.txt\thttps://github.com/google/guava",
                "列が足りない\ta\tb",
                "Play\tcom.google.android.gms:play-services-basement\tAndroid SDK License\t\thttps://example.com/",
                ""));
        assertEquals(2, list.size());
        assertEquals(new OssLicense("Guava", "com.google.guava:guava", "Apache License 2.0",
                "apache-2.0.txt", "https://github.com/google/guava"), list.get(0));
        assertTrue(list.get(0).hasFile());
        assertFalse("ライセンス本文のファイルが無いもの", list.get(1).hasFile());
    }

    /** Windows の改行でも読める */
    @Test
    public void crlfTest() {
        final List<OssLicense> list = OssLicense.parse("A\tm\tL\tf.txt\tu\r\nB\tm\tL\t\tu\r\n");
        assertEquals(2, list.size());
        assertEquals("u", list.get(0).url());
    }

    /** 本物の一覧: 1 件以上あり、書いてあるライセンス本文のファイルが全部ある
     * @throws IOException 読めない場合 */
    @Test
    public void assetsTest() throws IOException {
        final String text = Files.readString(new File(ASSETS, OssLicense.LIST).toPath(), StandardCharsets.UTF_8);
        final List<OssLicense> list = OssLicense.parse(text);
        assertTrue(list.size() >= 10);
        for (OssLicense x : list) {
            assertFalse(x.name(), x.name().isEmpty());
            assertFalse(x.name(), x.license().isEmpty());
            assertTrue(x.name() + ": " + x.url(), x.url().startsWith("https://"));
            if (x.hasFile()) {
                final File f = new File(ASSETS, OssLicense.DIR + x.file());
                assertTrue(x.name() + ": " + f, f.isFile() && (0 < f.length()));
            }
        }
        // LiteRT (このアプリの推論に使う) は必ず載せる
        assertTrue(list.stream().anyMatch(x -> x.modules().contains("com.google.ai.edge.litert")));
    }
}
