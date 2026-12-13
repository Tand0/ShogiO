package com.github.tand0.shogio.mark;

import com.github.tand0.shogio.engin.EngineExplorerMinMax;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;

import java.util.Set;

/**
 * 計測用の EngineExplorerMinMax。
 * findTableDeferred() と evaluatePending() を上書きして、呼ばれた回数と掛かった時間を数える。
 * 探索の中身は EngineExplorerMinMax のまま変えない。
 */
public class MarkExplorerMinMax extends EngineExplorerMinMax {
    /** findTableDeferred() が呼ばれた回数 (= 合法手生成で作られた子局面の数) */
    public long childCount = 0;

    /** findTableDeferred() に掛かった時間 (ナノ秒。工場の検索、clone、MinMaxEvalTable の作成) */
    public long childNanos = 0;

    /** evaluatePending() が呼ばれた回数 (= 推論のバッチの数) */
    public long evalCount = 0;

    /** evaluatePending() に掛かった時間 (ナノ秒。推論とその前後の処理) */
    public long evalNanos = 0;

    /** コンストラクタ
     * @param tensoInterface TensorFlow のインタフェース (計測ではダミーを渡す)
     * @param topOpBadTeableSet ダメな手の局面テーブルのセット
     */
    public MarkExplorerMinMax(TensoInterface tensoInterface, Set<AbstractTable> topOpBadTeableSet) {
        super(tensoInterface, topOpBadTeableSet);
    }

    /** 計測値を 0 に戻す */
    public void resetCounter() {
        childCount = 0;
        childNanos = 0;
        evalCount = 0;
        evalNanos = 0;
    }

    @Override
    protected MinMaxEvalTable findTableDeferred(Table child, int nowLevel) {
        final long start = System.nanoTime();
        final MinMaxEvalTable result = super.findTableDeferred(child, nowLevel);
        childNanos += System.nanoTime() - start;
        childCount++;
        return result;
    }

    @Override
    protected void evaluatePending() {
        final long start = System.nanoTime();
        super.evaluatePending();
        evalNanos += System.nanoTime() - start;
        evalCount++;
    }
}
