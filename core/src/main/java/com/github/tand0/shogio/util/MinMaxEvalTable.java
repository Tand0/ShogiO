package com.github.tand0.shogio.util;

import java.util.Locale;

/** min/max用の評価データ */
public class MinMaxEvalTable extends AbstractTable implements Comparable<MinMaxEvalTable> {
    /** 評価値 (先手勝率)。探索中は探索結果で上書きされ、次の探索の並び替えに使う */
    public float eval;

    /** 静的評価値 (先手勝率)。モデルの推論結果で、探索結果では上書きしない */
    public float staticEval;

    /** 手数 */
    public final long nowLevel;

    /** 子局面のキャッシュ (探索エンジンの高速化用。生成順のまま保持する) */
    public MinMaxEvalTable[] childCache = null;

    /**
     * コンストラクタ
     * @param table 局面テーブル
     * @param eval 評価値 (先手勝率)
     * @param nowLevel 手数
     */
    public MinMaxEvalTable(Table table, float eval, long nowLevel) {
        super(table);
        this.eval = eval;
        this.staticEval = eval;
        this.nowLevel = nowLevel;
    }

    /**
     * 手数の取得
     * @return 手数
     */
    public long nowLevel() {
        return nowLevel;
    }

    /**
     * テーブルの表示 (先手勝率と手数を付ける)
     * @param oldTable 移動前の局面テーブル
     * @return 表示用の手
     */
    @Override
    public String display(Table oldTable) {
        return super.display(oldTable) +
                String.format(Locale.getDefault(),
                        " %6.2f%% te:%,d",
                        eval * 100, nowLevel());
    }

    /** 同じか？
     * 局面が同じ、または評価値が同じなら同じとみなす
     * @param o 比較対象
     * @return true:同じ、 false:同じでない
     */
    @Override
    public boolean equals(Object o) {
        // 評価値の比較を先にする (局面の比較より軽い。結果は前と同じ)
        if ((o instanceof MinMaxEvalTable ett) && (Float.compare(ett.eval, this.eval) == 0)) {
            return true;
        }
        return super.equals(o); // 局面が同じなら同じになる
    }
    /** 手番側にとって良い手が先になるように比較する
     * 評価値が同じ場合と、局面が同じ場合は 0 (前の実装で局面テーブルで比較する処理は、equals() が先に 0 を返すので使われていなかった)
     * @param o 比較対象
     * @return 小さい場合は負、同じ場合は 0、大きい場合は正
     */
    @Override
    public int compareTo(MinMaxEvalTable o) {
        // 評価値の比較を先にして、評価値が違うときだけ局面を比べる (結果は前と同じ)。
        // 評価値が同じ、または局面が同じなら 0
        final int c = Float.compare(o.eval, this.eval);
        if ((c == 0) || this.table.equals(o.table)) {
            return 0;
        }
        return (this.table.getSide() == 0)
                ? ((c > 0) ? -1 : 1)
                : ((c > 0) ? 1 : -1);
    }
}
