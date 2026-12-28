package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.TensoInterface;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 評価値用エンジン */
public class EngineEval extends Engine {

    /** TensorFlow のインタフェース */
    private final TensoInterface tensoInterface;

    /** ダメな手の局面テーブルのセット */
    private final Set<Table> topOpBadTeableSet = new HashSet<>();

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_eval";
    }

    /** コンストラクタ
     *
     * @param tensoInterface TensorFlow のインタフェース
     * @param topOpBadTeableSet ダメな手の局面テーブルのセット
     */
    public EngineEval(TensoInterface tensoInterface, Set<AbstractTable> topOpBadTeableSet) {
        super();
        this.tensoInterface = tensoInterface;
        for (AbstractTable addTable : topOpBadTeableSet) {
            this.topOpBadTeableSet.add(addTable.table);
        }
    }

    /** 合法手を TensorFlow で評価し、評価値が最も良い手を指す
     * ダメな手は推論する前に除く。評価値が取れない手も除く。
     * 詰んだ場合や勝利した場合、評価値が一つも取れない場合は何もしない
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        Table nowTable = r.addTableList().getLast().table;
        //
        // 合法手を集める (ダメな手は推論しないので、ここで除く)
        List<MinMaxEvalTable> childList = nowTable.createChild((table)-> {
                if (topOpBadTeableSet.contains(table)) {
                    return null;  // すでに存在するので見ない
                }
                // tableが書き換わらないように cloneを取る
                return new MinMaxEvalTable(table.clone(), 0.5f, r.turn());
            });
        //
        // まとめて推論する
        List<Table> tables = new ArrayList<>(childList.size());
        for (MinMaxEvalTable child : childList) {
            tables.add(child.table);
        }
        Float[] results = this.tensoInterface.runCompiledModelBatch(tables);
        List<MinMaxEvalTable> evalList = new ArrayList<>(childList.size());
        for (int i = 0; i < results.length; i++) {
            if (results[i] == null) {
                continue;  // 評価値が取れない (モデルが無い) 手は除く
            }
            MinMaxEvalTable child = childList.get(i);
            child.eval = results[i];
            evalList.add(child);
        }
        evalList = evalList.stream() // streamを取る
            .sorted()  // 評価値でソート
            .collect(Collectors.toCollection(ArrayList::new)); // 後で追加できるリストを作る
        if (evalList.isEmpty()) {  // 詰んだ
            return;
        }
        if (TableDefine.checkWinTeTableList(nowTable, evalList)) {  // 勝利した
            return;
        }
        //
        // eval 値を決定する (先にisEmpty()チェックしているのでnullになることはない)
        MinMaxEvalTable target = evalList.getFirst();
        List<AbstractTable> displayList = null;
        if (r.display()) {
            // 表示モードの時はこちら
            // 先頭に前局面を乗せる (評価していないので、評価値は付けない。0 を付けると、グラフが後手の勝ちの棒になる)
            displayList = new ArrayList<>(evalList.size() + 1);
            displayList.add(new AbstractTable(nowTable));
            displayList.addAll(evalList);
        }
        Table nextTable = (target != null) ? target.table : null;
        float eval = (target!= null) ? target.eval : 0.5f;
        this.setNow(new EngineResponse(
                r.turn(), nowTable, nextTable, EngineEval.class,
                displayList, eval));
    }
}
