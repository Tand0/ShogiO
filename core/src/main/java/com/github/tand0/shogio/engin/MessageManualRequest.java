package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.OldNewTable;

/**
 * マニュアルエンジンへの指示要求
 * @param oldNewTable 移動前と移動後の局面テーブル
 * @param id      エンジンの名称 (Engine.getEngineId() の値)
 */
public record MessageManualRequest(OldNewTable oldNewTable, String id) {
}
