package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.List;

/** 棋譜上の評価値を表示する */
public class EngineRecordEval extends Engine {
    /** TensorFlow のインタフェース */
    private final TensoInterface tensoInterface;

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_turn";
    }

    /** コンストラクタ
     * @param tensoInterface TensorFlow のインタフェース
     */
    public EngineRecordEval(TensoInterface tensoInterface) {
        super();
        this.tensoInterface = tensoInterface;
    }

    /** 棋譜の各局面の評価値を TensorFlow で求めて表示用リストを作る
     * 指し手は作らない
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        //
        if (r == null) {
            return; // r が入ってなければ終了
        }
        //
        if (r.addTableList().isEmpty()) {
            return; // データ取れない
        }
        //
        List<AbstractTable> displayList = r.display() ? new ArrayList<>() : null;
        if (r.display()) {
            //
            // 棋譜の局面をまとめて推論する
            List<Table> tables = new ArrayList<>(r.addTableList().size());
            for (AbstractTable addTable : r.addTableList()) {
                tables.add(addTable.table);
            }
            Float[] results = this.tensoInterface.runCompiledModelBatch(tables);
            // 最初の局面が何手目を指した後か。turn は「次に指す手が何手目か」なので、最後の局面は turn - 1 手目を指した後
            final int first = r.turn() - r.addTableList().size();
            for (int i = 0; i < r.addTableList().size() ; i++) {
                AbstractTable addTable = r.addTableList().get(i);
                Float result = results[i];
                if (result == null) {
                    continue; // 初期化が終わってない
                }
                MinMaxEvalTable eTable = new MinMaxEvalTable(
                        addTable.table, result, (r.turn() < 0) ? -1 : (first + i));
                displayList.add(eTable);
            }
        }
        this.setNow(new EngineResponse(
                r.turn(), r.addTableList().getLast().table, null, EngineDatabase.class,
                displayList, 0.5f));
    }
}
