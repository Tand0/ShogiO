package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.InputGen;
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
        return (divide <= 1) || (Long.remainderUnsigned(A005DBWrite.hash(key) >>> 32, divide) == 0);
    }

    /** 中盤の局面を間引く割合の分母 (0 は、中盤の局面を選ぶ処理ではない) */
    private int middleDivide = 0;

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
