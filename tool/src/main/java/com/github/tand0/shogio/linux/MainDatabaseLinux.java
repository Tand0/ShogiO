package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.tool.DBBase;
import com.github.tand0.shogio.tool.MyPropertiesAccess;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.PropertyDefine;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** データベースのロード */
public class MainDatabaseLinux implements AutoCloseable, MainDatabase {
    /** コネクション */
    private Connection connSecondSelect;

    /** ステートメント */
    private PreparedStatement preparedStatement;

    /** コンストラクタ。config.properties の app.db.small の DB を開く */
    public MainDatabaseLinux() {
        this(smallDbPath());
    }

    /** コンストラクタ
     * @param dbPath 開く DB のパス (null や無いファイルなら DB 無しで動く)
     */
    public MainDatabaseLinux(String dbPath) {
        System.out.println("database=" + dbPath);
        if ((dbPath == null) || !(new File(dbPath)).isFile()) {
            // SQLite は無いファイルを開くと空の DB を作ってしまうので、開かない
            System.out.println("database not found. run without database");
            return;
        }
        try {
            // 対局のプロセスは DB を閉じずに終わる (System.exit() や強制終了) ので、
            // -wal と -shm を作らない読み取り専用で開く。対局中は DB を作り直さないこと
            connSecondSelect = DriverManager.getConnection(
                    DBBase.toReadOnlyUrl(dbPath), DBBase.readOnlyConfig().toProperties());
            final String selectSql = "SELECT win,los FROM mytable " +
                    "WHERE key1=? and key2=? and key3=? and key4=?;";
            preparedStatement = connSecondSelect.prepareStatement(selectSql);
        } catch (SQLException e) {
            System.out.println(e.getMessage());
            close();
        }
    }

    /** app.db.small の DB のパスを返す。WSL で動くときは E:/... を /mnt/e/... に直す
     * @return DB のパス。設定が読めないときは null
     */
    static String smallDbPath() {
        try {
            return MyPropertiesAccess.toLocalPath(
                    MyPropertiesAccess.getString(PropertyDefine.APP_DB_SMALL));
        } catch (IOException e) {
            System.out.println(e.getMessage());
            return null;
        }
    }
    /** 局面の勝ち数と負け数を返す。
     * 1 つの PreparedStatement を使い回すので、複数のエンジンから同時に呼ばれても混ざらないように synchronized にする。
     * @param key 局面のキー (4 個)
     * @return [win, los]。DB に無いときと読めないときは null
     */
    @Override
    public synchronized long[] getData(long[] key) {
        if (preparedStatement == null) {
            return null;
        }
        try {
            // 条件の値を入れてから検索する
            preparedStatement.setLong(1, key[0]);
            preparedStatement.setLong(2, key[1]);
            preparedStatement.setLong(3, key[2]);
            preparedStatement.setLong(4, key[3]);
            try (ResultSet rs = preparedStatement.executeQuery()) {
                if (rs.next()) {
                    long[] result;
                    long win = rs.getLong("win");
                    long los = rs.getLong("los");
                    result = new long[2];
                    result[0] = win;
                    result[1] = los;
                    return result;
                }
            }
            return null;
        } catch (SQLException e) {
            System.out.println(e.getMessage());
        }
        return null;
    }

    @Override
    public synchronized void close() {
        if (preparedStatement != null) {
            try {
                preparedStatement.close();
            } catch (SQLException e) {
                //EMPTY
            }
            preparedStatement = null;
        }
        if (connSecondSelect != null) {
            try {
                connSecondSelect.close();
            } catch (SQLException e) {
                //EMPTY
            }
            connSecondSelect = null;
        }
    }
}
