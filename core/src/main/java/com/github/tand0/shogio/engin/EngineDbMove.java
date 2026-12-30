package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.DatabaseInfo;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.EvalMoveResult;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.TableInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** 定跡がある場合、探索する。
 * これは実際に対戦で指すときは使いません
  */
public class EngineDbMove extends Engine {

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_db_move";
    }


    /** データベース */
    private final MainDatabase db;

    /** コンストラクタ
     * @param db データベース
     */
    public EngineDbMove(MainDatabase db) {
        this.db = db;
    }

    /** 合法手それぞれの定跡の評価を表示用リストにする
     * 指し手は作らない。データベースに無い合法手は、リストに入れない。1 つも無ければ何もしない
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        TreeSet<DatabaseInfo> displayTeTableSet;  // 手番の側にとって良い手が先になる
        if (r.display()) {
            displayTeTableSet = new TreeSet<>();
        } else {
            displayTeTableSet = null;
        }
        float eval = 0.5f;
        boolean found = false;  // 定跡にある手が 1 つでもあったか
        for (TableInfo addTable : r.addTableList().getLast().table.createChild()) {
            TableKey key = new TableKey(addTable.table);
            long[] result = db.getData(key.getKey());
            if (result == null) {
                continue; // 定跡に無い手
            }
            found = true;
            EvalMoveResult moveResult = TableDefine.getEvalMoveList(
                    db, addTable.table, result[0], result[1]);
            if (r.display()) {
                //
                DatabaseInfo evalTable = new DatabaseInfo(
                        addTable.table, moveResult.win(), moveResult.los());
                displayTeTableSet.add(evalTable);
            }
        }
        if (!found) {
            return; // 定跡にある手が無い
        }
        List<TableInfo> displayAddTableList;
        if (r.display()) {
            // 表示モードの時はこちら
            displayAddTableList =  new ArrayList<>(displayTeTableSet);
            // 評価値は、一番良い手の値にする (一覧に出る勝率と同じ計算)
            final DatabaseInfo best = displayTeTableSet.first();
            eval = DatabaseInfo.getWinLosToRate(best.win, best.los);
            // 先頭に前局面を乗せる
            displayAddTableList.addFirst(r.addTableList().getLast());
        } else {
            displayAddTableList = null;
        }
        this.setNow(new EngineResponse(
                r.turn(), r.addTableList().getLast().table, null, EngineDatabase.class,
                displayAddTableList, eval));
    }
}
