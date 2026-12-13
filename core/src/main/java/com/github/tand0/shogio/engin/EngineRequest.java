package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;

/**
 * 将棋エンジンへのリクエスト値
 *
 * @param forResult   処理が終わった時の打ち返し先
 * @param turn        手数
 * @param addTableList 初期局面から現在までの手テーブルのリスト
 * @param display     表示モードの場合 true
 * @param targetTime  ターゲット時間
 */
public record EngineRequest(SendListener forResult,
                            int turn,
                            List<? extends AbstractTable> addTableList,
                            boolean display,
                            long targetTime) {
}
