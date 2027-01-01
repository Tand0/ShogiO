package com.github.tand0.shogio.fight;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/** {@link TuneMatch} のうち、対局を動かさない部分のテスト */
public class TuneMatchTest {
    /** 結果のファイルを置くフォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 一覧を読む。書き間違いは、対局を始める前に見つける */
    @Test
    public void parseTest() {
        final List<TuneMatch.Condition> list = TuneMatch.parse("[" + line("a", "{\"mate\": true}") + ","
                + line("b", "{\"puct\": 1.4, \"best\": 0.9}") + "]");
        assertEquals(List.of(new TuneMatch.Condition("a", 20, 300, 5, "mate=true"),
                new TuneMatch.Condition("b", 20, 300, 5, "puct=1.4,best=0.9")), list);
        assertEquals(List.of("-Dshogio.tune.puct=1.4", "-Dshogio.tune.best=0.9"), FightMatch.tuneProperties("puct=1.4,best=0.9"));
        assertEquals(List.of(), FightMatch.tuneProperties(""));
        final String good = line("a", "{\"mate\": true}");
        for (String bad : List.of(
                "", "{}", "[1]", "[" + good, "[" + good + ",]",
                "[" + good + "," + good + "]",
                "[" + line("a", "{}") + "]",
                "[" + line("a", "{\"unknown\": 1}") + "]",
                "[" + line("a", "\"mate=true\"") + "]",
                "[" + line("a/b", "{\"mate\": true}") + "]",
                "[" + good.replace("\"inc\": 5, ", "") + "]",
                "[" + good.replace("\"inc\"", "\"add\"") + "]",
                "[" + good.replace("20", "\"many\"") + "]")) {
            assertThrows(bad, IllegalArgumentException.class, () -> TuneMatch.parse(bad));
        }
    }

    /** 一覧に書く、1 つの条件
     * @param name 名前
     * @param tune 設定
     * @return JSON
     */
    private static String line(String name, String tune) {
        return "{\"name\": \"" + name + "\", \"games\": 20, \"time\": 300, \"inc\": 5, \"tune\": " + tune + "}";
    }

    /** プロジェクトに入っている一覧を読める */
    @Test
    public void defaultListTest() throws Exception {
        final Path path = Files.exists(Path.of("tune.json")) ? Path.of("tune.json") : Path.of("tool/tune.json");
        assertEquals(7, TuneMatch.parse(Files.readString(path)).size());
    }

    /** 結果の行から勝敗を数える */
    @Test
    public void scoreTest() throws Exception {
        final Path path = tmp.getRoot().toPath().resolve("result.txt");
        assertEquals(new TuneMatch.Score(0, 0, 0), TuneMatch.score(path));
        Files.write(path, List.of(
                FightMatch.resultLine(1, true, "same", "'summary:toryo:shogio win:same lose"),
                FightMatch.resultLine(2, false, "same", "'summary:toryo:same win:shogio lose"),
                FightMatch.resultLine(3, true, "same", "'summary:sennichite:shogio draw:same draw")));
        assertEquals(new TuneMatch.Score(1, 1, 1), TuneMatch.score(path));
    }

    /** 勝率の範囲と、打ち切りの条件 */
    @Test
    public void judgeTest() {
        assertArrayEquals(new double[] {0.531, 0.888}, new TuneMatch.Score(15, 5, 0).range(), 0.001);
        assertTrue(new TuneMatch.Score(15, 5, 0).text().endsWith("強い"));
        assertTrue(new TuneMatch.Score(5, 15, 0).text().endsWith("弱い"));
        assertTrue(new TuneMatch.Score(12, 8, 0).text().endsWith("偶然の範囲"));
        assertTrue(new TuneMatch.Score(0, 0, 0).text().endsWith("まだ"));
        assertFalse(new TuneMatch.Score(0, 9, 0).isGiveUp());
        assertTrue(new TuneMatch.Score(3, 7, 0).isGiveUp());
        assertFalse(new TuneMatch.Score(3, 6, 1).isGiveUp());
    }
}
