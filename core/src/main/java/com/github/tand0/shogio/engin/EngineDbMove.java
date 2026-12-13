package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.EvalMoveResult;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
     * 指し手は作らない。データベースから取れない合法手があれば何もしない
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        Set<DatabaseTable> displayTeTableSet;
        if (r.display()) {
            displayTeTableSet = new TreeSet<>();
        } else {
            displayTeTableSet = null;
        }
        float eval = 0.5f;
        for (AbstractTable addTable : r.addTableList().getLast().table.createChild()) {
            TableKey key = new TableKey(addTable.table);
            long[] result = db.getData(key.getKey());
            if (result == null) {
                return; // DBが取れなかった
            }
            EvalMoveResult moveResult = TableDefine.getEvalMoveList(
                    db, addTable.table, result[0], result[1]);
            if (r.display()) {
                //
                DatabaseTable evalTable = new DatabaseTable(
                        addTable.table, moveResult.win(), moveResult.los());
                displayTeTableSet.add(evalTable);
                eval = DatabaseTable.getWinLosToRate(moveResult.win(), moveResult.los(), r.turn());
                //
            }
        }
        List<AbstractTable> displayAddTableList;
        if (r.display()) {
            // 表示モードの時はこちら
            displayAddTableList =  new ArrayList<>(displayTeTableSet);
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
