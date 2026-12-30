package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.MoveLabel;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Policy (指し手の確率分布) の学習データを、棋譜から作る。
 * <p>
 * 設定の app.load.target.* の棋譜ごとに、app.db.all のフォルダの下の {@value #BIN_DIR} に
 * train_名前.bin (学習用) と val_名前.bin (確認用) を書く。棋譜より新しいファイルがあれば飛ばす。
 * 使うのは floodgate の棋譜だけ。定跡や自己対局の棋譜からは、局面を選ばない (空のファイルになる)。
 * </p>
 * 1 局面の形 (リトルエンディアン。A004_create_policy.py が同じ形で読む):
 * <ul>
 * <li>マスごとの駒の番号 81 バイト (0 は駒なし)、持ち駒の枚数 14 バイト、利き 162 × float16 (InputGen の入力を詰めたもの)</li>
 * <li>指し手の番号 short ({@link MoveLabel})、手数 short</li>
 * <li>確認用だけ: 合法手の数 short、合法手の番号 {@value #LEGAL_MAX} × short (余りは -1)</li>
 * </ul>
 */
public class A008PolicyWrite {

    /** 学習データを置くフォルダの名前 */
    static final String BIN_DIR = "bin_policy";

    /** floodgate の棋譜の名前の始まり (自己対局の棋譜にもレートの行があるので、名前で見分ける) */
    static final String FLOODGATE = "wdoor+floodgate";

    /** 手番側のレートがこの値以上の指し手だけを手本にする */
    static final float RATE_MIN = 2500;

    /** これより短い棋譜は使わない (手数) */
    static final int MOVES_MIN = 40;

    /** 学習用の棋譜 1 局から選ぶ局面の数 (続いた局面は似ているので、1 局からは少しだけ選ぶ) */
    static final int POSITIONS = 8;

    /** 確認用に使う棋譜の割合 (%) */
    static final int VAL_PERCENT = 1;

    /** 学習用に使う棋譜の割合 (%) */
    static final int TRAIN_PERCENT = 50;

    /** 学習用の 1 局面の大きさ (バイト) */
    static final int TRAIN_BYTES = 81 + 14 + 162 * 2 + 2 + 2;

    /** 確認用に書く合法手の数の上限 (将棋の合法手は最大 593 手) */
    static final int LEGAL_MAX = 600;

    /** 確認用の 1 局面の大きさ (バイト) */
    static final int VAL_BYTES = TRAIN_BYTES + 2 + LEGAL_MAX * 2;

    /** 同時に読む棋譜のファイルの数 */
    private static final int THREADS = 3;

    /** 持ち駒の枚数の最大 (InputGen が割っている数。歩、香、桂、銀、金、角、飛) */
    private static final int[] HAND_MAX = {18, 4, 4, 4, 4, 2, 2};

    /** 駒の種類の数 (先手と後手) */
    private static final int KOMA_KINDS = 28;

    /** 棋譜 1 局の処理 */
    @FunctionalInterface
    interface GameReader {
        /** 棋譜を読む
         * @param name 棋譜の名前
         * @param csa 棋譜の中身
         * @throws IOException 書き込めない場合
         */
        void read(String name, byte[] csa) throws IOException;
    }

    /** 棋譜の使い道 */
    enum Use { TRAIN, VAL, NONE }

    /** 1 つの棋譜から読んだもの
     * @param rates 先手と後手のレート (分からなければ 0)
     * @param moves 指し手
     * @param end 終局の理由 (無ければ空)
     */
    record Game(float[] rates, List<String> moves, String end) {
    }

    /** 学習データのフォルダ
     * @return フォルダ
     * @throws IOException 設定を読めない場合
     */
    static Path binDir() throws IOException {
        final String all = MyPropertiesAccess.toLocalPath(MyPropertiesAccess.getString(PropertyDefine.APP_DB_ALL));
        return Paths.get(all).getParent().resolve(BIN_DIR);
    }

    /** 棋譜の使い道を、名前だけから決める (棋譜を足しても、今までの棋譜の使い道は変わらない)
     * @param name 棋譜の名前
     * @return 使い道
     */
    static Use useOf(String name) {
        final CRC32 crc = new CRC32();
        crc.update(name.substring(name.lastIndexOf('/') + 1).getBytes(StandardCharsets.UTF_8));
        final long percent = crc.getValue() % 100;
        return (percent < VAL_PERCENT) ? Use.VAL : (percent < VAL_PERCENT + TRAIN_PERCENT) ? Use.TRAIN : Use.NONE;
    }

    /** 棋譜を読む
     * @param csa 棋譜の中身
     * @return 読んだもの
     */
    static Game parse(String csa) {
        final float[] rates = new float[2];
        final List<String> moves = new ArrayList<>();
        String end = "";
        for (String line : csa.split("\r?\n")) {
            if (line.startsWith("'black_rate:")) {
                rates[0] = rate(line);
            } else if (line.startsWith("'white_rate:")) {
                rates[1] = rate(line);
            } else if (line.matches("[+-]\\d{4}[A-Z]{2}.*")) {
                moves.add(line.substring(0, 7));
            } else if (line.startsWith("%")) {
                end = line.trim();
                break;
            }
        }
        return new Game(rates, moves, end);
    }

    /** レートの行から値を取り出す
     * @param line 'black_rate:名前:値 の行
     * @return レート (数でなければ 0)
     */
    private static float rate(String line) {
        try {
            return Float.parseFloat(line.substring(line.lastIndexOf(':') + 1).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 使う局面の手数を選ぶ。棋譜の名前から決めるので、何度動かしても同じになる
     * @param name 棋譜の名前
     * @param size 指し手の数
     * @param use 使い道 (確認用は、序盤、中盤、終盤から 1 つずつ)
     * @return 手数 (0 から)
     */
    static List<Integer> choose(String name, int size, Use use) {
        final Random random = new Random(name.hashCode());
        if (use == Use.VAL) {
            final List<Integer> list = new ArrayList<>();
            for (int[] range : new int[][] {{0, 30}, {30, 60}, {60, size}}) {
                final int max = Math.min(range[1], size);
                if (range[0] < max) {
                    list.add(range[0] + random.nextInt(max - range[0]));
                }
            }
            return list;
        }
        final TreeSet<Integer> set = new TreeSet<>();
        for (int i = 0; (i < POSITIONS * 3) && (set.size() < POSITIONS); i++) {
            set.add(random.nextInt(size));
        }
        return List.copyOf(set);
    }

    /** 1 局から局面を選んで書く
     * @param name 棋譜の名前
     * @param csa 棋譜の中身
     * @param use 使い道 (TRAIN か VAL)
     * @param out 書き込む先
     * @return 書いた局面の数
     * @throws IOException 書き込めない場合
     */
    static int writeGame(String name, String csa, Use use, OutputStream out) throws IOException {
        final Game game = parse(csa);
        final int size = game.moves().size();
        if ((size < MOVES_MIN) || (Math.max(game.rates()[0], game.rates()[1]) < RATE_MIN)
                || TableDefine.STRING_NOT_LEARN.contains(game.end())) {
            return 0;
        }
        final List<Table> tables = new ArrayList<>(size);
        Table now = new Table(null, 0);
        for (String move : game.moves()) {
            tables.add(now);
            now = new Table(now, Table.changeTeStringToInt(move));
        }
        final InputGen inputGen = new InputGen();
        int count = 0;
        for (int at : choose(name, size, use)) {
            final Table table = tables.get(at);
            if (game.rates()[table.getSide()] < RATE_MIN) {
                continue;
            }
            final byte[] row = toRow(inputGen, table, Table.changeTeStringToInt(game.moves().get(at)), at, use);
            if (row != null) {
                out.write(row);
                count++;
            }
        }
        return count;
    }

    /** 1 局面分のバイト列を作る
     * @param inputGen 入力を作るもの
     * @param table 局面
     * @param te 指した手
     * @param turn 手数
     * @param use 使い道 (VAL なら合法手も付ける)
     * @return バイト列。番号にできない手や、合法手に無い手なら null
     */
    static byte[] toRow(InputGen inputGen, Table table, int te, int turn, Use use) {
        final MoveLabel label = new MoveLabel(table);
        final int answer = label.toIndex(te);
        if (answer < 0) {
            return null;
        }
        final ByteBuffer row = ByteBuffer.allocate((use == Use.VAL) ? VAL_BYTES : TRAIN_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        inputGen.updateTable(table);
        putInput(row, inputGen.getInput());
        row.putShort((short) answer).putShort((short) turn);
        if (use == Use.VAL) {
            final List<AbstractTable> children = table.createChild();
            if (LEGAL_MAX < children.size()) {
                return null;
            }
            row.putShort((short) children.size());
            boolean found = false;
            for (AbstractTable child : children) {
                final int index = label.toIndex(table.getNewTe(child.table));
                found |= index == answer;
                row.putShort((short) index);
            }
            while (row.hasRemaining()) {
                row.putShort((short) -1);
            }
            if (!found) {
                return null;
            }
        }
        return row.array();
    }

    /** 入力を詰めて書く (そのまま float で書くより 30 倍小さい)
     * @param row 書き込む先
     * @param input InputGen の入力
     */
    private static void putInput(ByteBuffer row, float[] input) {
        for (int p = 0; p < 81; p++) {
            int id = 0;
            for (int c = 0; c < KOMA_KINDS; c++) {
                if (input[p * InputGen.MAX_CHANNEL + c] != 0) {
                    id = c + 1;
                }
            }
            row.put((byte) id);
        }
        for (int c = 0; c < HAND_MAX.length * 2; c++) {
            row.put((byte) Math.round(input[KOMA_KINDS + c] * HAND_MAX[c % HAND_MAX.length]));
        }
        for (int p = 0; p < 81; p++) {
            for (int d = 0; d < 2; d++) {
                row.putShort(Float.floatToFloat16(input[p * InputGen.MAX_CHANNEL + InputGen.DANGER_CHANNEL + d]));
            }
        }
    }

    /** 棋譜のファイル (zip か 7z) の中の、CSA の棋譜を順に読む
     * @param archive 棋譜のファイル
     * @param reader 棋譜 1 局の処理 (使わない棋譜は渡さない)
     * @throws IOException 読めない場合
     */
    static void readArchive(File archive, GameReader reader) throws IOException {
        final String extension = TableDefine.getExtension(archive.getName());
        if ("zip".equals(extension)) {
            try (ZipFile zip = new ZipFile(archive)) {
                final Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    final ZipEntry entry = entries.nextElement();
                    if (isTarget(entry.getName(), entry.isDirectory())) {
                        try (InputStream is = zip.getInputStream(entry)) {
                            reader.read(entry.getName(), is.readAllBytes());
                        }
                    }
                }
            }
        } else if ("7z".equals(extension)) {
            try (SevenZFile file = new SevenZFile.Builder().setFile(archive).get()) {
                final byte[] buffer = new byte[8192];
                SevenZArchiveEntry entry;
                while ((entry = file.getNextEntry()) != null) {
                    if (isTarget(entry.getName(), entry.isDirectory())) {
                        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        int n;
                        while ((n = file.read(buffer)) > 0) {
                            bytes.write(buffer, 0, n);
                        }
                        reader.read(entry.getName(), bytes.toByteArray());
                    }
                }
            }
        } else {
            throw new IOException("Unsupported extension ex=" + extension);
        }
    }

    /** 使う棋譜か
     * @param name 名前
     * @param directory フォルダなら true
     * @return 使うなら true
     */
    static boolean isTarget(String name, boolean directory) {
        return !directory && name.startsWith(FLOODGATE, name.lastIndexOf('/') + 1)
                && name.endsWith("." + TableDefine.EXTENSION_CSA) && (useOf(name) != Use.NONE);
    }

    /** 1 つの棋譜のファイルから、学習用と確認用のファイルを作る。最後まで書けてから、本来の名前に変える
     * @param archive 棋譜のファイル
     * @param dir 学習データのフォルダ
     * @throws IOException 読み書きできない場合
     */
    static void write(File archive, Path dir) throws IOException {
        final String stem = archive.getName().substring(0, archive.getName().lastIndexOf('.'));
        final Path train = dir.resolve("train_" + stem + ".bin");
        final Path val = dir.resolve("val_" + stem + ".bin");
        // 確認用を後から名前を変えるので、確認用が棋譜より新しければ、両方できている
        if (Files.exists(train) && Files.exists(val)
                && (archive.lastModified() <= val.toFile().lastModified())) {
            System.out.println("skipping f=" + train);
            return;
        }
        final Path trainTemp = dir.resolve("train_" + stem + ".tmp");
        final Path valTemp = dir.resolve("val_" + stem + ".tmp");
        final int[] counts = new int[2];
        try (OutputStream trainOut = new BufferedOutputStream(Files.newOutputStream(trainTemp), 1 << 20);
             OutputStream valOut = new BufferedOutputStream(Files.newOutputStream(valTemp), 1 << 20)) {
            readArchive(archive, (name, csa) -> {
                final Use use = useOf(name);
                counts[use.ordinal()] += writeGame(name, new String(csa, StandardCharsets.UTF_8), use,
                        (use == Use.VAL) ? valOut : trainOut);
            });
        }
        Files.move(trainTemp, train, StandardCopyOption.REPLACE_EXISTING);
        Files.move(valTemp, val, StandardCopyOption.REPLACE_EXISTING);
        System.out.println("policy data f=" + archive + " train=" + counts[0] + " val=" + counts[1]);
    }

    /**
     * メイン処理
     * @param ignoredArg arg (使わない)
     * @throws IOException 読み書きできない場合
     * @throws InterruptedException 割り込まれた場合
     */
    public static void main(String[] ignoredArg) throws IOException, InterruptedException {
        final Path dir = binDir();
        Files.createDirectories(dir);
        final List<String> targets = A001DBCreate.selectTargets(
                MyPropertiesAccess.getMap(PropertyDefine.APP_LOAD_TARGET).values());
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (String target : targets) {
                final File archive = new File(MyPropertiesAccess.toLocalPath(target));
                futures.add(pool.submit(() -> {
                    write(archive, dir);
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } catch (ExecutionException e) {
            throw new IOException("Policy の学習データを作れません", e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }
}
