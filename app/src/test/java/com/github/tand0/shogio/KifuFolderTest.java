package com.github.tand0.shogio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** KifuFolder.trim() (古い棋譜の整理) のテスト */
public class KifuFolderTest {

    /** 棋譜のフォルダ */
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** 棋譜を作る (サーバでの対局と、相手の手を入力する対局を交互に)
     * @param i 何局目か
     * @return ファイル
     */
    private File kifu(int i) throws IOException {
        return folder.newFile(String.format("20270503_%06d%s.csa", i, (i % 2 == 0) ? "" : "_hand"));
    }

    /** 10 局までは消さず、超えたら古いものから消す */
    @Test
    public void trimTest() throws IOException {
        final File oldest = kifu(0);
        final File second = kifu(1);
        File last = second;
        for (int i = 2; i < KifuFolder.MAX_FILES; i++) {
            last = kifu(i);
        }
        assertEquals(0, KifuFolder.trim(folder.getRoot(), last));
        assertTrue(oldest.exists());
        //
        assertEquals(1, KifuFolder.trim(folder.getRoot(), kifu(KifuFolder.MAX_FILES)));
        assertFalse(oldest.exists());
        assertTrue(second.exists());
    }

    /** ほかの名前のファイルと、いま保存した棋譜 (時計が戻って名前が古いもの) は消さない */
    @Test
    public void keepTest() throws IOException {
        final File other = folder.newFile("0_final.csa");
        final File temp = folder.newFile("20200101_000000_hand.csa.tmp");
        for (int i = 0; i < KifuFolder.MAX_FILES + 5; i++) {
            kifu(i);
        }
        final File saved = folder.newFile("20200101_000000.csa");
        assertEquals(6, KifuFolder.trim(folder.getRoot(), saved));
        assertTrue(saved.exists());
        assertTrue(other.exists());
        assertTrue(temp.exists());
    }

    /** 一覧は新しい順で、自動で保存したものだけ */
    @Test
    public void listTest() throws IOException {
        final File a = kifu(1);
        final File b = kifu(2);
        folder.newFile("other.csa");
        assertEquals(List.of(b, a), KifuFolder.list(folder.getRoot()));
        assertEquals(List.of(), KifuFolder.list(null));
        assertEquals(List.of(), KifuFolder.list(new File(folder.getRoot(), "none")));
    }

    /** 全部消しても、途中の対局とほかの名前のファイルは残す */
    @Test
    public void deleteAllTest() throws IOException {
        final File a = kifu(1);
        final File b = kifu(2);
        final File playing = kifu(3);
        final File other = folder.newFile("other.csa");
        assertEquals(2, KifuFolder.deleteAll(folder.getRoot(), playing.getName()));
        assertFalse(a.exists());
        assertFalse(b.exists());
        assertTrue(playing.exists());
        assertTrue(other.exists());
        assertEquals(1, KifuFolder.deleteAll(folder.getRoot(), null));
        assertFalse(playing.exists());
    }

    /** 一覧に出す内容 (指し手だけを数え、最後の % の行を結果にする) */
    @Test
    public void summaryTest() throws IOException {
        final File file = kifu(123456);
        Files.writeString(file.toPath(), """
                V2.2
                N+tand0.shogio
                N-相手
                '+0000XX
                PI
                +
                +2726FU
                T3
                -8384FU
                T12
                %TORYO
                T1
                """);
        assertEquals(new KifuFolder.Summary("2027/05/03 12:34", "tand0.shogio", "相手", 2, "%TORYO"),
                KifuFolder.summary(file));
        final File empty = kifu(2);
        assertEquals(new KifuFolder.Summary("2027/05/03 00:00", "", "", 0, ""), KifuFolder.summary(empty));
    }

    /** 1 手ごとに上書きで保存でき、書きかけのファイルが残らないこと。始めの保存のときだけ、古い棋譜を整理すること */
    @Test
    public void saveTest() throws IOException {
        for (int i = 0; i < KifuFolder.MAX_FILES; i++) {
            kifu(i);
        }
        final String name = "20270503_100000_hand.csa";
        final File saved = KifuFolder.save(folder.getRoot(), name, "V2.2\n+7776FU\n");
        assertEquals(KifuFolder.MAX_FILES, KifuFolder.list(folder.getRoot()).size());
        KifuFolder.save(folder.getRoot(), name, "V2.2\n+7776FU\n-3334FU\n");
        assertEquals(2, KifuFolder.summary(saved).moves());
        assertEquals(KifuFolder.MAX_FILES, folder.getRoot().list().length);
    }

    /** 最後に書いた棋譜を選ぶこと */
    @Test
    public void lastTest() throws IOException {
        assertEquals(null, KifuFolder.last(null));
        assertEquals(null, KifuFolder.last(folder.getRoot()));
        final File a = kifu(0);
        final File b = kifu(1);
        assertTrue(a.setLastModified(2_000_000));
        assertTrue(b.setLastModified(1_000_000));
        assertEquals(a, KifuFolder.last(folder.getRoot()));
    }
}
