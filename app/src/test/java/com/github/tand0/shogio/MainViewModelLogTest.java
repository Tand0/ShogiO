package com.github.tand0.shogio;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** MainViewModel.appendAndTrim() (ログの追加と古いログの切り捨て) のテスト */
public class MainViewModelLogTest {

    /** 上限までは、そのまま末尾に足す */
    @Test
    public void appendTest() {
        assertEquals("\na", MainViewModel.appendAndTrim(null, "a"));
        assertEquals("\na\nb", MainViewModel.appendAndTrim("\na", "b"));
    }

    /** 上限を超えたら、行の途中で切らずに LOG_TRIM_LENGTH 文字以下まで捨てる */
    @Test
    public void trimByLineTest() {
        String log = null;
        int lineNo = 0;
        while ((log == null) || (log.length() <= MainViewModel.LOG_MAX_LENGTH - 100)) {
            log = MainViewModel.appendAndTrim(log, String.format("line%05d-0123456789012345678901234567890123456789", lineNo++));
        }
        while (log.length() <= MainViewModel.LOG_MAX_LENGTH) {
            final String next = MainViewModel.appendAndTrim(log, String.format("line%05d-0123456789012345678901234567890123456789", lineNo++));
            if (next.length() < log.length()) {
                log = next;
                break;
            }
            log = next;
        }
        assertTrue(log.length() <= MainViewModel.LOG_TRIM_LENGTH);
        assertTrue(log.startsWith("line")); // 行の先頭から始まる
        assertTrue(log.endsWith(String.format("line%05d-0123456789012345678901234567890123456789", lineNo - 1)));
    }

    /** 一度捨てた後は、上限を超えるまで先頭が変わらない (表示が揺れない) */
    @Test
    public void headStableTest() {
        String log = null;
        int lineNo = 0;
        String head = null;
        int trimCount = 0;
        for (int i = 0; i < 2000; i++) {
            final String next = MainViewModel.appendAndTrim(log, "message " + (lineNo++));
            final String nextHead = next.substring(0, Math.min(20, next.length()));
            if ((head != null) && !head.equals(nextHead)) {
                trimCount++;
            }
            head = nextHead;
            log = next;
            assertTrue(log.length() <= MainViewModel.LOG_MAX_LENGTH);
        }
        // 2000 行 (約 25000 文字) を足しても、先頭が変わるのは数回だけ
        assertTrue("trimCount=" + trimCount, (1 <= trimCount) && (trimCount <= 3));
    }

    /** 改行の無い長い 1 行は、文字数で切る */
    @Test
    public void longLineTest() {
        final String result = MainViewModel.appendAndTrim("", "x".repeat(MainViewModel.LOG_MAX_LENGTH + 10));
        assertEquals(MainViewModel.LOG_TRIM_LENGTH, result.length());
    }
}
