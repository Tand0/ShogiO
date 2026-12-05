package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.PropertyDefine;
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

/** DB生成の基底クラス */
public abstract class DBBase extends MyTimer {
    /** 標的とする SQL 文 */
    private String selectSql;

    /** 標的とする count sql 文 */
    private String countSql;

    /** 読み込み先DB名 */
    private String[] loadDB;

    /** 保存先DB名 */
    private String saveDB;

    /** コンストラクタ
     */
    public DBBase() {
    }

    /** 保存先の取得
     * @return 保存先
     */
    final public String getSaveDb() {
        return this.saveDB;
    }

    /** 保存するDB名の設定
     *
     * @param saveDB 保存するDB名
     */
    final protected void setSaveDB(String saveDB) {
        this.saveDB = saveDB;
    }

    /** SQLをselect する文の取得
     *
     * @return  SQLをselect する文
     */
    final public String getSelectSql() {
        return this.selectSql;
    }

    /** SQLを count する文の取得
     *
     * @return  SQLを count する文
     */
    final public String getCountSql() {
        return countSql;
    }


    /** 標的とする count SQL 文の設定
     *
     * @param countSql 標的とする count SQL 文
     */
    final protected void setCountSql(String countSql) {
        this.countSql = countSql;
    }

    /** 標的とする SQL 文の設定
     *
     * @param selectSql 標的とする SQL 文
     */
    final protected void setSelectSql(String selectSql) {
        this.selectSql = selectSql;
    }

    /** 読み込みするDB名の設定
     *
     * @param loadDB ロードするDB名
     */
    final protected void setLoadDB(String[] loadDB) {
        this.loadDB = loadDB;
    }

    /** ターゲット DB の取得
     * @return 保存先
     */
    final public String[] getLoadDb() {
        return this.loadDB;
    }

    /**
     * メイン処理
     * @throws IOException IO Exception
     * @throws SQLException sql exception
     */
    public void run() throws IOException, SQLException {
        String saveDb = MyPropertiesAccess.getString(getSaveDb());
        if (this.fileExists(saveDb)) {
            System.out.println("skip db=" + saveDb);
            return;
        }
        //
        // SQLを開いていく
        for (String targetDBString : getLoadDb()) {
            String targetDB = MyPropertiesAccess.getString(targetDBString);
            System.out.println("run start! load=" + targetDB + " save=" + saveDb);
            //
            SQLiteConfig config = new SQLiteConfig();
            // WAL モードにする // ディスクへの書き込みを高速化
            config.setJournalMode(SQLiteConfig.JournalMode.WAL);
            // OSのディスク書き込み完了を待たずに、次の処理へ進む
            config.setSynchronous(SQLiteConfig.SynchronousMode.OFF);
            // 一時的な作業データを、ディスクではなくメモリ（RAM）上で処理する
            config.setTempStore(SQLiteConfig.TempStore.MEMORY);
            try (Connection connTarget = DriverManager.getConnection(fToU(targetDB),
                    config.toProperties());
                 Statement stmtTarget = connTarget.createStatement(
                         ResultSet.TYPE_FORWARD_ONLY,
                         ResultSet.CONCUR_READ_ONLY)) {
                //
                // 最大値の取得
                long countMax = getCountMax(stmtTarget);
                //
                runSearch(stmtTarget, countMax);
            } catch (SQLException e) {
                System.out.println("f=" + targetDB);
                throw e;
            }
        }
        //
    }

    /**
     * カウント値の取得
     * @param stmtTarget Statement
     * @return カウント値
     * @throws SQLException 例外
     */
    public long getCountMax(Statement stmtTarget) throws SQLException {
        //
        // 最大値の取得
        long countMax;
        System.out.println("count start sql=" + this.getCountSql());
        try (ResultSet rs = stmtTarget.executeQuery(this.getCountSql())) {
            if (rs.next()) {
                countMax = rs.getLong("total_count");
            } else {
                throw new SQLException("rs.next() is false");
            }
        }
        System.out.println("count end count=" + countMax);
        return countMax;
    }

    /**
     * 表に存在する子供を抽出する
     * @param stmtTarget ターゲットとなる DB
     * @param countMax カウント最大値
     * @throws IOException IO Exception
     * @throws SQLException SQL Exception
     */
    public void runSearch(Statement stmtTarget, long countMax) throws IOException,SQLException {
        String saveDb = MyPropertiesAccess.getString(getSaveDb());
        String allDb = MyPropertiesAccess.getString(PropertyDefine.APP_DB_ALL);
        try (MainDatabaseImpl allMainDataBase = new MainDatabaseImpl(fToU(allDb));
             Connection connSave = DriverManager.getConnection(fToU(saveDb))) {
            //
            // 保存一括用セッションの作成
            connSave.setAutoCommit(false);
            //
            // 処理数
            long countNow = 0;
            try (Statement stmtSave = connSave.createStatement()) {
                //
                //
                super.setCountMax(countMax); // カウント設定
                //
                // テーブルがなければ生成する
                System.out.println("create start f=" + saveDb);
                this.createSQL(stmtSave);
                System.out.println("create end f=" + saveDb);
            }

            try (PreparedStatement ps1 = connSave.prepareStatement(INSERT_SQL);
                 PreparedStatement ps2 = connSave.prepareStatement(INSERT_TURN_SQL)) {
                //
                // 初めから削ったDBで処理しているので where はいらない
                final String selectSql = getSelectSql();
                System.out.println(selectSql);
                try (ResultSet rs = stmtTarget.executeQuery(selectSql)) {
                    while (rs.next()) {
                        //
                        // カウントアップ
                        countNow++;
                        //
                        long[] key = new long[4];
                        key[0] = rs.getLong("key1");
                        key[1] = rs.getLong("key2");
                        key[2] = rs.getLong("key3");
                        key[3] = rs.getLong("key4");
                        long win = rs.getLong("win");
                        long los = rs.getLong("los");
                        long turn = 0;
                        long max = 1;
                        try {
                            turn = rs.getLong("turn");
                            max = rs.getLong("max");
                        } catch (SQLException e) {
                            // EMPTY
                        }
                        TableKey tableKey = new TableKey(key);
                        //
                        createSaveData(allMainDataBase, ps1, ps2, tableKey, win, los, turn, max);
                        //
                        printTimer(countNow, connSave, ps1, ps2, getSaveDb());
                    }
                } finally {
                    ps1.executeBatch();
                    ps2.executeBatch();
                }
            } finally {
                connSave.commit();
            }
        }
        //
        System.out.println("run over! sum=" + countMax);
    }

    /**
     * ファイル名からURLに変換する
     * @param fileName ファイル
     * @return url
     */
    public String fToU(String fileName) {
        if (fileName == null) {
            return null;
        }
        return "jdbc:sqlite:" + (new File(fileName)).getAbsolutePath();
    }

    /**
     * INSERT で行追加し、
     * もしも行が既にあるのであれば(= ON CONFLICT ならば)、
     * winとlosの値を「上書」きする
     * @param key キー値
     * @param win 先手勝ち数
     * @param los 後手負け数
     * @param ps1 SQL のセッション
     * @param ps2 SQL のセッション
     * @param turn 先手勝ち数
     * @param max 後手負け数
     * @throws SQLException SQLの例外
     */
    public static void setSQL(long[] key,
                              PreparedStatement ps1, PreparedStatement ps2,
                              long win, long los, long turn, long max)
            throws SQLException {
        ps1.setLong(1, key[0]);
        ps1.setLong(2, key[1]);
        ps1.setLong(3, key[2]);
        ps1.setLong(4, key[3]);
        ps1.setLong(5, win);
        ps1.setLong(6, los);
        ps1.addBatch();
        ps2.setLong(1, key[0]);
        ps2.setLong(2, key[1]);
        ps2.setLong(3, key[2]);
        ps2.setLong(4, key[3]);
        ps2.setLong(5, turn);
        ps2.setLong(6, max);
        ps2.addBatch();
    }

    /** 元データから何かを作って保存する
     * @param base データ取得用全データベース
     * @param ps1 保存用のデータベース
     * @param ps2 保存用のデータベース
     * @param tableKey テーブルキー
     * @param win 先手勝ち数
     * @param los 先手負け数
     * @param turn 手数
     * @param max 局面最大値
     * @throws SQLException SQL Exception
     */
    public abstract void createSaveData(
            MainDatabase base,
            PreparedStatement ps1,
            PreparedStatement ps2,
            TableKey tableKey,
            long win, long los, long turn, long max) throws SQLException;
}
