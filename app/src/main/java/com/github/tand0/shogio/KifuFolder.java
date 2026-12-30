package com.github.tand0.shogio;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** 自動で保存した棋譜のフォルダの整理と一覧 */
final class KifuFolder {

    /** 残す棋譜の数 */
    static final int MAX_FILES = 10;

    /** 自動で保存した棋譜のファイル名 (GameRecord.fileName() と HandGame.fileName())。
     * 名前を変えたファイルや、ほかから置いたファイルは消さない */
    private static final Pattern AUTO_SAVED = Pattern.compile("\\d{8}_\\d{6}(_hand)?\\.csa");

    /** CSA 形式の指し手の行 */
    private static final Pattern MOVE = Pattern.compile("^[+-]\\d{4}[A-Z]{2}");

    /** インスタンスは作らない */
    private KifuFolder() {
    }

    /** 棋譜を保存する。新しい棋譜を作ったときは、古いものを整理する。
     * 書いている途中で止まっても前の棋譜が残るように、別の名前で書いてから置き換える
     * @param dir 棋譜のフォルダ
     * @param fileName ファイル名
     * @param csa CSA 形式の棋譜
     * @return 保存したファイル
     * @throws IOException 書けなかった場合
     */
    static File save(File dir, String fileName, String csa) throws IOException {
        final File file = new File(dir, fileName);
        final File temp = new File(dir, fileName + ".tmp");
        synchronized (KifuFolder.class) {
            final boolean first = !file.exists();
            // Files.writeString() は API 36.1 からなので、minSdk の 35 (Android 15) で落ちる。置き換えないこと
            //noinspection ReadWriteStringCanBeUsed
            Files.write(temp.toPath(), csa.getBytes(StandardCharsets.UTF_8));
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (first) {
                trim(dir, file);  // 1 手ごとではなく、対局の始めにだけ整理する
            }
        }
        return file;
    }

    /** 最後に保存した棋譜
     * @param dir 棋譜のフォルダ (無ければ null)
     * @return 棋譜 (無ければ null)
     */
    static File last(File dir) {
        final File[] files = (dir == null) ? null : dir.listFiles((d, name) -> name.endsWith(".csa"));
        return (files == null) ? null
                : Arrays.stream(files).max(Comparator.comparingLong(File::lastModified)).orElse(null);
    }

    /** 新しい棋譜を MAX_FILES 局だけ残して、古いものを消す。
     * 名前が対局を始めた日時なので、名前の順で新しさを決める
     * @param dir 棋譜のフォルダ
     * @param saved いま保存した棋譜 (端末の時計が戻っていても消さない)
     * @return 消した数
     */
    static int trim(File dir, File saved) {
        final File[] files = dir.listFiles((d, name) ->
                AUTO_SAVED.matcher(name).matches() && !name.equals(saved.getName()));
        if (files == null) {
            return 0;
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        int count = 0;
        for (int i = 0; i < files.length - (MAX_FILES - 1); i++) {  // -1 は、いま保存した棋譜の分
            if (files[i].delete()) {
                count++;
            }
        }
        return count;
    }

    /** 自動で保存した棋譜の一覧
     * @param dir 棋譜のフォルダ (無ければ null)
     * @return 棋譜 (新しい順)
     */
    static List<File> list(File dir) {
        final File[] files = (dir == null) ? null
                : dir.listFiles((d, name) -> AUTO_SAVED.matcher(name).matches());
        if (files == null) {
            return List.of();
        }
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        return List.of(files);
    }

    /** 自動で保存した棋譜を全部消す
     * @param dir 棋譜のフォルダ (無ければ null)
     * @param keep 残す棋譜のファイル名 (途中の対局。無ければ null)
     * @return 消した数
     */
    static int deleteAll(File dir, String keep) {
        int count = 0;
        for (File file : list(dir)) {
            if (!file.getName().equals(keep) && file.delete()) {
                count++;
            }
        }
        return count;
    }

    /** 一覧に出す棋譜の内容
     * @param time 対局を始めた日時
     * @param black 先手の名前
     * @param white 後手の名前
     * @param moves 手数 (途中から始めた対局では、始めてからの手数)
     * @param end 終わりの行 (%TORYO など。読めなければ空)
     */
    record Summary(String time, String black, String white, int moves, String end) {
    }

    /** 棋譜を読んで、一覧に出す内容を取り出す
     * @param file 自動で保存した棋譜
     * @return 内容 (読めない場合は、ファイル名から分かる日時だけ)
     */
    static Summary summary(File file) {
        // yyyyMMdd_HHmmss → yyyy/MM/dd HH:mm
        final String time = file.getName().replaceFirst(
                "^(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2}).*$", "$1/$2/$3 $4:$5");
        final String csa;
        try {
            //noinspection ReadWriteStringCanBeUsed (Files.readString() は API 36.1 から)
            csa = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return new Summary(time, "", "", 0, "");
        }
        String black = "";
        String white = "";
        String end = "";
        int moves = 0;
        for (String line : csa.split("\\R")) {
            if (line.startsWith("N+")) {
                black = line.substring(2);
            } else if (line.startsWith("N-")) {
                white = line.substring(2);
            } else if (line.startsWith("%")) {
                end = line;
            } else if (MOVE.matcher(line).find()) {
                moves++;
            }
        }
        return new Summary(time, black, white, moves, end);
    }
}
