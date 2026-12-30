package com.github.tand0.shogio.engin;

/** エンジンのスレッドを終わらせる要求 (StatusManager が終わるときに送る。この後に送ったものは処理されない) */
public record EngineQuit() {
}
