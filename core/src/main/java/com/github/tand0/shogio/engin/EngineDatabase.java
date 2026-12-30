package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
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

    /** 定跡の中で、手番側の勝ち数が最も多い手を指す
     * (DB の値は勝ちと負けの重み付きの合計なので、winCount() で勝ち数に戻してから比べる)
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
            // 手番側の勝ち数が最も多い手を選ぶ
            // 勝ち数が 0 の手 (負けた対局でしか指されていない手) は選ばない。
            // 選べる手が無ければ指し手を返さず、ほかのエンジン (探索など) に任せる
            double best = 0;
            for (AbstractTable addTable : nextAddTableList) {
                if (Repetition.judge(r.addTableList(), addTable.table) != Repetition.Result.NONE) {
                    continue;  // 千日手になる手は、探索に任せる (引き分けでよいかは評価値による)
                }
                TableKey tableKey = new TableKey(addTable.table);
                long[] key = tableKey.getKey();
                long[] winLos = db.getData(key);
                if (winLos != null) {
                    long win = winLos[0];
                    long los = winLos[1];
                    double now = (side == 0) ? winCount(win, los) : winCount(los, win);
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

    /** 手番側の勝ち数を、DB の値から計算する
     * DB には、1 局ごとに「勝った側に ONE_WIN、負けた側に ONE_LOS」が足されている
     * (引き分けは両方に ONE_LOS)。そのため手番側の値 = ONE_WIN × 勝ち数 + ONE_LOS × 負け数 となり、
     * そのまま比べると負けた対局も数に入ってしまう。2 つの値から勝ち数だけを取り出す。
     * (同じ局面が繰り返された対局などで値を少し下げているので、おおよその値になる)
     * @param mine 手番側の値 (先手なら win、後手なら los)
     * @param theirs 相手側の値
     * @return 手番側の勝ち数 (0 以上)
     */
    static double winCount(long mine, long theirs) {
        final double w = TableDefine.ONE_WIN;
        final double l = TableDefine.ONE_LOS;
        // mine = w*勝ち + l*負け、theirs = l*勝ち + w*負け を、勝ちについて解く
        return Math.max(0, (w * mine - l * theirs) / (w * w - l * l));
    }
}
