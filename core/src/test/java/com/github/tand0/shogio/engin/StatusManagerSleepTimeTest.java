package com.github.tand0.shogio.engin;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** StatusManager.computeSleepTime() (1 手に使う時間の配分) のテスト */
public class StatusManagerSleepTimeTest {

    /** Time_Unit が 1 秒のときの computeSleepTime()
     * @param total 持ち時間 (秒)
     * @param increment 加算時間 (秒)
     * @param byoyomi 秒読み (秒)
     * @param sum 使った時間 (秒)
     * @param moves 自分が指した手の数
     * @return 1 手に使う時間 (秒)
     */
    private static long sleep(long total, long increment, long byoyomi, long sum, int moves) {
        return StatusManager.computeSleepTime(total, increment, byoyomi, 0, sum, moves, 0, 1000L, 256);
    }

    /** 時間制限が無い対局は SLEEP_NO_LIMIT_TIME 秒 */
    @Test
    public void noLimitTest() {
        assertEquals(StatusManager.SLEEP_NO_LIMIT_TIME, sleep(0, 0, 0, 0, 0));
    }

    /** 残りの持ち時間を (45 - 指した手の数) 手で割って配分する。FOCUS_MOVES 手までは 1.8 倍 */
    @Test
    public void totalTimeTest() {
        assertEquals(57, sleep(1500, 0, 0, 0, 0));      // (1500 - 60) / 45 * 1.8 (切り捨て)
        assertEquals(63, sleep(1500, 0, 0, 200, 10));   // (1300 - 60) / 35 * 1.8
        assertEquals(54, sleep(1500, 0, 0, 800, 24));   // (700 - 60) / 21 * 1.8
        assertEquals(32, sleep(1500, 0, 0, 800, 25));   // (700 - 60) / 20
    }

    /** 定跡で指した手は、配分を増やす FOCUS_MOVES 手に数えない。ただし、残りの見込みが MIN_MOVES_LEFT 手になったら増やさない */
    @Test
    public void bookMovesTest() {
        assertFalse(StatusManager.isFocus(25, 0, 256));   // 定跡が無ければ 25 手目まで
        assertTrue(StatusManager.isFocus(25, 1, 256));
        assertFalse(StatusManager.isFocus(26, 1, 256));
        assertTrue(StatusManager.isFocus(29, 15, 256));
        assertFalse(StatusManager.isFocus(30, 15, 256));  // 45 - 30 = 15 手
        assertTrue(StatusManager.isFocus(24, 0, 40));     // 最大手数が短くても、25 手目までは今までと同じ
        assertFalse(StatusManager.isFocus(25, 20, 40));
        assertEquals(57, StatusManager.computeSleepTime(1500, 0, 0, 0, 800, 25, 15, 1000L, 256));  // (700 - 60) / 20 * 1.8
    }

    /** 長い対局では MIN_MOVES_LEFT 手で配分し、残りを急に使い切らない */
    @Test
    public void minMovesLeftTest() {
        assertEquals(22, sleep(1500, 0, 0, 1100, 40));  // (400 - 60) / 15 (45 - 40 = 5 は下限より少ないので 15 手)
        assertEquals(9, sleep(1500, 0, 0, 1300, 80));   // (200 - 60) / 15 (45 - 80 は負なので 15 手)
    }

    /** SLEEP_MAX_TIME 秒を超えない */
    @Test
    public void maxTest() {
        assertEquals(StatusManager.SLEEP_MAX_TIME, sleep(36000, 0, 0, 0, 0));
    }

    /** 残りが少なくても SLEEP_MIN_TIME 秒は考える。ただし時間切れになるなら下限より短くする */
    @Test
    public void minTest() {
        assertEquals(StatusManager.SLEEP_MIN_TIME, sleep(1500, 0, 0, 1490, 60));
        // 残り 3 秒: 下限の 2 秒を使うと残しておく SLEEP_SAFETY_TIME 秒を割るので 1 秒
        assertEquals(1, sleep(1500, 0, 0, 1497, 60));
        assertEquals(1, sleep(1500, 0, 0, 1600, 60)); // 使い過ぎでも 0 や負にしない
    }

    /** 切れ負けでは、最後の SUDDEN_DEATH_RESERVE 秒を下限の時間で指し続けるために残す */
    @Test
    public void suddenDeathReserveTest() {
        // 残り 60 秒は配分に使わないので下限
        assertEquals(StatusManager.SLEEP_MIN_TIME, sleep(1500, 0, 0, 1440, 60));
        // 加算時間か秒読みがあれば残さない (600 / 15 + 10)
        assertEquals(50, sleep(1500, 0, 10, 900, 60));
    }

    /** 秒読みに入ったら、秒読みから SLEEP_SAFETY_TIME 秒を残して使う */
    @Test
    public void byoyomiTest() {
        assertEquals(8, sleep(0, 0, 10, 0, 0));
        assertEquals(8, sleep(600, 0, 10, 600, 40));
        // 持ち時間が残っている間は、配分に秒読みを足す (300 / 25 * 1.8 + 10)
        assertEquals(31, sleep(600, 0, 10, 300, 20));
    }

    /** 加算時間 (フィッシャー) は、その手の分も使う */
    @Test
    public void incrementTest() {
        // 残り 300 + 10 * 5 - 50 = 300 秒 → 300 / 40 * 1.8 + 10 = 23 秒
        assertEquals(23, sleep(300, 10, 0, 50, 5));
        // 残りが 0 なら加算時間も使えない → すぐ指す
        assertEquals(1, sleep(0, 10, 0, 0, 0));
    }

    /** 評価が大きく動いたときに追加できる時間 */
    @Test
    public void extraTimeTest() {
        assertEquals(33, extra(1500, 0, 0, 0, 0));      // 配分 32 秒の 2 倍は 64 秒。57 秒との合計は上限の 90 秒まで
        assertEquals(20, extra(1500, 0, 0, 1288, 57));  // 配分 (212 - 60) / 15 = 10 秒の 2 倍
        assertEquals(0, extra(1500, 0, 0, 1340, 50));  // 残り 78 手を 2 秒ずつ指す時間を割るので延長しない
        assertEquals(0, extra(1500, 0, 0, 1440, 60));   // 取っておく 60 秒には手を付けない
        assertEquals(0, extra(1500, 0, 0, 1600, 60));
        assertEquals(0, extra(0, 0, 0, 0, 0));          // 時間制限なし
        assertEquals(0, extra(600, 0, 10, 600, 40));    // 秒読みに入ったら延長できない
        assertEquals(24, extra(600, 0, 10, 300, 20));   // 配分 300 / 25 の 2 倍 (秒読みは含めない)
    }

    /** 毎手延長し続けても、90 手 (両者で 180 手) までは時間切れにならない */
    @Test
    public void extraTimeNeverRunsOutTest() {
        long sum = 0;
        for (int moves = 0; moves < 90; moves++) {
            final long time = sleep(1500, 0, 0, sum, moves);
            sum += time + StatusManager.computeExtraTime(1500, 0, 0, sum, moves, 1000L, time, 256);
            assertTrue("moves=" + moves + " sum=" + sum, sum < 1500);
        }
    }

    /** 決めた時間より 1 秒早く指す (AFTER_TRANSACTION_TIME) ので、毎手延長しても、最大手数 (256 手) まで時間切れにならない */
    @Test
    public void neverRunsOutUntilMaxMovesTest() {
        for (int total : new int[] {300, 600, 900, 1500}) {
            for (int book : new int[] {0, 14}) {  // 定跡 (0 秒) で指す手の数
                long sum = 0;
                for (int moves = book; moves < 128; moves++) {
                    final long time = sleep(total, 0, 0, sum, moves);
                    final long extra = StatusManager.computeExtraTime(total, 0, 0, sum, moves, 1000L, time, 256);
                    sum += time + extra - 1;
                    assertTrue("total=" + total + " moves=" + moves + " sum=" + sum, sum < total);
                }
            }
        }
    }

    /** Time_Unit が 1 秒のときの computeExtraTime()
     * @param total 持ち時間 (秒)
     * @param increment 加算時間 (秒)
     * @param byoyomi 秒読み (秒)
     * @param sum 使った時間 (秒)
     * @param moves 自分が指した手の数
     * @return 追加して使ってよい時間 (秒)
     */
    private static long extra(long total, long increment, long byoyomi, long sum, int moves) {
        return StatusManager.computeExtraTime(total, increment, byoyomi, sum, moves, 1000L,
                sleep(total, increment, byoyomi, sum, moves), 256);
    }

    /** 配分する手数は、最大手数で頭打ちになる。最大手数を過ぎた対局では使わない */
    @Test
    public void movesLeftTest() {
        for (int maxMoves : new int[] {256, 320}) {  // ふつうの長さの対局では、最大手数で変わらない
            assertEquals(45, StatusManager.computeMovesLeft(0, maxMoves));
            assertEquals(15, StatusManager.computeMovesLeft(60, maxMoves));
        }
        assertEquals(30, StatusManager.computeMovesLeft(0, 60));     // 60 手なら自分は 30 手
        assertEquals(10, StatusManager.computeMovesLeft(150, 320));  // あと 10 手
        assertEquals(5, StatusManager.computeMovesLeft(159, 320));   // 一度に使い切らない
        assertEquals(15, StatusManager.computeMovesLeft(160, 320));
    }

    /** Time_Unit がミリ秒のときも秒で返す */
    @Test
    public void timeUnitTest() {
        assertEquals(57, StatusManager.computeSleepTime(1_500_000, 0, 0, 0, 0, 0, 0, 1L, 256));
    }

    /** 持ち時間がほとんど無くても、考える時間を 0 にしない (0 にするとランダムな手を指してしまう) */
    @Test
    public void thinkTimeTest() {
        assertEquals(9000, StatusManager.computeThinkMs(10, 600_000, 1000L));  // ふだんは 1 秒早く指す
        assertEquals(1000, StatusManager.computeThinkMs(2, 60_000, 1000L));
        // 1 秒未満は切り捨てられるので、残り 1 秒でも考える
        assertEquals(StatusManager.SHORT_THINK_MS, StatusManager.computeThinkMs(1, 1000, 1000L));
        assertEquals(StatusManager.SHORT_THINK_MS, StatusManager.computeThinkMs(1, 60_000, 60_000L));
        // ミリ秒で数える対局では、残りに合わせて短くする
        assertEquals(150, StatusManager.computeThinkMs(1, 3000, 1L));
        assertEquals(0, StatusManager.computeThinkMs(1, -5, 1L));
    }
}
