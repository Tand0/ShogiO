package com.github.tand0.shogio.engin;

/**
 * 思考の時間切れなどを計るための時計。
 * System.currentTimeMillis() は、端末の時刻が自動で補正されると進んだり戻ったりするので、
 * 対局中に補正されると、考える時間がずれてしまう。
 * そこで、起動したときの時刻に System.nanoTime() で計った経過時間を足して、必ず同じ速さで進むようにする
 */
public final class EngineClock {

    /** このクラスを最初に使ったときの時刻 (ミリ秒) */
    private static final long BASE_MS = System.currentTimeMillis();

    /** このクラスを最初に使ったときの System.nanoTime() */
    private static final long BASE_NANO = System.nanoTime();

    /** インスタンスは作らない */
    private EngineClock() {
    }

    /** 今の時刻。値は System.currentTimeMillis() とほぼ同じだが、端末の時刻が補正されても影響を受けない
     * @return 今の時刻 (ミリ秒)
     */
    public static long now() {
        return BASE_MS + ((System.nanoTime() - BASE_NANO) / 1_000_000L);
    }
}
