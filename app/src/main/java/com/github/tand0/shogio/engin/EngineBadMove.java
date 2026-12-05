package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.BadMoveResult;
import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.List;

/** 定跡がある場合、定跡以外の合法手をリストアップする。
  */
public class EngineBadMove extends Engine {

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_bad_move";
    }


    /** データベース */
    private final MainDatabase db;

    /** コンストラクタ
     * @param db データベース
     */
    public EngineBadMove(MainDatabase db) {
        this.db = db;
    }

    /** 悪手の候補を表示用リストにする
     * 指し手は作らない
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        Table table = r.addTableList().getLast().table;
        BadMoveResult b = TableDefine.getBadMoveList(db, table);
        List<AbstractTable> displayAddTableList;
        if (r.display()) {
            displayAddTableList = new ArrayList<>();
            //
            // もとに戻す手を先頭の乗せておく
            displayAddTableList.addFirst(new AbstractTable(table));
            //
            if (b != null) {
                for (AbstractTable addTable : b.tableList()) {
                    DatabaseTable eTable = new DatabaseTable(addTable.table, b.win(), b.los());
                    displayAddTableList.add(eTable);
                }
            }
        } else {
            // 空を返す
            displayAddTableList = null;
        }
        this.setNow(new EngineResponse(
                r.turn(), table, null, EngineDatabase.class,
                displayAddTableList, 0.5f));
    }
}
