package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.engin.EngineExplorerPuct;
import com.github.tand0.shogio.engin.EngineRandom;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/** {@link SelfKifuExport} のテスト */
public class SelfKifuExportTest {
    /** 作業用のフォルダ */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /**
     * FightMatch の棋譜の形を作る
     * @param black 先手
     * @param white 後手
     * @param evals 4 手の評価値 (先手から見た値)
     * @param summary 'summary の行
     * @return 棋譜の行
     */
    private static List<String> kifu(String black, String white, int[] evals, String summary) {
        final List<String> lines = new ArrayList<>(List.of("V2", "N+" + black, "N-" + white, "'Max_Moves:256",
                "P1-KY-KE-GI-KI-OU-KI-GI-KE-KY", "+", "'buoy game starting with 1 moves", "+7776FU", "T1"));
        final String[] moves = {"-3334FU", "+2726FU", "-8384FU", "+2625FU"};
        for (int i = 0; i < moves.length; i++) {
            lines.add(moves[i]);
            lines.add("T3");
            lines.add("'** " + evals[i] + " 2g2f");
        }
        lines.add("%TORYO");
        lines.add("'P1-KY *  *  *  *  *  *  * -KY");
        lines.add(summary);
        return lines;
    }

    /** 棋譜から、名前、指し手、評価値、勝ち負けを読む */
    @Test
    public void parseTest() {
        final SelfKifuExport.Game g = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {-10, 20, -30, 40}, "'summary:toryo:shogio lose:old win"));
        assertEquals("shogio", g.black());
        assertEquals("old", g.white());
        assertEquals(List.of("+7776FU", "-3334FU", "+2726FU", "-8384FU", "+2625FU"), g.moves());
        assertNull(g.evals().getFirst());  // 開始局面までの手には評価値が無い
        assertEquals(Integer.valueOf(-10), g.evals().get(1));
        assertEquals("%TORYO", g.end());
        assertEquals(1, g.winner());
        assertTrue(g.isLearnable());
        assertFalse(g.usesRival());
    }

    /** やねうら王や技巧2 などのほかのソフトが入った対局は見分けて、書き出さない */
    @Test
    public void yaneTest() throws Exception {
        final SelfKifuExport.Game g = SelfKifuExport.parse(
                kifu("shogio", "yane", new int[] {0, 0, 0, 0}, "'summary:toryo:shogio lose:yane win"));
        assertTrue(g.usesRival());
        for (String name : List.of("gikou", "sunfish", "lesserkai")) {
            assertTrue(SelfKifuExport.parse(kifu(name, "shogio", new int[] {0, 0, 0, 0},
                    "'summary:toryo:" + name + " lose:shogio win")).usesRival());
        }
        assertThrows(IllegalArgumentException.class,
                () -> SelfKifuExport.writeZip(List.of(g), List.of("g1"), 3, 500, new ByteArrayOutputStream()));
    }

    /** 負けた側が自分の評価値を高く見ていたら、甘く見て負けた対局 */
    @Test
    public void overOptimisticTest() {
        // 先手 (shogio) の手 (2 手目と 4 手目。添字 2 と 4) で +600 と思っていたのに負けた
        final SelfKifuExport.Game optimistic = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {-100, 600, -50, 100}, "'summary:toryo:shogio lose:old win"));
        assertTrue(optimistic.isOverOptimisticLoss(500));
        // 勝った側 (後手) が甘くても数えない。負けた側が +100 までなら甘くない
        final SelfKifuExport.Game honest = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {-900, 100, -900, 100}, "'summary:toryo:shogio lose:old win"));
        assertFalse(honest.isOverOptimisticLoss(500));
        // 詰みの値は数えない
        final SelfKifuExport.Game mate = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {0, 100000, 0, 0}, "'summary:toryo:shogio lose:old win"));
        assertFalse(mate.isOverOptimisticLoss(500));
    }

    /** 書き出す CSA は、A001DBCreate が読む形 (レート付き、コメント無し、平手から全部の手) */
    @Test
    public void toCsaTest() {
        final String csa = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {1, 2, 3, 4}, "'summary:toryo:shogio lose:old win")).toCsa();
        assertTrue(csa.startsWith("V2\nN+shogio\nN-old\n'black_rate:shogio:3000.0\n'white_rate:old:3000.0\nP1"));
        assertTrue(csa.endsWith("+\n+7776FU\n-3334FU\n+2726FU\n-8384FU\n+2625FU\n%TORYO\n"));
        assertFalse(csa.contains("'**"));
        assertFalse(csa.contains("\r"));
    }

    /** 甘く見て負けた対局は repeat 回入れる */
    @Test
    public void writeZipTest() throws Exception {
        final SelfKifuExport.Game optimistic = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {-100, 600, -50, 100}, "'summary:toryo:shogio lose:old win"));
        final SelfKifuExport.Game normal = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {-100, 100, -50, 100}, "'summary:toryo:shogio win:old lose"));
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertEquals(4, SelfKifuExport.writeZip(List.of(optimistic, normal), List.of("a", "b"), 3, 500, bytes));
        final List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                names.add(e.getName());
            }
        }
        assertEquals(List.of("a_0.csa", "a_1.csa", "a_2.csa", "b_0.csa"), names);
    }

    /** 評価値ごとに、実際に勝った割合を数える */
    @Test
    public void calibrationTest() {
        // 先手の手 (添字 2, 4) は +600 と +700、後手の手 (添字 1, 3) は先手から見て -100 (後手から見て +100)。先手の負け
        final SelfKifuExport.Game g = SelfKifuExport.parse(
                kifu("shogio", "old", new int[] {-100, 600, -100, 700}, "'summary:toryo:shogio lose:old win"));
        final List<String> rows = SelfKifuExport.calibration(List.of(g));
        assertEquals(SelfKifuExport.EDGES.length + 2, rows.size());
        assertTrue(rows.get(5).startsWith("0 ～ 200"));
        assertTrue(rows.get(5).endsWith("2   1.000"));  // 後手の +100 の手 2 つ、後手は勝った
        assertTrue(rows.get(7).startsWith("500 ～ 1000"));
        assertTrue(rows.get(7).endsWith("2   0.000"));  // 先手の +600、+700 の手 2 つ、先手は負けた
    }

    /** フォルダの下の g1.csa などだけを探す (サーバの kifu フォルダの写しは読まない) */
    @Test
    public void findGamesTest() throws Exception {
        final Path root = folder.getRoot().toPath();
        Files.createDirectories(root.resolve("vs/kifu"));
        Files.writeString(root.resolve("vs/g1.csa"), "x");
        Files.writeString(root.resolve("vs/g10.csa"), "x");
        Files.writeString(root.resolve("vs/kifu/yane+buoy.csa"), "x");
        Files.writeString(root.resolve("vs/g1.shogio.log"), "x");
        assertEquals(List.of(root.resolve("vs/g1.csa"), root.resolve("vs/g10.csa")), SelfKifuExport.findGames(root));
        assertEquals(List.of(), SelfKifuExport.findGames(root.resolve("none")));
    }

    /** 書き出す zip は、既定では app.db.tmp のフォルダに置く。設定が無ければ tool/build の下に置く */
    @Test
    public void defaultOutTest() {
        final String dir = folder.getRoot().getPath();
        assertEquals(Path.of(dir, "self_kifu.zip"), SelfKifuExport.defaultOut(dir));
        assertEquals(dir, SelfKifuExport.defaultIn(dir));
        assertEquals("tool/build/fight", SelfKifuExport.defaultIn(null));
        assertEquals(Path.of("tool/build/selfkifu/self_kifu.zip"), SelfKifuExport.defaultOut(null));
    }

    /** ランダムな手を含む対局は外す。記録が無い対局は入れて、数を知らせる */
    @Test
    public void randomTest() throws Exception {
        final Path in = Files.createDirectories(folder.getRoot().toPath().resolve("in"));
        final List<String> csa = kifu("shogio", "noprover", new int[] {1, 2, 3, 4},
                "'summary:toryo:shogio lose:noprover win");
        for (String name : List.of("g1", "g2", "g10")) {
            Files.write(in.resolve(name + ".csa"), csa);
        }
        final String puct = "engine=" + EngineExplorerPuct.class.getName() + "\n";
        final String random = "engine=" + EngineRandom.class.getName() + "\n";
        // g1: 相手だけがランダムに指した。UTF-8 として読めないバイトが混ざっていても読む
        Files.writeString(in.resolve("g1.shogio.log"), puct);
        Files.write(in.resolve("g1.noprover.log"), ("\u00ff\n" + puct + random)
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        // g2: ランダムな手は無い。g10: 記録が無い (g1 の記録と取り違えない)
        Files.writeString(in.resolve("g2.shogio.log"), puct);
        final Path out = folder.getRoot().toPath().resolve("out.zip");
        final java.io.PrintStream stdout = System.out;
        try {
            SelfKifuExport.main(new String[] {"in=" + in, "out=" + out});
        } finally {
            System.setOut(stdout);
        }
        final List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(out))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                names.add(e.getName());
            }
        }
        names.sort(null);
        assertEquals(List.of("g10_0.csa", "g2_0.csa"), names);
        final String report = Files.readString(out.resolveSibling("self_kifu_report.txt"));
        assertTrue(report, report.contains("ランダムな手を含む 1 局"));
        assertTrue(report, report.contains("確かめられないまま入れた対局: 1 局"));
    }
}
