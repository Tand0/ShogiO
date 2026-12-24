package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

/** SQLite の一時ファイルを置くフォルダ (app.db.tmp) のテスト */
public class DBBaseTempDirTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** フォルダが無ければ作る */
    @Test
    public void createFolderTest() {
        final File dir = new File(tmp.getRoot(), "a/b/sqlite_tmp");
        Assert.assertFalse(dir.exists());
        final String result = DBBase.tempDirOf(dir.getPath());
        Assert.assertTrue(dir.isDirectory());
        Assert.assertEquals(dir.getAbsolutePath(), result);
        // もうあるフォルダでもよい
        Assert.assertEquals(dir.getAbsolutePath(), DBBase.tempDirOf(dir.getPath()));
    }

    /** 値が空なら指定しない (SQLite の既定の場所) */
    @Test
    public void emptyTest() {
        Assert.assertNull(DBBase.tempDirOf(null));
        Assert.assertNull(DBBase.tempDirOf("  "));
    }

    /** 接続の設定に一時ファイルのフォルダが入り、そのフォルダで並べ替えと一時表が使える */
    @Test
    public void connectionUsesTempDirTest() throws Exception {
        final String dir = DBBase.tempDirOf(new File(tmp.getRoot(), "sqlite_tmp").getPath());
        final File db = new File(tmp.getRoot(), "x.db");
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath(),
                DBBase.bulkWriteConfig(dir).toProperties());
             Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery("PRAGMA temp_store_directory")) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(dir, rs.getString(1));
            }
            st.execute("CREATE TEMP TABLE t (v INTEGER)");
            st.execute("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 20000)"
                    + " INSERT INTO t SELECT (x * 7919) % 20000 FROM c");
            try (ResultSet rs = st.executeQuery("SELECT v FROM t ORDER BY v LIMIT 1")) {
                Assert.assertTrue(rs.next());
                Assert.assertEquals(0, rs.getLong(1));
            }
        }
    }
}
