package com.github.tand0.shogio.engin;

/**
 * 将棋サーバとの接続の状態が変わったことを GUI に知らせる (接続している間だけ画面を消さないようにする)
 * @param connected true: 接続を始めた、false: 接続を閉じた
 */
public record ConnectionResponse(boolean connected) {
}
