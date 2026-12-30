package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.OldNewTable;

/**
 * マニュアルエンジンへの指示要求
 * @param oldNewTable 移動前と移動後の局面テーブル
 * @param id      エンジンの名称 (Engine.getEngineId() の値)
 * @param turn    次に指す手が何手目か (1～)。棋譜に無い局面などで分からないときは -1
 */
public record MessageManualRequest(OldNewTable oldNewTable, String id, int turn) {

    /** 何手目か分からないときのコンストラクタ
     * @param oldNewTable 移動前と移動後の局面テーブル
     * @param id エンジンの名称 (Engine.getEngineId() の値)
     */
    public MessageManualRequest(OldNewTable oldNewTable, String id) {
        this(oldNewTable, id, -1);
    }
}
