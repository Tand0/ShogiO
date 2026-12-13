package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.PnDnTable;
import com.github.tand0.shogio.util.AbstractTable;

import java.util.ArrayList;
import java.util.List;

/** 詰みエンジン */
public class EnginePnDn extends Engine {

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_mate";
    }

    /** コンストラクタ */
    public EnginePnDn() {
        super();
    }

    /** 詰み筋を探索して１手指す
     * 詰みが見つかった場合は先手勝率を 1.0f または 0.0f にする
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        //
        if (r == null) {
            fail(null);
            return; // r が入ってなければ終了
        }
        // テーブルを取得する
        AbstractTable lastTable = r.addTableList().getLast();
        if (lastTable == null) {
            fail(r);
            return; // データ取れない
        }
        //
        PnDnTable target = emi.createNow(lastTable.table);
        //
        // displayするか否か設定する
        List<AbstractTable> displayList;
        if (r.display()) { // 詰み筋を表示ルーチン側に渡す
            displayList = new ArrayList<>();
            if (target != null) {
                displayList.add(target);
            }
        } else {
            // 表示モードで無い場合はクリア
            displayList = null;
        }
        // 結果を出す
        if (target != null) {
            int or = 0;
            float eval;
            if (target.getPn(or) == 0) {
                eval = (lastTable.table.getSide() == 0) ? 1.0f : 0.0f;
            } else {
                eval = 0.5f;
            }
            this.setNow(new EngineResponse(
                    r.turn(), lastTable.table, target.table, EnginePnDn.class,
                    displayList, eval));
        }
    }

    /** 詰みエンジン実装 */
    private final EnginePnDnImpl emi = new EnginePnDnImpl() {
        /** 探索を終了するべきか？
         * @return true:キューに要求が来た、または時間に到達した
         */
        @Override
        public boolean isEnd() {
            return EnginePnDn.this.isInterruptOrTimeout();
        }
    };
}
