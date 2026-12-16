package com.github.tand0.shogio.usi;

/**
 * 先手と後手の残り時間を数え、USI の go コマンドを作る
 */
public final class UsiClock {
    /** 残り時間 (ミリ秒) [0:先手、1:後手] */
    private final long[] remain = new long[2];

    /** 秒読み (ミリ秒) */
    private final long byoyomiMs;

    /** 1 手ごとに足す時間 (ミリ秒) */
    private final long incrementMs;

    /**
     * 時計を作る
     * @param totalMs 持ち時間 (ミリ秒)
     * @param byoyomiMs 秒読み (ミリ秒)
     * @param incrementMs 1 手ごとに足す時間 (ミリ秒)
     */
    public UsiClock(long totalMs, long byoyomiMs, long incrementMs) {
        remain[0] = totalMs;
        remain[1] = totalMs;
        this.byoyomiMs = byoyomiMs;
        this.incrementMs = incrementMs;
    }

    /**
     * 指した手で使った時間を引く (サーバが送る指し手の ,T の値)
     * @param sente true: 先手が指した
     * @param usedMs 使った時間 (ミリ秒)
     */
    public void spend(boolean sente, long usedMs) {
        final int i = sente ? 0 : 1;
        remain[i] = Math.max(0, remain[i] - usedMs) + incrementMs;
    }

    /**
     * 残り時間
     * @param sente true: 先手
     * @return 残り時間 (ミリ秒)
     */
    public long remain(boolean sente) {
        return remain[sente ? 0 : 1];
    }

    /**
     * USI の go コマンドを作る。
     * 通信の遅れで時間切れにならないように、自分の残り時間と秒読みから marginMs を引いて渡す
     * @param mySente true: 自分が先手
     * @param marginMs 余裕 (ミリ秒)
     * @return {@code go btime 1500000 wtime 1500000 byoyomi 0} など
     */
    public String goCommand(boolean mySente, long marginMs) {
        long btime = remain[0];
        long wtime = remain[1];
        if (mySente) {
            btime = Math.max(0, btime - marginMs);
        } else {
            wtime = Math.max(0, wtime - marginMs);
        }
        if (incrementMs > 0) {
            final long inc = Math.max(0, incrementMs - marginMs);
            return "go btime " + btime + " wtime " + wtime + " binc " + inc + " winc " + inc;
        }
        return "go btime " + btime + " wtime " + wtime + " byoyomi " + Math.max(0, byoyomiMs - marginMs);
    }
}
