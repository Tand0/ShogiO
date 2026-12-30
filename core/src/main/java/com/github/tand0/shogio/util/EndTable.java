package com.github.tand0.shogio.util;

import java.util.List;

/** 評価の一覧で、もう指す手が無い (勝ち負けが決まっている) 局面を表す行 */
public final class EndTable extends MinMaxEvalTable {
    /** 一覧に出す文 (例: 詰み（後手の負け）) */
    private final String message;

    /** コンストラクタ
     * @param table 局面
     * @param message 一覧に出す文
     * @param eval 先手勝率 (先手の勝ちなら 1、後手の勝ちなら 0)
     */
    private EndTable(Table table, String message, float eval) {
        super(table, eval, -1);
        this.message = message;
    }

    /** 勝ち負けが決まっている局面なら、一覧に出す行を作る
     * @param table 局面
     * @return 一覧に出す行。まだ指せる手がある局面なら null
     */
    public static EndTable of(Table table) {
        final List<AbstractTable> children = table.createChild();
        final boolean win = TableDefine.checkWinTeTableList(table, children);
        if (!win && !children.isEmpty()) {
            return null;
        }
        final boolean sente = table.getSide() == 0;
        // 入玉の点数で決まったのではなく、指せる手が 1 つも無いなら詰み
        final String reason = (!win && table.createChildWithoutDeclare().isEmpty()) ? "詰み" : "終局";
        return new EndTable(table,
                reason + "（" + (sente ? "先手" : "後手") + (win ? "の勝ち" : "の負け") + "）", (sente == win) ? 1f : 0f);
    }

    /**
     * テーブルの表示 (指し手の代わりに、勝ち負けを出す)
     * @param oldTable 移動前の局面テーブル (使わない)
     * @return 表示用の文
     */
    @Override
    public String display(Table oldTable) {
        return message;
    }
}
