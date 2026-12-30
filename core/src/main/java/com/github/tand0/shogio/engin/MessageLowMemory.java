package com.github.tand0.shogio.engin;

/** 端末のメモリが足りないことを状態管理に知らせる (届くたびに、探索の最大局面数を減らす) */
public record MessageLowMemory() {
}
