package com.github.tand0.shogio.util;


import java.util.Locale;

/** 勝ち負け 手テーブル */
public class DatabaseTable extends AbstractTable implements Comparable<DatabaseTable> {
    /** 先手勝数 */
    public final long win;
    /** 先手負数 */
    public final long los;

    /**
     *  先手勝ち数と、先手負け数から勝率を作る
     * 手数が分からないので終盤を想定する
     * @param win 先手勝数
     * @param los 先手負数
     * @return 先手勝率 (勝ち数と負け数が両方 0 の場合は 0.5f)
     */
    public static float getWinLosToRate(long win, long los) {
        long sum = win + los;
        if (sum == 0) {
            return 0.5f;
        }
        // 手数が分からないので終盤を想定する
        return getWinLosToRate(win, los, 0, 1);
    }
    /**
     *  先手勝ち数と、先手負け数から勝率を作る
     * 総手数が分からないので 100 手で決着したとする
     * @param win 先手勝数
     * @param los 先手負数
     * @param turn 手数(0～)
     * @return 先手勝率 (勝ち数と負け数が両方 0 の場合は 0.5f)
     */
    public static float getWinLosToRate(long win, long los, long turn) {
        long sum = win + los;
        if (sum == 0) {
            return 0.5f;
        }
        // 総局数が分からないので x手 で決着したとする
        final long x = 100;
        return getWinLosToRate(win, los, turn, x);
    }


    /**
     *  先手勝ち数と、先手負け数から勝率を作る。
     * ベイズ平滑化した値を渡す。
     *        W + C * P
     *   y = -----------
     *         N + C
     * ここで、
     *   W = 勝ち数 (win)
     *   N = 総局面数 (win + los)
     *   C = 平滑化定数 (5～10が目安)
     *   P = プライオリティ (デフォルト勝率)
     * また、C は手数と総手数で計算する。
     *   C = C_max - (C_max - C_min) * p^α
     * ここで、
     *    C_max = 平滑化関数の最大値 (5～10が目安)
     *    C_min = 平滑化関数の最小値
     *    p = 進行度 (0.0:開始局面, 1.0:最終局面)
     *    α = 信頼度曲線 (1.0:線形, 1.5:終盤に向けて信頼度を上げる)
     * @param win 先手勝数
     * @param los 先手負数
     * @param turn 手数(0～)
     * @param max 総手数(1～)
     * @return 先手勝率 (勝ち数が 0 の場合は 0.0f、負け数が 0 の場合は 1.0f)
     */
    public static float getWinLosToRate(long win, long los, long turn, long max) {
        // 事前の勝率は中立 (0.5) にする。
        // 学習データ (A003DBDivide 以降) では win が「手番側の勝ち」、アプリの DB では「先手の勝ち」
        // なので、どちらにも偏らない値にする
        return getWinLosToRate(win, los, turn, max, 0.5);
    }

    /**
     *  勝ち数と負け数から、事前の勝率 P を指定して勝率を作る (式は上と同じ)。
     * 対局数が少ない局面ほど P に近くなる
     * @param win 勝数
     * @param los 負数
     * @param turn 手数(0～)
     * @param max 総手数(1～)
     * @param prior 事前の勝率 P (win と同じ側から見た勝率。0.0～1.0)
     * @return 勝率 (勝ち数が 0 の場合は 0.0f、負け数が 0 の場合は 1.0f)
     */
    public static float getWinLosToRate(long win, long los, long turn, long max, double prior) {
        if (win == 0) {
            return 0.0f;
        } else if (los == 0) {
            return 1.0f;
        }
        final double total_counts = win + los;
        if (total_counts == 0) {
            return 0.5f;
        }
        final double c_max = 10.0;
        final double c_min = 0.6;
        final double alpha = 1.4;
        if (max == 0) {  // 0除算防止
            return (float) (win / total_counts);
        }
        final double progress = Math.clamp(((turn + 1) / (double) max), 0, 1.0);
        final double c_dt = c_max - (c_max - c_min) * Math.pow(progress, alpha);
        if (total_counts + c_dt == 0) {  // 0除算防止
            return (float) (win / total_counts);
        }
        return (float) ((win + c_dt * prior) / (total_counts + c_dt));
    }

    /**
     * コンストラクタ
     *
     * @param table 局面テーブル
     * @param win 先手勝数
     * @param los 先手負数
     */
    public DatabaseTable(Table table, long win, long los) {
        super(table);
        this.win = win;
        this.los = los;
    }

    /**
     * テーブルの表示 (先手勝率と勝ち数、負け数を付ける)
     * @param oldTable 移動前の局面テーブル
     * @return 表示用の手
     */
    @Override
    public String display(Table oldTable) {
        float eval = getWinLosToRate(win,los);
        return super.table.display(oldTable) +
                String.format(Locale.getDefault(),
                " %6.2f%% w:%,d l:%,d",
                eval * 100, win, los);
    }

    /** 同じか？
     * 局面が同じ、または先手勝率が同じなら同じとみなす
     * @param o 比較対象
     * @return true:同じ、 false:同じでない
     */
    @Override
    public boolean equals(Object o) {
        if (super.equals(o)) {
            return true; // 局面が同じなら同じになる
        }
        if (o instanceof DatabaseTable ett) {
            if (! this.table.equals(ett.table)) {
                return false;  // 手が違うのだから違う
            }
            float eval = getWinLosToRate(win,los);
            float ettEval = getWinLosToRate(ett.win,ett.los);
            return ettEval == eval;
        }
        return false;
    }
    /** 手番側にとって良い手が先になるように比較する
     * 先手勝率が同じ場合は局面テーブルで比較する
     * @param o 比較対象
     * @return 小さい場合は負、同じ場合は 0、大きい場合は正
     */
    @Override
    public int compareTo(DatabaseTable o) {
        if (this.equals(o)) {
            return 0; // 局面が同じなら同じになる
        }
        float diff;
        if (o instanceof DatabaseTable ett) {
            float eval = getWinLosToRate(win,los);
            float ettEval = getWinLosToRate(ett.win,ett.los);
            diff = ettEval - eval;
        } else {
            diff = 0.5f;
        }
        //
        if (diff == 0f) {
            return this.table.compareTo(o.table);
        }
        // 手番に応じて符号を反転
        return (this.table.getSide() == 0)
                ? (diff > 0 ? -1 : 1)
                : (diff > 0 ? 1 : -1);
    }
    /** 局面を左右反転させる
     *
     * @return 左右反転した手テーブル
     */
    public DatabaseTable flippingHorizontal() {
        return new DatabaseTable(this.table.flippingHorizontal(), this.win, this.los);
    }
    /** 局面を上下反転させる
     * 先手と後手が入れ替わるので、勝ち数と負け数も入れ替える
     *
     * @return 上下反転した手テーブル
     */
    public DatabaseTable flippingVertical() {
        return new DatabaseTable(this.table.flippingVertical(), this.los, this.win);
    }
}
