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

    /**
     * メイン処理
     * @param ignoredArg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws SQLException, IOException {
        String where;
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
     * 盤面を先手番にそろえるとキーが変わり、書き込む順番がばらばらになるので、並べ替えてから書き込む。
     * @return true
     */
    @Override
    protected boolean useSortedWrite() {
        return true;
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
