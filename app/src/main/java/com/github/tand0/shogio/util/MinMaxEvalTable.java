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
        if (super.equals(o)) {
            return true; // 局面が同じなら同じになる
        }
        if (o instanceof MinMaxEvalTable ett) {
            return Float.compare(ett.eval, this.eval) == 0;
        }
        return false;
    }
    /** 手番側にとって良い手が先になるように比較する
     * 評価値が同じ場合は局面テーブルで比較する
     * @param o 比較対象
     * @return 小さい場合は負、同じ場合は 0、大きい場合は正
     */
    @Override
    public int compareTo(MinMaxEvalTable o) {
        if (this.equals(o)) {
            return 0; // 局面が同じなら同じになる
        }
        float diff;
        if (o instanceof MinMaxEvalTable ett) {
            diff = Float.compare(ett.eval, this.eval);
        } else {
            diff = 0.5f;
        }
        //
        if (diff == 0f) {
            return table.compareTo(o.table);
        }
        // 手番に応じて符号を反転
        return (this.table.getSide() == 0)
                ? (diff > 0 ? -1 : 1)
                : (diff > 0 ? 1 : -1);
    }
}
