package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import org.sqlite.SQLiteConfig;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/** 学習したテーブルを合算する。
 * 重複したテーブルがある場合はここで消す。
 * 全て先手番に変更する
 */
public class A003DBDivide extends DBBase {

    /** レイヤ― */
    private final InputGen inputGen = new InputGen();


    /** コンストラクタ
     */
    public A003DBDivide() {
    }

    /** 2 局以上に出てきた局面の条件。
     * 1 局分の値は最大で ONE_WIN + ONE_LOS (勝ち (ONE_WIN, ONE_LOS) / 負け (ONE_LOS, ONE_WIN))
     * なので、合計がそれを超えたら 2 局以上とみなす。
     * ※ 以前は「win か los が ONE_WIN を超える」だったが、1 勝 1 敗の局面 (ONE_WIN, ONE_WIN) が
     *    1 局だけの扱いになってしまうので、合計で見るようにした
     */
    static final String MULTI_GAME_CONDITION =
            "((" + (TableDefine.ONE_WIN + TableDefine.ONE_LOS) + ") < (win + los))";

    /** 1 局だけの局面を選ぶ where 句。
     * 2 局以上に出てきた局面は、初期局面 (turn = 0) も含めて TOTAL だけに入れる
     * (以前は初期局面を REMAIN にも入れていたので、学習データに 2 回入っていた)
     * @return where 句
     */
    static String remainWhere() {
        return " WHERE NOT " + MULTI_GAME_CONDITION + ";";
    }

    /** 2 局以上に出てきた局面を選ぶ where 句
     * @return where 句
     */
    static String totalWhere() {
        return " WHERE " + MULTI_GAME_CONDITION + ";";
    }

    /** 中盤の局面を選ぶ where 句 (REMAIN の DB に使う)。
     * どちらが勝ったかでは選ばない (負けた側の局面だけを選ぶと、どの局面も悪いと覚えてしまう)。
     * win か los が 0 の局面 (勝敗が確定している局面) は、A004DBSearch が探索しないので入れない
     * @param turnMin 手数の下限
     * @param turnMax 手数の上限
     * @return where 句
     */
    static String middleWhere(int turnMin, int turnMax) {
        return " WHERE (t.turn BETWEEN " + turnMin + " AND " + turnMax + ") AND (0 < m.win) AND (0 < m.los);";
    }

    /** 間引くときに選ぶ局面か。局面のキーのハッシュ値だけで決めるので、棋譜を足して DB を作り直しても、
     * 同じ局面は同じように選ばれ、探索済みの値を使い回せる
     * @param key 局面のキー (4 つ)
     * @param divide 間引く割合の分母 (1 以下なら全部選ぶ)
     * @return 選ぶ場合は true
     */
    static boolean isPicked(long[] key, int divide) {
        // 推定用を決める isValidation() と同じハッシュ値なので、上位のビットを使って、推定用の割合が偏らないようにする
        return (divide <= 1) || (Long.remainderUnsigned(A006DBWrite.hash(key) >>> 32, divide) == 0);
    }

    /** 中盤の局面を間引く割合の分母 (0 は、中盤の局面を選ぶ処理ではない) */
    int middleDivide = 0;

    /**
     * メイン処理
     * @param ignoredArg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws SQLException, IOException {
        String where;
        //
        // REMAIN と TOTAL を両方作る場合は、1 回の読み込みで中盤の局面と一緒に作る (下の処理は「skip」になる)
        divideTogether();
        //
        A003DBDivide db = new A003DBDivide();
        //
        // １手だけなのをこちらで保存する
        // 以前は 悪手の DB も追加していたが、悪手の DB を作る処理 (A004DBBadMove) ごと削除した。
        db.setLoadDB(new String[]{ PropertyDefine.APP_DB_ALL});
        where = remainWhere();
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_REMAIN);
        db.run();
        //
        // 2局面以上あるのをこちらで保存する
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_ALL});
        where = totalWhere();
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_TOTAL);
        db.run();
        //
        // 1 局だけの局面から、中盤の局面を選んで保存する (A004DBSearch が読み直し、学習に多めに混ぜる)
        createMiddle();
        //
        // 推論用に２個抽出する
        Table table = new Table(null,0);
        long[] key1 = (new TableKey(table)).getKey();
        where = String.format(" WHERE (t.key1=0x%x AND t.key2=0x%x AND t.key3=0x%x AND t.key4=0x%x) ",
                key1[0], key1[1], key1[2], key1[3]);
        table = new Table(table, Table.changeTeStringToInt("+2726FU"));
        key1 = (new TableKey(table)).getKey();
        where += String.format(" OR (t.key1=0x%x AND t.key2=0x%x AND t.key3=0x%x AND t.key4=0x%x) ",
                key1[0], key1[1], key1[2], key1[3]);
        table = new Table(table, Table.changeTeStringToInt("-8384FU"));
        key1 = (new TableKey(table)).getKey();
        where += String.format(" OR (t.key1=0x%x AND t.key2=0x%x AND t.key3=0x%x AND t.key4=0x%x) ",
                key1[0], key1[1], key1[2], key1[3]);
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_ALL});
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_ESTIMATE);
        db.run();
    }

    /**
     * REMAIN と TOTAL が両方とも無いか古ければ、元の DB を 1 回だけ読んで、中盤の局面の DB と一緒に作る。
     * 片方だけ作り直す場合は何もしない (main() の続きの処理が 1 つずつ作る)
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    private static void divideTogether() throws SQLException, IOException {
        final File all = new File(MyPropertiesAccess.getString(PropertyDefine.APP_DB_ALL));
        final File remain = new File(MyPropertiesAccess.getString(PropertyDefine.APP_DB_REMAIN));
        final File total = new File(MyPropertiesAccess.getString(PropertyDefine.APP_DB_TOTAL));
        if (isUpToDate(remain, List.of(all)) || isUpToDate(total, List.of(all))) {
            return;
        }
        if (isMiddleEnabled()) {
            new A003DBDivide().divide(all, remain, total,
                    new File(MyPropertiesAccess.getString(PropertyDefine.APP_DB_MIDDLE)),
                    Math.max(1, MyPropertiesAccess.getInt(PropertyDefine.APP_DB_MIDDLE_DIVIDE)),
                    MyPropertiesAccess.getInt(PropertyDefine.APP_DB_MIDDLE_TURN_MIN),
                    MyPropertiesAccess.getInt(PropertyDefine.APP_DB_MIDDLE_TURN_MAX));
        } else {
            new A003DBDivide().divide(all, remain, total, null, 1, 0, 0);
        }
    }

    /** 1 回の読み込みで作る DB の 1 つ分。作りかけの名前で書き、finish() で本来の名前に変える */
    private static class Output implements AutoCloseable {
        /** 本来の DB のファイル */
        private final File file;
        /** 作りかけの DB のファイル */
        private final File temp;
        /** 接続 */
        private final Connection conn;
        /** 作業用の表 (mytable) に入れる */
        private final PreparedStatement ps1;
        /** 作業用の表 (turntable) に入れる */
        private final PreparedStatement ps2;

        /** コンストラクタ
         * @param file 本来の DB のファイル
         * @param timer 表を作るのに使う
         * @throws SQLException SQL Exception
         * @throws IOException 前回の作りかけの DB を消せない場合
         */
        Output(File file, MyTimer timer) throws SQLException, IOException {
            this.file = file;
            this.temp = tempDbOf(file);
            deleteTempDb(temp);
            conn = DriverManager.getConnection("jdbc:sqlite:" + temp.getAbsolutePath(), bulkWriteConfig().toProperties());
            try {
                conn.setAutoCommit(false);
                try (Statement stmt = conn.createStatement()) {
                    timer.createSQL(stmt);
                    createStageTables(stmt);
                }
                ps1 = conn.prepareStatement(STAGE_INSERT_SQL);
                ps2 = conn.prepareStatement(STAGE_TURN_INSERT_SQL);
            } catch (SQLException e) {
                conn.close();
                throw e;
            }
        }

        /** 作業用の表に 1 行を入れる */
        void add(long[] key, long win, long los, long turn, long max) throws SQLException {
            setSQL(key, ps1, ps2, win, los, turn, max);
        }

        /** 主キーの順に並べ替えて書き込み、接続を閉じて、本来の名前に変える
         * @param timer 時刻の表示と書き込みに使う
         * @param middle 中盤の局面だけを残す条件 (null なら全部残す)
         */
        void finish(MyTimer timer, String middle) throws SQLException, IOException {
            timer.commit(conn, ps1, ps2);
            ps1.close();
            ps2.close();
            System.out.println("write f=" + file);
            writeSorted(conn, timer);
            if (middle != null) {
                keepOnly(middle);
            }
            conn.close();
            if (file.exists()) {
                deleteOldDb(file);
            }
            commitTempDb(temp, file);
        }

        /** 条件に合う局面だけを残す
         * @param where SELECT_ALL_TABLE に続ける where 句
         */
        private void keepOnly(String where) throws SQLException {
            try (Statement stmt = conn.createStatement()) {
                stmt.executeUpdate("CREATE TEMP TABLE keep AS " + SELECT_ALL_TABLE + where);
                stmt.executeUpdate("DELETE FROM main.mytable;");
                stmt.executeUpdate("DELETE FROM main.turntable;");
                stmt.executeUpdate("INSERT INTO main.mytable SELECT key1, key2, key3, key4, win, los FROM temp.keep"
                        + " ORDER BY key1, key2, key3, key4;");
                stmt.executeUpdate("INSERT INTO main.turntable SELECT key1, key2, key3, key4, turn, max FROM temp.keep"
                        + " ORDER BY key1, key2, key3, key4;");
            }
            conn.commit();
            conn.setAutoCommit(true);
            // 前の文が残っていると VACUUM できないので、閉じてから新しく作る
            try (Statement stmt = conn.createStatement()) {
                stmt.executeUpdate("VACUUM main;");  // 消した局面の分だけファイルを小さくする
            }
        }

        /** 接続を閉じる (finish() の後なら何もしない) */
        @Override
        public void close() throws SQLException {
            conn.close();
        }
    }

    /**
     * 元の DB を 1 回だけ読んで、REMAIN、TOTAL、中盤の局面の DB を作る。
     * 1 つずつ作る場合 (main() の続きの処理) と同じ中身になる
     * @param all 元の DB
     * @param remain 1 局だけの局面の DB
     * @param total 2 局以上に出てきた局面の DB
     * @param middle 中盤の局面の DB (作らない場合は null)
     * @param divide 中盤の局面を間引く割合の分母
     * @param turnMin 中盤の手数の下限
     * @param turnMax 中盤の手数の上限
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    void divide(File all, File remain, File total, File middle, int divide, int turnMin, int turnMax)
            throws SQLException, IOException {
        System.out.println("divide start! load=" + all);
        final SQLiteConfig config = readOnlyConfig();
        config.setTempStore(SQLiteConfig.TempStore.MEMORY);
        try (Output remainOut = new Output(remain, this);
             Output totalOut = new Output(total, this);
             Output middleOut = (middle == null) ? null : new Output(middle, this)) {
            try (Connection conn = DriverManager.getConnection(toReadOnlyUrl(all.getPath()), config.toProperties());
                 Statement stmt = conn.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                // 途中経過の表示に使うだけなので、時間のかかる COUNT(*) ではなく、最後の行の番号を使う
                try (ResultSet rs = stmt.executeQuery("SELECT MAX(rowid) FROM mytable;")) {
                    setCountMax(rs.next() ? rs.getLong(1) : 0);
                }
                long countNow = 0;
                try (ResultSet rs = stmt.executeQuery(SELECT_ALL_TABLE + ";")) {
                    while (rs.next()) {
                        countNow++;
                        final TableKey tableKey = new TableKey(new long[] {
                                rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)});
                        final long[] key = inputGen.createInputGenKey(tableKey).getKey();
                        // 後手番の局面は、先手番にそろえるときに先後が入れ替わるので、勝ちと負けも入れ替える
                        final boolean sente = (tableKey.getSide() == 0);
                        final long win = rs.getLong(sente ? 5 : 6);
                        final long los = rs.getLong(sente ? 6 : 5);
                        final long turn = rs.getLong(7);
                        final long max = rs.getLong(8);
                        // MULTI_GAME_CONDITION と同じ条件
                        if (TableDefine.ONE_WIN + TableDefine.ONE_LOS < win + los) {
                            totalOut.add(key, win, los, turn, max);
                        } else {
                            remainOut.add(key, win, los, turn, max);
                            // 手数と勝敗の条件は、同じ局面を合算した後の値で見るので、ここでは間引くだけにする
                            if ((middleOut != null) && isPicked(key, divide)) {
                                middleOut.add(key, win, los, turn, max);
                            }
                        }
                        if ((countNow % COMMIT_ROWS) == 0) {
                            commit(remainOut.conn, remainOut.ps1, remainOut.ps2);
                            commit(totalOut.conn, totalOut.ps1, totalOut.ps2);
                            if (middleOut != null) {
                                commit(middleOut.conn, middleOut.ps1, middleOut.ps2);
                            }
                        }
                        printTimer(countNow, null, null, null, "divide");
                    }
                }
            }
            remainOut.finish(this, null);
            totalOut.finish(this, null);
            // 中盤の局面は REMAIN より新しくないと、作り直しになるので、最後に書く
            if (middleOut != null) {
                middleOut.finish(this, middleWhere(turnMin, turnMax));
            }
        }
    }

    /** 何行読むたびにコミットするか (たまりすぎるとメモリが足りなくなる) */
    private static final int COMMIT_ROWS = 400_000;

    /**
     * 中盤の局面の DB (app.db.middle) を作る。設定に app.db.middle が無ければ何もしない
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    private static void createMiddle() throws SQLException, IOException {
        if (!isMiddleEnabled()) {
            return;
        }
        final A003DBDivide db = new A003DBDivide();
        db.middleDivide = Math.max(1, MyPropertiesAccess.getInt(PropertyDefine.APP_DB_MIDDLE_DIVIDE));
        final String where = middleWhere(
                MyPropertiesAccess.getInt(PropertyDefine.APP_DB_MIDDLE_TURN_MIN),
                MyPropertiesAccess.getInt(PropertyDefine.APP_DB_MIDDLE_TURN_MAX));
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_REMAIN});
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_MIDDLE);
        db.run();
    }

    /** 中盤の局面を読み直して学習に混ぜるか (設定に app.db.middle があるか)
     * @return 設定があれば true
     * @throws IOException 設定を読めない場合
     */
    static boolean isMiddleEnabled() throws IOException {
        // getString は、キーが無いとキーの名前をそのまま返す
        return !PropertyDefine.APP_DB_MIDDLE.equals(MyPropertiesAccess.getString(PropertyDefine.APP_DB_MIDDLE));
    }

    /**
     * 盤面を先手番にそろえるとキーが変わり、書き込む順番がばらばらになるので、並べ替えてから書き込む。
     * @return true
     */
    @Override
    protected boolean useSortedWrite() {
        return true;
    }

    @Override
    public void createSaveData(
            PreparedStatement ps1,
            PreparedStatement ps2,
            TableKey tableKey,
            long win, long los,
            long turn, long max) throws SQLException {
        if (0 < middleDivide) {
            // REMAIN の DB は、もう先手番にそろえてある
            if (isPicked(tableKey.getKey(), middleDivide)) {
                setSQL(tableKey.getKey(), ps1, ps2, win, los, turn, max);
            }
            return;
        }
        // 保存する
        TableKey inputKey = inputGen.createInputGenKey(tableKey);
        if (tableKey.getSide() == 0) {
            // 先手番
            setSQL(inputKey.getKey(), ps1, ps2, win, los, turn, max);
        } else {
            // 後手番の場合はレイヤが上下反転して先後も反転しているので
            // win, los も反転させて保存する
            setSQL(inputKey.getKey(), ps1, ps2, los, win, turn, max);
        }
    }
}
