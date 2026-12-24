package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** {@link BadMoveStore} のテスト */
public class BadMoveStoreTest {
    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 局面を 1 行にして戻すと、同じ局面になる (後手番の局面も) */
    @Test
    public void lineTest() {
        final Table first = new Table(null, Table.changeTeStringToInt("+7776FU"));
        Assert.assertEquals(first, BadMoveStore.fromLine(BadMoveStore.toLine(first)));
        Assert.assertNull(BadMoveStore.fromLine("1 2 3"));
        Assert.assertNull(BadMoveStore.fromLine("1 2 3 4 5 6 7 8 xyz"));
    }

    /** 保存して読み込むと、悪手のセットに入る。同じ局面は 2 回入らない。無いファイルは何もしない */
    @Test
    public void saveLoadTest() throws Exception {
        final Path file = tmp.getRoot().toPath().resolve("sub").resolve("bad_shogio.txt");
        Assert.assertEquals(0, BadMoveStore.load(file, new HashSet<>()));
        final Table a = new Table(null, Table.changeTeStringToInt("+7776FU"));
        final Table b = new Table(a, Table.changeTeStringToInt("-3334FU"));
        final Set<AbstractTable> set = new HashSet<>();
        set.add(new AbstractTable(a));
        set.add(new AbstractTable(b));
        BadMoveStore.save(file, set);
        Assert.assertTrue(Files.readString(file, StandardCharsets.UTF_8).startsWith("#"));
        final Set<AbstractTable> loaded = new HashSet<>();
        Assert.assertEquals(2, BadMoveStore.load(file, loaded));
        Assert.assertTrue(loaded.contains(new AbstractTable(a)));
        Assert.assertTrue(loaded.contains(new AbstractTable(b)));
        Assert.assertEquals(0, BadMoveStore.load(file, loaded));  // 入っている局面は足さない
        Assert.assertFalse(Files.exists(file.resolveSibling("bad_shogio.txt.tmp")));
    }
}
