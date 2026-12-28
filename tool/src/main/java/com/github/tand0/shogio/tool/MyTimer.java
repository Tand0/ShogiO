package com.github.tand0.shogio.tool;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** タイマー機能を備える */
public class MyTimer {

    /** 局面を生成する
     * SQL文に「IF NOT EXISTS」を付与し、無かったら作成する
     */
    static final String CREATE_TABLE_SQL = """
        CREATE TABLE IF NOT EXISTS mytable (
            key1 INTEGER NOT NULL,
            key2 INTEGER NOT NULL,
            key3 INTEGER NOT NULL,
            key4 INTEGER NOT NULL,
            win INTEGER NOT NULL,
            los INTEGER NOT NULL,
            PRIMARY KEY (key1, key2, key3, key4)
        );""";

    /** 手数情報テーブルの作成 */
    static String CREATE_TURN_TABLE_SQL = """
        CREATE TABLE IF NOT EXISTS turntable (
            key1 INTEGER NOT NULL,
            key2 INTEGER NOT NULL,
            key3 INTEGER NOT NULL,
            key4 INTEGER NOT NULL,
            turn INTEGER NOT NULL,
            max INTEGER NOT NULL,
            PRIMARY KEY (key1, key2, key3, key4)
        );""";

    /** 投入する SQL。同じ局面があれば win と los を加算する。
     * 値が 1 (ONE_LOS) は「回数なし」の印なので足さない。
     * また、今の値が 1 (印のまま) なら、足さずに入れる値で置き換える
     * (足すと印の 1 が回数として残り、入れた順番で勝率が変わってしまうため)
     */
    public static final String INSERT_SQL = """
        INSERT INTO mytable (key1, key2, key3, key4, win, los)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(key1, key2, key3, key4)
            DO UPDATE SET
                win = CASE
                    WHEN excluded.win = 1 THEN mytable.win
                    WHEN mytable.win = 1 THEN excluded.win
                    ELSE mytable.win + excluded.win
            END,
                los = CASE
                    WHEN excluded.los = 1 THEN mytable.los
                    WHEN mytable.los = 1 THEN excluded.los
                    ELSE mytable.los + excluded.los
            END;""";

    /** 総手数 (max) がこの値以下の行は、手数が分からない (棋譜ではない定跡から入れた局面。turn = 0、max = 1) */
    static final long UNKNOWN_TURN_MAX = 1;

    /** 手数 (turntable) を、入れる行で置き換える条件 (INSERT_TURN_SQL と ATTACH_TURN_DATABASE で使う)。
     * 手数が分からない行 (max が UNKNOWN_TURN_MAX 以下) よりも、棋譜の手数を優先する。
     * 両方とも棋譜、または両方とも分からない場合は、小さい方を残す。
     * turn = 0 では見分けない (棋譜の初期局面も 0 なので)。
     * SortedDbMerge.isBetterTurn() と同じ条件にすること。入れる順番で結果は変わらない
     */
    static final String TURN_UPDATE_WHERE =
            "WHERE ((max <= " + UNKNOWN_TURN_MAX + ") AND (" + UNKNOWN_TURN_MAX + " < excluded.max))"
            + " OR (((max <= " + UNKNOWN_TURN_MAX + ") = (excluded.max <= " + UNKNOWN_TURN_MAX + "))"
            + " AND (excluded.turn < turn))";

    /** 投入する SQL。同じ局面があれば、TURN_UPDATE_WHERE の条件で手数を置き換える */
    public static final String INSERT_TURN_SQL = """
        INSERT INTO turntable (key1, key2, key3, key4, turn, max)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(key1, key2, key3, key4)
            DO UPDATE SET
                turn = excluded.turn,
                max  = excluded.max
        """ + TURN_UPDATE_WHERE + ";";

    /** データベースをアタッチする (加算の仕方は INSERT_SQL と同じ)。
     * 主キーの順に並べてから書き込む。ばらばらの順に書き込むと、B-tree のあちこちのページを読み書きして、とても遅い。
     * NOT INDEXED は、並べ替えの代わりに読み込む側の索引をたどる (表をランダムに読む) のを防ぐため。
     * rowid も並べ替えに入れて、同じ局面が何回も出てくる表 (DBBase の作業用の表) でも、入れた順番に処理する
     */
    public static final String ATTACH_DATABASE = """
        INSERT INTO mytable (key1, key2, key3, key4, win, los)
            SELECT key1, key2, key3, key4, win, los FROM a.mytable NOT INDEXED
                WHERE true
                ORDER BY key1, key2, key3, key4, rowid
                ON CONFLICT(key1, key2, key3, key4)
                DO UPDATE SET
                    win = CASE
                        WHEN excluded.win = 1 THEN mytable.win
                        WHEN mytable.win = 1 THEN excluded.win
                        ELSE mytable.win + excluded.win
                    END,
                    los = CASE
                        WHEN excluded.los = 1 THEN mytable.los
                        WHEN mytable.los = 1 THEN excluded.los
                        ELSE mytable.los + excluded.los
                    END;""";

    /** データベースをアタッチする (並べ替えの理由は ATTACH_DATABASE と同じ) */
    public static final String ATTACH_TURN_DATABASE = """
        INSERT INTO turntable (key1, key2, key3, key4, turn, max)
            SELECT key1, key2, key3, key4, turn, max FROM a.turntable NOT INDEXED
                WHERE true
                ORDER BY key1, key2, key3, key4, rowid
                ON CONFLICT(key1, key2, key3, key4)
                DO UPDATE SET
                    turn = excluded.turn,
                    max  = excluded.max
        """ + TURN_UPDATE_WHERE;

    /** データをselectする。
     * ※ 最後の ";" はわざと削除しています。続きで whereを付け加える場合があります
     */
    public static final String SELECT_ALL_TABLE = """
        SELECT m.key1, m.key2, m.key3, m.key4, m.win, m.los, t.turn, t.max FROM mytable m
            INNER JOIN turntable t ON  m.key1 = t.key1 AND m.key2 = t.key2
                AND m.key3 = t.key3 AND m.key4 = t.key4""";

    /** データをcountする。
     * ※ 最後の ";" はわざと削除しています。続きで whereを付け加える場合があります
     */
    public static final String COUNT_TABLE = """
        SELECT COUNT(*) AS total_count FROM mytable m
            INNER JOIN turntable t ON  m.key1 = t.key1 AND m.key2 = t.key2
                AND m.key3 = t.key3 AND m.key4 = t.key4""";

    /** 開始時間 */
    private long startTime = System.currentTimeMillis();

    /** カウント最大値 */
    private long countMax = 0;

    /** カウントした時刻 */
    private long countTime = 0;


    /** カウント最大値と開始時間のセット
     *
     * @param countMax カウント最大値
     */
    public void setCountMax(long countMax) {
        startTime = System.currentTimeMillis();
        this.countMax = countMax;
    }

    /** 実施した保存情報のカウンタ */
    private int printTimerCounter = 0;

    /** 何件存在したら commit するか？(あまり数が多いとJava heap space例外がでる) */
    private static final int printTimerCounterMax = 400000;

    /**
     * commit の実施
     * @param connection コネクション。表示するタイミングで commit してメモリから吐き出す
     * @param ps1 ステートメント、表示するタイミングで executeBatch してメモリから吐き出す
     * @param ps2 ステートメント、表示するタイミングで executeBatch してメモリから吐き出す
     * @throws SQLException SQL Exception
     */
    public void commit(Connection connection, PreparedStatement ps1, PreparedStatement ps2)
            throws SQLException {
        if (ps1 != null) {
            // 一定時間が経過したらバッチ処理
            ps1.executeBatch();
        }
        if (ps2 != null) {
            // 一定時間が経過したらバッチ処理
            ps2.executeBatch();
        }
        if (connection != null) {
            // 一定時間が経過したら保存
            connection.commit();
        }
    }

    /**
     *  途中経過をx分おきに表示する
     * @param countNow カウント数
     * @param connection コネクション。表示するタイミングで commit してメモリから吐き出す
     * @param ps1 ステートメント、表示するタイミングで executeBatch してメモリから吐き出す
     * @param ps2 ステートメント、表示するタイミングで executeBatch してメモリから吐き出す
     * @throws SQLException SQL Exception
     */
    public void printTimer(long countNow, Connection connection,
                           PreparedStatement ps1,
                           PreparedStatement ps2, String message)
            throws SQLException {
        // 途中経過をx分おきに表示する
        long now = System.currentTimeMillis();
        printTimerCounter++;
        if (printTimerCounterMax < printTimerCounter) {
            printTimerCounter = 0; // clear
            commit(connection, ps1, ps2);

        }
        if (countTime + (1000 * 60) < now) {
            //
            countTime = now;
            countMax = Math.max(1, countMax);
            float pCent = 100f * countNow / countMax;
            long baseTime = countTime - startTime;
            long next = baseTime *  (countMax - countNow) / countNow;
            final String b = getTime(now) +
                    "[" + getTimeDiff(baseTime) + "]" +
                    "(" + String.format(Locale.getDefault(), "%.2f", pCent) + "%)" +
                    "->" +
                    "[" + getTimeDiff(next) + "] " +
                    String.format(Locale.JAPANESE,"%,d", countNow) + "/" +
                    String.format(Locale.JAPANESE,"%,d", countMax) + " " +
                    message;
            System.out.println(b);
        }
    }

    /** 時間を文字列に変換する
     * @param currentTimeMillis 現在の時間
     * @return 現在の時間を文字列化したもの
     */
    public String getTime(long currentTimeMillis) {
        // long値をInstantオブジェクトに変換
        Instant instant = Instant.ofEpochMilli(currentTimeMillis);
        //
        // システムのデフォルトタイムゾーン（日本時間など）でLocalDateTimeに変換
        LocalDateTime dateTime = LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        //
        // 表示したい形式（フォーマット）を定義
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        // 文字列に変換して出力
        return "[" + dateTime.format(formatter) + "] ";
        // 出力例: [2026-05-30 17:55:00]
    }

    /**
     * 時間の差分を文字列に変換する
     * @param diff 時間の差分
     * @return 時間の差分を文字列に変換したもの
     */
    public String getTimeDiff(long diff)  {
        // 各単位に変換
        long day = TimeUnit.MILLISECONDS.toDays(diff);
        long hours = TimeUnit.MILLISECONDS.toHours(diff) % 24;
        long minutes = TimeUnit.MILLISECONDS.toMinutes(diff) % 60;
        long seconds = TimeUnit.MILLISECONDS.toSeconds(diff) % 60;
        //
        if (0 < day) {
            // 桁数を揃えて表示 (例: 2 day 00:06:12.300)
            return String.format(Locale.getDefault(), "%d day %02d:%02d:%02d", day, hours, minutes, seconds);
        }
        // 桁数を揃えて表示 (例: 00:06:12.300)
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds);
    }


    /**
     * テーブルを生成する
     * @param stmt ステートメント
     * @throws SQLException SQL Exception
     */
    public void createSQL(Statement stmt) throws SQLException {

        //
        stmt.addBatch(CREATE_TABLE_SQL);
        stmt.addBatch(CREATE_TURN_TABLE_SQL);
        stmt.executeBatch();
    }

    /** ファイルかフォルダが存在したらtrueを返す
     * @param path パス
     * @return true:存在、false:存在しない
     */
    public boolean fileExists(String path) {
        return (new File(path)).exists();
    }

    /**
     * 作ったファイルが、元のファイルのどれよりも新しいか (作り直さなくてよいか)
     * @param target 作ったファイル (DB)
     * @param sources 元のファイル (棋譜の zip や 7z、結合する元の DB。無いファイルは比べない)
     * @return target があり、どの元のファイルよりも古くなければ true
     */
    public static boolean isUpToDate(File target, List<File> sources) {
        if (!target.exists()) {
            return false;
        }
        final long made = target.lastModified();
        for (File source : sources) {
            if (source.exists() && (made < source.lastModified())) {
                return false;
            }
        }
        return true;
    }

    /**
     * 古くなった DB を消す
     * @param db DB のファイル
     * @throws IOException 消せない場合 (ほかのプログラムが開いているなど)
     */
    public static void deleteOldDb(File db) throws IOException {
        if (!db.delete()) {
            throw new IOException("古い DB を消せません (ほかのプログラムが開いていないか確かめてください): " + db);
        }
    }

    /** 作りかけの DB に付ける名前の末尾 */
    public static final String TEMP_SUFFIX = ".tmp";

    /** SQLite が DB の横に作るファイルの末尾 (WAL、共有メモリ、ロールバックジャーナル) */
    private static final String[] SQLITE_SIDE_FILES = {"-wal", "-shm", "-journal"};

    /**
     * 作りかけの DB のファイルを返す。
     * DB は、まずこの名前で作り、最後まで書けてから {@link #commitTempDb(File, File)} で本来の名前に変える。
     * こうすると、途中で止まっても本来の名前のファイルは残らないので、
     * 次の実行で「出来上がっている」と誤って飛ばされることがない。
     * @param db 本来の DB のファイル
     * @return 作りかけの DB のファイル (本来の名前の後ろに {@value #TEMP_SUFFIX} を付けたもの)
     */
    public static File tempDbOf(File db) {
        return new File(db.getPath() + TEMP_SUFFIX);
    }

    /**
     * 前回の実行が途中で止まって残った、作りかけの DB を消す (SQLite が横に作るファイルも消す)。
     * @param tempDb 作りかけの DB のファイル
     * @throws IOException 消せなかったとき
     */
    public static void deleteTempDb(File tempDb) throws IOException {
        Files.deleteIfExists(tempDb.toPath());
        deleteSideFiles(tempDb);
    }

    /**
     * 最後まで書けた作りかけの DB を、本来の名前に変える。
     * 本来の名前のファイルがすでにあるときは置き換える。
     * 接続を閉じた後に呼ぶこと。
     * WAL のファイルが残っているときは、まだ DB 本体に書き込まれていないデータがあるので、名前を変えずに例外にする。
     * @param tempDb 作りかけの DB のファイル
     * @param db 本来の DB のファイル
     * @throws IOException WAL が残っているとき、または名前を変えられなかったとき
     */
    public static void commitTempDb(File tempDb, File db) throws IOException {
        File wal = new File(tempDb.getPath() + "-wal");
        if (wal.exists() && wal.length() > 0) {
            throw new IOException("WAL が残っているので名前を変えられません: " + wal);
        }
        deleteSideFiles(tempDb);
        try {
            Files.move(tempDb.toPath(), db.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempDb.toPath(), db.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        System.out.println("complete f=" + db);
    }

    /**
     * SQLite が DB の横に作るファイル (中身が空のもの) を消す。
     * @param db DB のファイル
     * @throws IOException 消せなかったとき
     */
    private static void deleteSideFiles(File db) throws IOException {
        for (String side : SQLITE_SIDE_FILES) {
            Files.deleteIfExists(Paths.get(db.getPath() + side));
        }
    }
}
