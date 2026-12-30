package com.github.tand0.shogio.util;

import java.util.Locale;

/** min/max用の評価データ */
public class MinMaxEvalTable extends AbstractTable implements Comparable<MinMaxEvalTable> {
    /** 評価値 (先手勝率)。探索中は探索結果で上書きされ、次の探索の並び替えに使う */
    public float eval;

    /** 静的評価値 (先手勝率)。モデルの推論結果で、探索結果では上書きしない */
    public float staticEval;

    /** 手数 (分からないときは負の値) */
    public final long nowLevel;

    /** 子局面のキャッシュ (探索エンジンの高速化用。生成順のまま保持する) */
    public MinMaxEvalTable[] childCache = null;

    /** 置換表: 値が無い */
    public static final byte TT_NONE = 0;

    /** 置換表: ttValue は正確な値 */
    public static final byte TT_EXACT = 1;

    /** 置換表: 本当の値は ttValue 以上 (β 以上で打ち切った) */
    public static final byte TT_LOWER = 2;

    /** 置換表: 本当の値は ttValue 以下 (α 以下だった) */
    public static final byte TT_UPPER = 3;

    /** 置換表: 読んだ値の種類 (TT_NONE, TT_EXACT, TT_LOWER, TT_UPPER) */
    private byte ttBound = TT_NONE;

    /** 置換表: 値を求めたときの残りの読み深さ (0 は静止探索だけ) */
    private byte ttDepth = 0;

    /** 置換表: 読んだ値 (先手勝率) */
    private float ttValue = 0f;

    /** 置換表: この局面で前に一番良かった手 (無ければ null)。次に読むとき最初に読む */
    public MinMaxEvalTable ttBest = null;

    /**
     * 置換表に読んだ値を入れる。読みを途中で打ち切った値は入れないこと
     * @param depth 残りの読み深さ
     * @param value 読んだ値
     * @param alpha 読み始めたときの α 値
     * @param beta 読み始めたときの β 値
     */
    public void storeTt(int depth, float value, float alpha, float beta) {
        this.ttDepth = (byte) depth;
        this.ttValue = value;
        this.ttBound = (value <= alpha) ? TT_UPPER : (beta <= value) ? TT_LOWER : TT_EXACT;
    }

    /**
     * 置換表の値を、読み直す代わりに使えるか
     * @param depth 残りの読み深さ
     * @param alpha α 値
     * @param beta β 値
     * @return true: ttValue() をそのまま探索の結果にして良い
     */
    public boolean canUseTt(int depth, float alpha, float beta) {
        if (this.ttDepth != depth) {
            return false;
        }
        return switch (this.ttBound) {
            case TT_EXACT -> true;
            case TT_LOWER -> beta <= this.ttValue;
            case TT_UPPER -> this.ttValue <= alpha;
            default -> false;
        };
    }

    /**
     * 置換表の値の取得
     * @return 読んだ値 (先手勝率)
     */
    public float ttValue() {
        return this.ttValue;
    }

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
     * テーブルの表示 (先手勝率と手数を付ける。手数が分からないときは、手数を付けない)
     * @param oldTable 移動前の局面テーブル
     * @return 表示用の手
     */
    @Override
    public String display(Table oldTable) {
        return super.display(oldTable) +
                String.format(Locale.getDefault(), " %6.2f%%", eval * 100) +
                ((nowLevel() < 0) ? "" : String.format(Locale.getDefault(), " te:%,d", nowLevel()));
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
