package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;

/** TableDefine.loadKifu() (アプリで選んだ棋譜・定跡ファイルの読み込み) のテスト */
public class TableDefineLoadKifuTest {

    /** 文字列を開く関数を作る
     * @param text ファイルの中身
     * @return 開く関数
     */
    private static TableDefine.KifuOpener open(String text) {
        return () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    /** 平手から 2 手指した棋譜 */
    private static final String CSA_OK = """
            V2.2
            PI
            +
            +7776FU
            -3334FU
            %TORYO
            """;

    /** 平手の 6一の金を後手の歩にした棋譜 (駒は 40 枚のままで歩が 19 枚。歩は 18 枚までなので TableKey にできない) */
    private static final String CSA_NG = """
            V2.2
            P1-KY-KE-GI-FU-OU-KI-GI-KE-KY
            P2 * -HI *  *  *  *  * -KA *\s
            P3-FU-FU-FU-FU-FU-FU-FU-FU-FU
            P4 *  *  *  *  *  *  *  *  *\s
            P5 *  *  *  *  *  *  *  *  *\s
            P6 *  *  *  *  *  *  *  *  *\s
            P7+FU+FU+FU+FU+FU+FU+FU+FU+FU
            P8 * +KA *  *  *  *  * +HI *\s
            P9+KY+KE+GI+KI+OU+KI+GI+KE+KY
            +
            +7776FU
            %TORYO
            """;

    /** 定跡 (sfen と指し手) */
    private static final String DB_OK = """
            sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1
            7g7f 3c3d
            """;

    /** 2 つ目の sfen が、6一の金を後手の歩にした局面 (歩が 19 枚で TableKey にできない) の定跡 */
    private static final String DB_NG = """
            sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1
            7g7f
            sfen lnspkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1
            """;

    /** 平手に、先手の持ち駒の歩を 1 枚足した棋譜 (駒が 41 枚。TableKey は 41 枚目を無視するので例外にならない) */
    private static final String CSA_41 = """
            V2.2
            PI
            P+00FU
            +
            +7776FU
            %TORYO
            """;

    /** 2 つ目の sfen が、平手に先手の持ち駒の歩を 1 枚足した局面 (駒が 41 枚) の定跡。
     * (sfen の後手の持ち駒は「使っていない残り全部」になり、書いた後手の駒は読まないので、先手の持ち駒で足す) */
    private static final String DB_41 = """
            sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1
            7g7f
            sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b P 1
            """;

    /** 駒が 41 枚以上ある csa は Load NG (最初の局面で止まる) */
    @Test
    public void csa41NgTest() {
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.csa", "uri", open(CSA_41));
        Assert.assertFalse(r.isOk());
        Assert.assertNull(r.tables());
        Assert.assertEquals("Load NG e=TableKey error index=0 koma=41 (max 40)", r.message());
    }

    /** 駒が 41 枚以上ある sfen がある db は Load NG (それより前の局面は OK でも) */
    @Test
    public void db41NgTest() {
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.db", "uri", open(DB_41));
        Assert.assertFalse(r.isOk());
        Assert.assertEquals("Load NG e=TableKey error index=2 koma=41 (max 40)", r.message());
    }

    /** 41 枚の局面は TableKey では例外にならない (だから loadKifu で枚数を確かめる) */
    @Test
    public void tableKeyIgnores41Test() {
        final Table table = new Table("sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b P 1");
        final int komaNum = Long.bitCount(table.occupiedLo()) + Long.bitCount(table.occupiedHi())
                + table.getTegomaNum(0) + table.getTegomaNum(1);
        Assert.assertEquals(41, komaNum);  // 盤上 40 枚 + 先手の持ち駒の歩 1 枚
        new TableKey(table);  // 例外にならない
    }

    /** csa の棋譜を読み込める */
    @Test
    public void csaOkTest() {
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.csa", "uri", open(CSA_OK));
        Assert.assertTrue(r.message(), r.isOk());
        Assert.assertEquals(3, r.tables().size());  // 初期局面 + 2 手
        Assert.assertEquals("Load OK size=3", r.message());
    }

    /** db の定跡を読み込める */
    @Test
    public void dbOkTest() {
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.db", "uri", open(DB_OK));
        Assert.assertTrue(r.message(), r.isOk());
        Assert.assertEquals(3, r.tables().size());  // sfen の局面 + 2 手
    }

    /** TableKey にできない局面がある csa は Load NG */
    @Test
    public void csaTableKeyNgTest() {
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.csa", "uri", open(CSA_NG));
        Assert.assertFalse(r.isOk());
        Assert.assertNull(r.tables());
        Assert.assertTrue(r.message(), r.message().startsWith("Load NG e=TableKey error"));
    }

    /** TableKey にできない sfen がある db は、途中までで止めずに Load NG */
    @Test
    public void dbTableKeyNgTest() {
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.db", "uri", open(DB_NG));
        Assert.assertFalse(r.isOk());
        Assert.assertTrue(r.message(), r.message().startsWith("Load NG e=TableKey error"));
    }

    /** 学習用の読み込み (runFileDbStream の 2 引数) は、今までどおり TableKey にできない sfen の前までを残す */
    @Test
    public void dbLearnKeepsBeforeNgTest() throws Exception {
        final java.util.List<DatabaseTable> eval = new java.util.ArrayList<>();
        TableDefine.runFileDbStream(
                new ByteArrayInputStream(DB_NG.getBytes(StandardCharsets.UTF_8)), eval);
        Assert.assertEquals(2, eval.size());
    }

    /** csa と db 以外の拡張子は読まない (ファイルも開かない) */
    @Test
    public void extensionErrorTest() {
        final boolean[] opened = {false};
        final TableDefine.KifuLoadResult r = TableDefine.loadKifu("a.txt", "content://x", () -> {
            opened[0] = true;
            return null;
        });
        Assert.assertFalse(r.isOk());
        Assert.assertFalse(opened[0]);
        Assert.assertEquals("extension error uri=content://x ext=txt", r.message());
        // ファイル名が分からない場合も同じ
        Assert.assertFalse(TableDefine.loadKifu(null, "content://x", open(CSA_OK)).isOk());
    }

    /** ファイルを開けない場合は Load NG */
    @Test
    public void openErrorTest() {
        final TableDefine.KifuLoadResult r1 = TableDefine.loadKifu("a.csa", "uri", () -> null);
        Assert.assertFalse(r1.isOk());
        Assert.assertTrue(r1.message(), r1.message().startsWith("Load NG"));
        final TableDefine.KifuLoadResult r2 = TableDefine.loadKifu("a.csa", "uri", () -> {
            throw new FileNotFoundException("no file");
        });
        Assert.assertFalse(r2.isOk());
        Assert.assertEquals("Load NG e=no file", r2.message());
    }
}
