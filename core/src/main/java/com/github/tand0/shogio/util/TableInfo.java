package com.github.tand0.shogio.util;

/**
 * 局面テーブル (Table) に付けた情報。
 * 評価値や勝敗の数などを持つものは、このクラスを継承して作る
 */
public class TableInfo {
    /** 局面テーブル */
    public final Table table;

    /**
     * コンストラクタ
     * @param table 局面テーブル
     */
    public TableInfo(Table table) {
        this.table = table;
    }

    /** 同じ局面か？(手が同じで無くても、局面が同じなら同じとみなす)
     * @param x 比較対象 (TableInfo または Table)
     * @return true:同じ、 false:同じでない
     */
    @Override
    public boolean equals(Object x) {
        if (x == this) return true;
        if (x instanceof TableInfo t) {
            // 手が同じで無くても、局面が同じなら重複扱い
            return this.table.equals(t.table);
        }
        if (x instanceof Table) {
            return table.equals(x);
        }
        return false;
    }

    /**ハッシュコード
     * @return ハッシュコード
     */
    @Override
    public int hashCode() {
        return table.hashCode();
    }

    /**
     * テーブルの表示
     * @param oldTable 移動前の局面テーブル
     * @return 表示用の手 (漢字の文字列/CSA 形式の文字列)
     */
    public String display(Table oldTable) {
        return table.display(oldTable);
    }
}
