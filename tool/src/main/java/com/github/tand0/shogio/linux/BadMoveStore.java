package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 対局の後に見つけた悪手 (StatusManager が覚えるダメな手の局面) をファイルに残し、次の対局で読み込む。
 * <p>
 * ShogiOPlayer は 1 局ごとに起動し直すので、そのままでは覚えた悪手が次の局で消え、同じ悪手を何度も指す。
 * そこで、悪手の局面をファイルに書いておき、次の局の始めに読み込む。
 * </p>
 * <p>
 * ファイルは 1 行に 1 局面で、局面データ ({@link Table#createUndo()} の 9 個の long) を 16 進数で空白区切りに書く。
 * '#' で始まる行と空の行は読み飛ばす。
 * </p>
 */
public final class BadMoveStore {
    /** 局面データの数 */
    private static final int WORDS = 9;

    /** 書き出したファイルの先頭の説明 */
    private static final String HEADER = "# ShogiO の悪手の局面 (指した直後の局面。Table.createUndo() の 9 個の long を 16 進数で書く)";

    private BadMoveStore() {
    }

    /**
     * 局面を 1 行の文字列にする
     * @param table 局面
     * @return 1 行の文字列
     */
    static String toLine(Table table) {
        final StringBuilder sb = new StringBuilder();
        for (long v : table.createUndo()) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Long.toHexString(v));
        }
        return sb.toString();
    }

    /**
     * 1 行の文字列を局面にする
     * @param line 1 行の文字列
     * @return 局面。形が違う場合は null
     */
    static Table fromLine(String line) {
        final String[] words = line.trim().split("\\s+");
        if (words.length != WORDS) {
            return null;
        }
        final long[] undo = new long[WORDS];
        try {
            for (int i = 0; i < WORDS; i++) {
                undo[i] = Long.parseUnsignedLong(words[i], 16);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return new Table(undo);
    }

    /**
     * ファイルから悪手を読み込んで、悪手のセットに足す
     * @param file ファイル (無い場合は何もしない)
     * @param set 悪手のセット (StatusManager.topObBadTeTableSet())
     * @return 読み込んだ局面の数
     * @throws IOException 読めない場合
     */
    public static int load(Path file, Set<AbstractTable> set) throws IOException {
        if (!Files.exists(file)) {
            return 0;
        }
        int count = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            final Table table = fromLine(line);
            if (table != null && set.add(new MinMaxEvalTable(table, 0f, 0))) {
                count++;
            }
        }
        return count;
    }

    /**
     * 悪手のセットをファイルに書く (書きかけのファイルが残らないように、別の名前で書いてから置き換える)
     * @param file ファイル
     * @param set 悪手のセット
     * @throws IOException 書けない場合
     */
    public static void save(Path file, Set<AbstractTable> set) throws IOException {
        final List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        for (AbstractTable t : set) {
            lines.add(toLine(t.table));
        }
        final Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temp, lines, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
