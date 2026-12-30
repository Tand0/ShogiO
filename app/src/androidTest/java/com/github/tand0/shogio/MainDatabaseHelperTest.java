package com.github.tand0.shogio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 定跡のデータベースを、別のスレッドが読んでいる間に閉じても、例外が出ないことのテスト
 */
@RunWith(AndroidJUnit4.class)
public class MainDatabaseHelperTest {

    /** 繰り返す回数 */
    private static final int REPEAT = 20;

    /** 読んでいる途中で閉じても例外が出ず、閉じた後は null を返すこと
     * @throws Exception 例外
     */
    @Test
    public void closeWhileReadingTest() throws Exception {
        final Context context = ApplicationProvider.getApplicationContext();
        final long[] key = new TableKey(new Table(null, 0)).getKey();
        for (int i = 0; i < REPEAT; i++) {
            final CountDownLatch ready = new CountDownLatch(1);
            final MainDatabaseHelper helper = new MainDatabaseHelper(context, x -> {
                if ("Loading database complete!".equals(x)) {
                    ready.countDown();
                }
            });
            assertTrue("準備が終わらない", ready.await(120, TimeUnit.SECONDS));
            assertNotNull("初期局面が定跡に無い", helper.getData(key));
            //
            final List<Throwable> errors = new CopyOnWriteArrayList<>();
            final AtomicInteger count = new AtomicInteger();
            final List<Thread> threads = new ArrayList<>();
            for (int j = 0; j < 2; j++) {
                final Thread t = new Thread(() -> {
                    try {
                        while (helper.getData(key) != null) {
                            count.incrementAndGet();
                        }
                    } catch (RuntimeException e) {
                        errors.add(e);
                    }
                });
                threads.add(t);
                t.start();
            }
            final long limit = System.currentTimeMillis() + 10_000;
            while ((count.get() < 10) && (System.currentTimeMillis() < limit)) {
                Thread.sleep(1);
            }
            helper.close();
            for (Thread t : threads) {
                t.join(10_000);
            }
            assertEquals(List.of(), errors);
            assertNull(helper.getData(key));
        }
    }
}
