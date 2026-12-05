package com.github.tand0.shogio.tab;

import android.content.Context;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;

/**
 * 棋譜を表示用のアダプタ
 */
public class AndEvalAdapter extends AndTurnAdapter {

    /**
     * コンストラクタ
     * @param context コンテキスト
     * @param resource 1行分のレイアウトのリソース ID
     */
    public AndEvalAdapter(
            Context context, int resource) {
        super(context, resource);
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
