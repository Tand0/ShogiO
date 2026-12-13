package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;
import java.util.Random;

/** 合法手を探してランダムに指す */
public class EngineRandom extends Engine {
    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_random";
    }

    /** コンストラクタ */
    public EngineRandom() {
        super();
    }

    /** 合法手の中からランダムに１手指す
     * 合法手が無い場合は投了する (移動後の局面テーブルを null にする)
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        Table nowTable = r.addTableList().getLast().table;
        // 合法手の取得
        List<AbstractTable> nextAddTableList = nowTable.createChild();
        Table nextTable;
        if (nextAddTableList.isEmpty()) {
            nextTable = null; // 移動できない⇒投了する
        } else {
            // 合法手の中からランダムな手を得る
            Random rand = new Random();
            int index = rand.nextInt(nextAddTableList.size());
            AbstractTable randomElement = nextAddTableList.get(index);
            //
            nextTable = randomElement.table;
        }
        if (!r.display()) {
            nextAddTableList = null;
        } else {
            // もとに戻す手を先頭の乗せておく
            nextAddTableList.addFirst(new AbstractTable(nowTable));
        }
        float eval = 0.5f;
        this.setNow(new EngineResponse(
                r.turn(), nowTable, nextTable, EngineRandom.class,
                nextAddTableList, eval));
    }
}
