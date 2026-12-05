package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import java.io.IOException;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** 学習したテーブルを合算する。
 * 重複したテーブルがある場合はここで消す。
 * 全て先手番に変更する
 */
public class A005DBDivide extends DBBase {

    /** レイヤ― */
    private final InputGen inputGen = new InputGen();


    /** コンストラクタ
     */
    public A005DBDivide() {
    }

    /**
     * メイン処理
     * @param arg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] arg) throws SQLException, IOException {
        String where;
        long oneWin = TableDefine.ONE_WIN;  // 最小重み
        //
        A005DBDivide db = new A005DBDivide();
        //
        // 悪手と１手だけなのをこちらで保存する
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_BAD, PropertyDefine.APP_DB_ALL});
        where = " WHERE NOT (("  + oneWin + " < win) OR (" + oneWin + " < los)) OR (turn = 0);";
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_REMAIN);
        db.run();
        //
        // 2局面以上あるのをこちらで保存する
        db.setLoadDB(new String[]{PropertyDefine.APP_DB_ALL});
        where = " WHERE (("  + oneWin + " < win) OR (" + oneWin + " < los));";
        db.setSelectSql(SELECT_ALL_TABLE + where);
        db.setCountSql(COUNT_TABLE + where);
        db.setSaveDB(PropertyDefine.APP_DB_TOTAL);
        db.run();
        //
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

    @Override
    public void createSaveData(
            MainDatabase base,
            PreparedStatement ps1,
            PreparedStatement ps2,
            TableKey tableKey,
            long win, long los,
            long turn, long max) throws SQLException {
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
