package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

/** A004DBSearch を Windows から WSL で動かす部分のテスト */
public class A004DBSearchWslTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** wsl.exe で run_search.sh に引数をそのまま渡す */
    @Test
    public void wslCommandTest() {
        List<String> command = A004DBSearch.buildWslCommand(new String[] {"limit=10", "threads=4"});
        Assert.assertEquals(
                List.of("wsl.exe", "-e", "bash", "./tool/src/run_search.sh", "limit=10", "threads=4"),
                command);
        Assert.assertEquals(List.of("wsl.exe", "-e", "bash", "./tool/src/run_search.sh"),
                A004DBSearch.buildWslCommand(new String[0]));
    }

    /** jar を作る Gradle のコマンド */
    @Test
    public void gradleCommandTest() {
        File root = tmp.getRoot();
        Assert.assertEquals(List.of("cmd.exe", "/c", new File(root, "gradlew.bat").getAbsolutePath(),
                        ":tool:copyRuntimeLibs", "-q"),
                A004DBSearch.buildGradleCommand(root));
    }

    /** モデルが無い場合は、jar も作らず WSL も呼ばずに終わる (例外にしない) */
    @Test
    public void skipWithoutModelTest() throws Exception {
        File noModel = new File(tmp.getRoot(), "model_saved_model");
        A004DBSearch search = new A004DBSearch();
        search.parseArgs(new String[] {"model=" + noModel.getAbsolutePath()});
        search.runOnWsl(new String[0]);  // 何も起動せずに戻る
    }

    /** run_search.sh がある */
    @Test
    public void scriptExistsTest() {
        // テストはモジュール (tool) のフォルダで動く
        File script = new File("src/run_search.sh");
        Assert.assertTrue(script.getAbsolutePath(), script.exists());
    }
}
