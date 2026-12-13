package com.github.tand0.shogio.util;

/** 新旧のテーブル
 * @param oldTable 移動前の局面テーブル
 * @param newTable 移動後の局面テーブル
 */
public record OldNewTable(Table oldTable, Table newTable) {}
