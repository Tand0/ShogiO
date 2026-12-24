package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** A001DBCreate.selectTargets() (読み込む棋譜のファイルを選ぶ) のテスト */
public class A001SelectTargetsTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** まだ無いファイル (C000All で後から作る棋譜) は、知らせるだけで飛ばす (例外にしない) */
    @Test
    public void missingFileIsSkippedTest() throws Exception {
        final File a = tmp.newFile("wdoor2026.7z");
        final File b = tmp.newFile("book.zip");
        final String missing = new File(tmp.getRoot(), "self_kifu.zip").getPath();
        final PrintStream saved = System.out;
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final List<String> result;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            result = A001DBCreate.selectTargets(List.of(a.getPath(), " " + missing + " ", b.getPath(), "none"));
        } finally {
            System.setOut(saved);
        }
        Assert.assertEquals(List.of(a.getPath(), b.getPath()), result);
        final String log = out.toString(StandardCharsets.UTF_8);
        Assert.assertTrue(log, log.contains("not found (skip) f=" + missing));
        Assert.assertTrue(log, log.contains("skipping f=none"));
    }
}
