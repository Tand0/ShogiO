package com.github.tand0.shogio.tab;

import android.content.Context;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;

import java.util.function.ObjIntConsumer;

/**
 * 棋譜を表示用のアダプタ
 */
public class AndEvalAdapter extends AndTurnAdapter {

    /** 行がクリックされた時の通知先 (行の局面と、行の位置を渡す) */
    private final ObjIntConsumer<Table> rowClicked;

    /**
     * コンストラクタ
     * @param context コンテキスト
     * @param resource 1行分のレイアウトのリソース ID
     * @param rowClicked 行がクリックされた時の通知先 (行の局面と、行の位置を渡す)
     */
    public AndEvalAdapter(
            Context context, int resource, ObjIntConsumer<Table> rowClicked) {
        super(context, resource);
        this.rowClicked = rowClicked;
    }

    /** グラフの現在の位置を、クリックされた行に合わせる
     * @param position 行の位置
     * @param table 行の局面
     */
    @Override
    protected void onRowClicked(int position, Table table) {
        this.rowClicked.accept(table, position);
    }

    /** old 要素を取得する
     * @return 1手前のテーブル
     */
    @Override
    public Table getOldTable(int position) {
        if (!this.isEmpty()) {
            AbstractTable aTable = this.getItem(0);
            if (aTable != null) {
                return aTable.table;
            }
        }
        return new Table(null, 0);
    }
}
