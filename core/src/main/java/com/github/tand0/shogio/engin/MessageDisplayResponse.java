package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;

/**
 * TeTable応答 (評価表示用の手テーブルを GUI に渡す)
 * @param teTableList 手テーブルのリスト
 */
public record MessageDisplayResponse(List<? extends AbstractTable> teTableList) {

}
