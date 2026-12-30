package com.github.tand0.shogio.tool;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/** {@link C000All} のうち、対局を動かさない部分のテスト */
public class C000AllTest {
    /** 作業用のフォルダ */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** 既定では、詰み確認係を止めた版と、4092 番のポートで、終わらないほど多くの局を指す */
    @Test
    public void defaultArgsTest() {
        final List<String> args = List.of(C000All.matchArgs(new String[0], Path.of("o"), 3));
        assertTrue(args.contains("opponent=noprover"));
        assertTrue(args.contains("port=4092"));
        assertTrue(args.contains("bad=" + C000All.outParent()));  // 悪手を局をまたいで覚える
        assertTrue(args.contains("out=o"));
        assertTrue(args.contains("from=3"));
        assertTrue(args.contains("games=" + C000All.MANY_GAMES));
    }

    /** 引数は FightMatch に渡す。やねうら王と、記録の場所や局の数は変えられない */
    @Test
    public void argsTest() {
        final List<String> args = List.of(C000All.matchArgs(new String[] {"time=60", "port=5000"}, Path.of("o"), 1));
        assertTrue(args.contains("time=60"));
        assertTrue(args.contains("port=5000"));
        assertFalse(args.contains("port=4092"));
        assertThrows(IllegalArgumentException.class,
                () -> C000All.matchArgs(new String[] {"opponent=yane"}, Path.of("o"), 1));
        assertThrows(IllegalArgumentException.class,
                () -> C000All.matchArgs(new String[] {"opponent=gikou"}, Path.of("o"), 1));
        assertThrows(IllegalArgumentException.class,
                () -> C000All.matchArgs(new String[] {"games=3"}, Path.of("o"), 1));
        assertThrows(IllegalArgumentException.class,
                () -> C000All.matchArgs(new String[] {"out=x"}, Path.of("o"), 1));
        assertThrows(IllegalArgumentException.class,
                () -> C000All.matchArgs(new String[] {"time"}, Path.of("o"), 1));
    }

    /** Windows からは、wsl.exe で WSL の java に引数をそのまま渡す */
    @Test
    public void wslCommandTest() {
        assertEquals(List.of("wsl.exe", "-e", "java", "-cp", "tool/build/libs/tool.jar:tool/build/libs/lib/*",
                        C000All.class.getName(), "time=60"),
                C000All.buildWslCommand(new String[] {"time=60"}));
    }

    /** 記録は SelfKifuExport が読むフォルダの下に置く */
    @Test
    public void outParentTest() {
        assertEquals(SelfKifuExport.defaultIn(DBBase.tempDir()), C000All.outParent());
    }

    /** 終わった局の数は result.txt の行の数 */
    @Test
    public void finishedGamesTest() throws Exception {
        final Path out = folder.getRoot().toPath();
        assertEquals(0, C000All.finishedGames(out));
        Files.writeString(out.resolve("result.txt"), "1 局目\n2 局目\n");
        assertEquals(2, C000All.finishedGames(out));
    }
}
