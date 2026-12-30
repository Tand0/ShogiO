package com.github.tand0.shogio.engin;

/**
 * 対局の状態が変わったことを GUI に知らせる (対局中は、エンジンを動かすボタンを押せないようにする)
 * @param playing true: 対局が始まった、false: 対局が終わり、エンジンも止まった
 */
public record GameStateResponse(boolean playing) {
}
