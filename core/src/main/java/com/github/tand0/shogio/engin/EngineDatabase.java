package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 定跡がある場合、定跡の結果を渡す */
public class EngineDatabase extends Engine {

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_database";
    }

    /** ダメな手の局面テーブルのセット */
    private final Set<AbstractTable> topOpBadTeableSet;

    /** データベース */
    private final MainDatabase db;

    /** コンストラクタ
     * @param db データベース
     * @param topOpBadTeableSet ダメな手の局面テーブルのセット
     */
    public EngineDatabase(MainDatabase db, Set<AbstractTable> topOpBadTeableSet) {
        super();
        this.db = db;
        this.topOpBadTeableSet = topOpBadTeableSet;
    }

    /** 定跡の中で、手番側の勝数が最も多い手を指す
     * ダメな手は除く。定跡が無い場合は投了する (移動後の局面テーブルを null にする)
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        Table nowTable = r.addTableList().getLast().table;
        List<AbstractTable> nextAddTableList = nowTable.createChild();
        nextAddTableList.removeAll(this.topOpBadTeableSet); // ダメな手は外す
        List<AbstractTable> displayAddTableList = (r.display()) ?  new ArrayList<>() : null;
        Table nextTable;
        float eval = 0.5f;
        int side = nowTable.getSide();
        if (nextAddTableList.isEmpty()) {
            nextTable = null;
        } else {
            nextTable = null;
            // 単純に指してる手が多い方を選ぶ
            long best = Integer.MIN_VALUE;
            for (AbstractTable addTable : nextAddTableList) {
                TableKey tableKey = new TableKey(addTable.table);
                long[] key = tableKey.getKey();
                long[] winLos = db.getData(key);
                if (winLos != null) {
                    long win = winLos[0];
                    long los = winLos[1];
                    long now = (side == 0) ? win : los;
                    if (best < now) {
                        best = now;
                        nextTable = addTable.table;
                        eval = ((win + los) == 0) ?
                                0.5f : (float) win / (float) (win + los);
                    }
                    if (r.display()) {
                        // 表示モードの時はこちら
                        displayAddTableList.add(
                                new DatabaseTable(addTable.table, win, los));
                    }
                }
            }
            if (r.display()) {
                // 表示モードの時はこちら
                displayAddTableList = displayAddTableList.stream()
                        .map(x -> (DatabaseTable) x)
                        .sorted(Comparator.comparing(
                                x -> Integer.MAX_VALUE - x.win - x.los))
                        .collect(Collectors.toList());
                // 先頭に前局面を乗せる
                displayAddTableList.addFirst(new AbstractTable(nowTable));
            }
        }
        this.setNow(new EngineResponse(
                r.turn(), nowTable, nextTable, EngineDatabase.class,
                displayAddTableList, eval));
    }
}
