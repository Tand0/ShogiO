package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;

import java.util.List;

/**
 * 棋譜用の応答
 */
public record EngineKifuResponse(List<? extends AbstractTable> displayList) {
    /**
     * 棋譜用の応答
     *
     * @param displayList デバッグリスト。
     *                    null: 将棋サーバとの対戦処理の場合
     *                    non-null: GUIからの指示で要求された場合
     */
    public EngineKifuResponse {
        // 別のスレッドが読んでいる間に、対局が進んで元のリストが変わっても困らないように、写しを取る
        displayList = (displayList == null) ? null : List.copyOf(displayList);
    }

    /**
     * 棋譜リストの取得
     *
     * @return デバッグリスト
     */
    @Override
    public List<? extends AbstractTable> displayList() {
        return this.displayList;
    }
}
