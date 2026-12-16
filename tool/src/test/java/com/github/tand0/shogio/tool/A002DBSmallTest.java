package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.PropertyDefine;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** A002DBSmall (定跡の DB を作る) のテスト */
public class A002DBSmallTest {

    /** 値の合計の下限と、手数の上限の両方で絞り込む */
    @Test
    public void createWhereTest() {
        assertEquals(" WHERE (50 < (win + los)) AND (t.turn <= 30)", A002DBSmall.createWhere(50, 30));
    }

    /** config.properties に手数の上限がある */
    @Test
    public void configTest() throws Exception {
        final Properties p = new Properties();
        try (var in = Files.newInputStream(Path.of("..", "app", "src", "main", "assets", "config.properties"))) {
            p.load(in);
        }
        final String value = p.getProperty(PropertyDefine.APP_DB_SMALL_MAX_TURN);
        assertTrue("value=" + value, (value != null) && (0 < Integer.parseInt(value.trim())));
    }
}
