package com.github.tand0.shogio.util;

/**
 * 移動先 x, y の情報を得る
 */
public class XYFlag {
    /** 移動先 x */
    private final int x;
    /** 移動先 y */
    private final int y;
    /** コンストラクタ
     * @param x 移動先X
     * @param y 移動先Y
     */
    public XYFlag(int x, int y) {
        this.x = x;
        this.y = y;
    }
    /**
     * 移動先x の取得
     * @return 移動先x
     */
    public int x() {
        return this.x;
    }
    /**
     * 移動先y
     * @param side 手番 (0:先手, 1:後手。後手はプラスマイナスが反転する)
     * @return 移動先y
     */
    public int y(int side) {
        return (side == 0) ? y : -y;
    }
}
