package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.BadMoveResult;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import java.io.IOException;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** 悪手を学習させる */
public class A004DBBadMove extends DBBase {
    /** コンストラクタ
     */
    public A004DBBadMove() {
    }

    /**
     * メイン処理
     * @param arg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] arg) throws SQLException, IOException {
        A004DBBadMove db = new A004DBBadMove();
        String where = db.getBorder();
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_ALL});
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_BAD);
        db.run();
    }

    /** border の取得
     *
     * @return border
     */
    public String getBorder() {
        int border;
        try {
            // データが大すぎるのでボーダーを x 倍にする
            int x = 10;
            border = MyPropertiesAccess.getInt(PropertyDefine.APP_BORDER) * x;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return " WHERE ("  + border + " < (win + los)) and (win != 0) and (los != 0);";
    }

    @Override
    public void createSaveData(
            MainDatabase base,
            PreparedStatement ps1,
            PreparedStatement ps2,
            TableKey tableKey,
            long win, long los,
            long turn, long max) throws SQLException {
        Table table = tableKey.createTable();
        BadMoveResult result = TableDefine.getBadMoveList(base, table);
        if (result == null) {
            return;
        }
        //
        for (AbstractTable teTable : result.tableList()) {
            // 悪手を保存する
            tableKey = new TableKey(teTable.table);
            setSQL(tableKey.getKey(), ps1, ps2, result.win(), result.los(),0, 1);
        }
    }
}
