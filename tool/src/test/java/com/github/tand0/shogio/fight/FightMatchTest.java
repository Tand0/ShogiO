package com.github.tand0.shogio.fight;

import com.github.tand0.shogio.server.CsaServer;
import com.github.tand0.shogio.usi.CsaBoard;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/** {@link FightMatch} と {@link FightAnalyzer} のうち、エンジンを動かさない部分のテスト */
public class FightMatchTest {
    /** サーバの記録を置くフォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 詰み確認係を止めるシステムプロパティの名前が、core と合っている */
    @Test
    public void noProverPropertyTest() {
        assertEquals("-D" + com.github.tand0.shogio.engin.EngineExplorerPuct.NO_MATE_PROVER + "=true",
                FightMatch.NO_PROVER_PROPERTY);
    }

    /** 40 局で、20 の開始局面を先手と後手で 1 回ずつ指す。先手の数は 20 局ずつ同じ */
    @Test
    public void scheduleTest() {
        final Set<String> all = new HashSet<>();
        for (int game = 1; game <= 40; game++) {
            all.add(FightMatch.opening(game) + ":" + FightMatch.isShogiOSente(game));
        }
        assertEquals(20, new HashSet<>(FightMatch.OPENINGS).size());
        assertEquals(40, all.size());
        assertEquals(10, java.util.stream.IntStream.rangeClosed(1, 20).filter(FightMatch::isShogiOSente).count());
        assertTrue(FightMatch.isShogiOSente(1));
        assertEquals("buoy_fight2-600-0-W,x", FightMatch.password(FightMatch.gameName(1, 600, 0), false));
        assertEquals("buoy_fight2-120-5F-B,x", FightMatch.password(FightMatch.gameName(1, 120, 5), true));
        assertEquals(1440, FightMatch.limitSeconds(600, 0, 320));
        assertEquals(480 + 1600, FightMatch.limitSeconds(120, 5, 320));
    }

    /** 開始局面の指し手は、手番と駒が合っている */
    @Test
    public void openingsTest() {
        for (String opening : FightMatch.OPENINGS) {
            final CsaBoard board = CsaBoard.hirate();
            for (int i = 0; i < opening.length(); i += 7) {
                final String move = opening.substring(i, i + 7);
                assertEquals(move, board.toCsaMove(board.toUsiMove(move)));
                board.apply(move);
            }
        }
    }

    /** 開始局面を、将棋サーバが反則と言わずに受け付ける (このアプリは、飛・角・歩の不成を合法手に入れない) */
    @Test
    public void openingsServerTest() throws Exception {
        try (CsaServer server = new CsaServer(0, tmp.getRoot().toPath(), "test", 320)) {
            for (String opening : FightMatch.OPENINGS) {
                server.setOpening("game", opening);
            }
        }
    }

    /** 結果の行 */
    @Test
    public void resultLineTest() {
        final String csa = "N+shogio\n+7776FU\nT1\n-3334FU\nT0\n%TORYO\n'summary:toryo:shogio lose:yane win\n";
        final String line = FightMatch.resultLine(1, true, FightMatch.YANE, csa);
        assertTrue(line, line.contains("2 手 ShogiO の負け"));
        assertTrue(FightMatch.resultLine(1, true, FightMatch.YANE,
                csa.replace("shogio lose:yane win", "shogio win:yane lose")).contains("ShogiO の勝ち"));
        assertTrue(FightMatch.resultLine(1, true, FightMatch.YANE, "'summary:sennichite:shogio draw:yane draw")
                .contains("引き分けなど"));
    }

    /** 知らない引数と、形の違う引数は受け付けない */
    @Test
    public void argsTest() {
        final Map<String, String> defaults = Map.of("ms", "1000");
        assertEquals(1000, new FightArgs(new String[0], defaults).number("ms"));
        assertEquals(5, new FightArgs(new String[] {"ms=5"}, defaults).number("ms"));
        assertThrows(IllegalArgumentException.class, () -> new FightArgs(new String[] {"mss=5"}, defaults));
        assertThrows(IllegalArgumentException.class, () -> new FightArgs(new String[] {"ms"}, defaults));
    }

    /** 棋譜から、指し手、評価値、時間を読む */
    @Test
    public void parseTest() {
        final List<FightAnalyzer.Move> moves = FightAnalyzer.parse(List.of(
                "N+shogio", "'** 999", "T9", "+7776FU", "'** 42", "T12", "-3334FU", "T3", "%TORYO"));
        assertEquals(List.of(new FightAnalyzer.Move("+7776FU", 42, 12), new FightAnalyzer.Move("-3334FU", null, 3)), moves);
    }

    /** 損は、ShogiO から見た勝率の差。後手なら符号を逆にする */
    @Test
    public void lineTest() {
        assertEquals(0.5, FightAnalyzer.rate(0), 1e-9);
        assertEquals(FightAnalyzer.rate(3000), FightAnalyzer.rate(100_000), 1e-9);
        final FightAnalyzer.Move m = new FightAnalyzer.Move("-3334FU", -300, 7);
        final String line = FightAnalyzer.line(2, m,
                new FightAnalyzer.Result(0, "-8384FU"), new FightAnalyzer.Result(600, "+2726FU"), false);
        assertTrue(line, line.contains("0 ->   -600 損 +0.231 ShogiO 300 時間 7秒"));
        assertTrue(FightAnalyzer.line(2, m, new FightAnalyzer.Result(null, "resign"),
                new FightAnalyzer.Result(0, "+2726FU"), false).contains("点数が分かりません"));
    }

    /** 相手の USI エンジンごとに、実行ファイルと、弱くするオプションを渡す */
    @Test
    public void usiCommandTest() {
        final List<String> yane = new FightMatch(new String[] {"nodes=1000"}).usiCommand(UsiRival.YANE, "g", true);
        assertTrue(yane.containsAll(List.of("user=yane", "pass=g-B,x", "option.Threads=4", "option.USI_Hash=256",
                "option.FV_SCALE=20", "option.BookFile=no_book", "option.NodesLimit=1000")));
        assertTrue(yane.toString(), yane.stream().anyMatch(s -> s.startsWith("engine=") && s.contains("YaneuraOu")));
        assertFalse(yane.toString().contains("DepthLimit"));
        //
        final FightMatch m = new FightMatch(new String[] {"opponent=gikou", "level=3", "threads=1"});
        final List<String> gikou = m.usiCommand(UsiRival.of("gikou"), "g", false);
        assertTrue(gikou.containsAll(List.of("user=gikou", "pass=g-W,x", "option.Threads=1",
                "option.OwnBook=false", "option.DepthLimit=3")));
        assertFalse(gikou.toString().contains("FV_SCALE"));
        assertTrue(m.usiCommand(UsiRival.of("sunfish"), "g", false).contains("option.MaxDepth=3"));
        //
        assertTrue(m.usiCommand(UsiRival.YANE, "g", true).contains("option.DepthLimit=3"));
        assertThrows(IllegalArgumentException.class, () -> m.usiCommand(UsiRival.of("lesserkai"), "g", true));
        assertTrue(new FightMatch(new String[0]).usiCommand(UsiRival.of("lesserkai"), "g", true)
                .contains("user=lesserkai"));
        assertNull(UsiRival.of("model:resnet"));
        assertNull(m.badMoveFile("gikou"));
        assertThrows(IllegalArgumentException.class, () -> UsiRival.GIKOU.options(1, 16, 0, 100));
        assertThrows(IllegalArgumentException.class, () -> UsiRival.YANE.options(1, 16, -1, 0));
    }

    /** bad= を渡したときだけ、今の版の ShogiO に悪手のファイルを渡す (前の版とやねうら王には渡さない) */
    @Test
    public void badMoveFileTest() {
        assertNull(new FightMatch(new String[0]).badMoveFile(FightMatch.SHOGIO));
        final FightMatch m = new FightMatch(new String[] {"bad=b"});
        assertEquals(java.nio.file.Path.of("b", "bad_shogio.txt"), m.badMoveFile(FightMatch.SHOGIO));
        assertEquals(java.nio.file.Path.of("b", "bad_noprover.txt"), m.badMoveFile(FightMatch.NO_PROVER));
        assertNull(m.badMoveFile(FightMatch.OLD));
        assertNull(m.badMoveFile(FightMatch.YANE));
    }

    @Test
    public void modelKindOfTest() {
        assertEquals("resnet", FightMatch.modelKindOf("model:resnet"));
        assertEquals("se_attn", FightMatch.modelKindOf("model:se_attn"));
        assertNull(FightMatch.modelKindOf("model:"));
        assertNull(FightMatch.modelKindOf(FightMatch.YANE));
        assertNull(FightMatch.modelKindOf(FightMatch.NO_PROVER));
        assertNull(FightMatch.modelKindOf("/tmp/old"));
    }
}
