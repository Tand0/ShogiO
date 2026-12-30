package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MaxMoves;

import java.util.List;

/**
 * 将棋エンジンへのリクエスト値
 *
 * @param forResult   処理が終わった時の打ち返し先
 * @param turn        手数
 * @param addTableList 初期局面から現在までの手テーブルのリスト
 * @param display     表示モードの場合 true
 * @param targetTime  ターゲット時間
 * @param extendedTargetTime 局面の評価が大きく動いたときに、考えを延長してよいターゲット時間 (targetTime と同じなら延長しない)
 * @param maxMoves    最大手数。達したら引き分け (対局ではないときは MaxMoves.NONE)
 */
public record EngineRequest(SendListener forResult,
                            int turn,
                            List<? extends AbstractTable> addTableList,
                            boolean display,
                            long targetTime,
                            long extendedTargetTime,
                            int maxMoves) {

    /** エンジンのスレッドが読んでいる間に、対局が進んで元のリストが変わっても困らないように、写しを取る。
     * 延長してよい時刻は、ターゲット時間より前にならないようにする */
    public EngineRequest {
        extendedTargetTime = Math.max(targetTime, extendedTargetTime);
        addTableList = (addTableList == null) ? null : List.copyOf(addTableList);
    }

    /**
     * 最大手数が無いリクエスト
     *
     * @param forResult   処理が終わった時の打ち返し先
     * @param turn        手数
     * @param addTableList 初期局面から現在までの手テーブルのリスト
     * @param display     表示モードの場合 true
     * @param targetTime  ターゲット時間
     * @param extendedTargetTime 延長してよいターゲット時間
     */
    public EngineRequest(SendListener forResult, int turn, List<? extends AbstractTable> addTableList,
                         boolean display, long targetTime, long extendedTargetTime) {
        this(forResult, turn, addTableList, display, targetTime, extendedTargetTime, MaxMoves.NONE);
    }

    /**
     * 延長しないリクエスト (最大手数も無い)
     *
     * @param forResult   処理が終わった時の打ち返し先
     * @param turn        手数
     * @param addTableList 初期局面から現在までの手テーブルのリスト
     * @param display     表示モードの場合 true
     * @param targetTime  ターゲット時間
     */
    public EngineRequest(SendListener forResult, int turn, List<? extends AbstractTable> addTableList,
                         boolean display, long targetTime) {
        this(forResult, turn, addTableList, display, targetTime, targetTime);
    }
}
