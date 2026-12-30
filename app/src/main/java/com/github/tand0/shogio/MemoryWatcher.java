package com.github.tand0.shogio;

/**
 * 端末のメモリ不足を見張って、知らせる時期を決める。
 * Android 14 からは、表に出ているアプリにメモリ不足の通知 (onTrimMemory() の TRIM_MEMORY_RUNNING_LOW など) が
 * 来ないので、EngineHost が定期的に端末の状態を調べて、ここに渡す
 */
final class MemoryWatcher {

    /** 端末の状態を調べる間隔 (ミリ秒) */
    static final long CHECK_MS = 2_000;

    /** メモリ不足が続いているときに、もう一度知らせるまでの時間 (ミリ秒)。
     * 減らした効果が出る前に続けて減らさないように、間を空ける */
    static final long REPEAT_MS = 30_000;

    /** 前に知らせた時刻 */
    private long last;

    /** 前に調べたときに、メモリが足りなかったなら true */
    private boolean low;

    /** 知らせるかを決める
     * @param nowLow 今、メモリが足りないなら true
     * @param now 今の時刻 (ミリ秒。端末の時計の補正の影響を受けないもの)
     * @return 知らせるなら true
     */
    boolean check(boolean nowLow, long now) {
        final boolean notify = nowLow && (!low || (REPEAT_MS <= now - last));
        low = nowLow;
        if (notify) {
            last = now;
        }
        return notify;
    }
}
