package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

/** A006bDBSearch を Windows から WSL で動かす部分のテスト */
public class A006bDBSearchWslTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** wsl.exe で run_search.sh に引数をそのまま渡す */
    @Test
    public void testWslCommand() {
        List<String> command = A006bDBSearch.buildWslCommand(new String[] {"limit=10", "threads=4"});
        Assert.assertEquals(
                List.of("wsl.exe", "-e", "bash", "./tool/src/run_search.sh", "limit=10", "threads=4"),
                command);
        Assert.assertEquals(List.of("wsl.exe", "-e", "bash", "./tool/src/run_search.sh"),
                A006bDBSearch.buildWslCommand(new String[0]));
    }

    /** jar を作る Gradle のコマンド */
    @Test
    public void testGradleCommand() {
        File root = tmp.getRoot();
        Assert.assertEquals(List.of("cmd.exe", "/c", new File(root, "gradlew.bat").getAbsolutePath(),
                        ":tool:copyRuntimeLibs", "-q"),
                A006bDBSearch.buildGradleCommand(root));
    }

    /** モデルが無い場合は、jar も作らず WSL も呼ばずに終わる (例外にしない) */
    @Test
    public void testSkipWithoutModel() throws Exception {
        File noModel = new File(tmp.getRoot(), "model_savedmodel");
        A006bDBSearch search = new A006bDBSearch();
        search.parseArgs(new String[] {"model=" + noModel.getAbsolutePath()});
        search.runOnWsl(new String[0]);  // 何も起動せずに戻る
    }

    /** run_search.sh がある */
    @Test
    public void testScriptExists() {
        // テストはモジュール (tool) のフォルダで動く
        File script = new File("src/run_search.sh");
        Assert.assertTrue(script.getAbsolutePath(), script.exists());
    }
}
