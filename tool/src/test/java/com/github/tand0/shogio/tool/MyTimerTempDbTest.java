package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

/** 作りかけの名前で DB を書き、最後に本来の名前に変える処理 (MyTimer) のテスト */
public class MyTimerTempDbTest {

    /** テスト用の一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 作りかけの名前は、本来の名前の後ろに .tmp を付けたもの */
    @Test
    public void testTempDbOf() {
        File db = new File("x/mytable_all.db");
        Assert.assertEquals(new File("x/mytable_all.db.tmp"), MyTimer.tempDbOf(db));
    }

    /** 前回の残りは、SQLite が横に作るファイルも含めて消える */
    @Test
    public void testDeleteTempDb() throws IOException {
        File temp = MyTimer.tempDbOf(new File(tmp.getRoot(), "a.db"));
        for (String name : new String[]{"", "-wal", "-shm", "-journal"}) {
            Files.writeString(new File(temp.getPath() + name).toPath(), "old");
        }
        MyTimer.deleteTempDb(temp);
        Assert.assertArrayEquals(new String[0], tmp.getRoot().list());
        // 無いときに呼んでもよい
        MyTimer.deleteTempDb(temp);
    }

    /** 本来の名前に変わり、作りかけの名前と空の横のファイルは残らない */
    @Test
    public void testCommitTempDb() throws IOException {
        File db = new File(tmp.getRoot(), "a.db");
        File temp = MyTimer.tempDbOf(db);
        Files.writeString(temp.toPath(), "data");
        Files.writeString(new File(temp.getPath() + "-shm").toPath(), "");
        Files.writeString(new File(temp.getPath() + "-wal").toPath(), "");
        MyTimer.commitTempDb(temp, db);
        Assert.assertEquals("data", Files.readString(db.toPath()));
        Assert.assertArrayEquals(new String[]{"a.db"}, tmp.getRoot().list());
    }

    /** 本来の名前のファイルがすでにあれば置き換える (zip の作り直し) */
    @Test
    public void testCommitTempDbReplace() throws IOException {
        File db = new File(tmp.getRoot(), "a.zip");
        Files.writeString(db.toPath(), "old");
        File temp = MyTimer.tempDbOf(db);
        Files.writeString(temp.toPath(), "new");
        MyTimer.commitTempDb(temp, db);
        Assert.assertEquals("new", Files.readString(db.toPath()));
        Assert.assertFalse(temp.exists());
    }

    /** 中身のある WAL が残っているときは、名前を変えずに例外にする */
    @Test
    public void testCommitTempDbWal() throws IOException {
        File db = new File(tmp.getRoot(), "a.db");
        File temp = MyTimer.tempDbOf(db);
        Files.writeString(temp.toPath(), "data");
        Files.writeString(new File(temp.getPath() + "-wal").toPath(), "not checkpointed");
        try {
            MyTimer.commitTempDb(temp, db);
            Assert.fail();
        } catch (IOException e) {
            Assert.assertFalse(db.exists());
            Assert.assertTrue(temp.exists());
        }
    }

    /** WAL モードで書いて接続を閉じた DB は、名前を変えた後も中身が読める */
    @Test
    public void testCommitSqliteWal() throws Exception {
        File db = new File(tmp.getRoot(), "a.db");
        File temp = MyTimer.tempDbOf(db);
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + temp.getAbsolutePath(),
                DBBase.bulkWriteConfig().toProperties());
             Statement st = conn.createStatement()) {
            st.executeUpdate("CREATE TABLE t (v INTEGER)");
            st.executeUpdate("INSERT INTO t VALUES (42)");
        }
        MyTimer.commitTempDb(temp, db);
        Assert.assertArrayEquals(new String[]{"a.db"}, tmp.getRoot().list());
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath());
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT v FROM t")) {
            Assert.assertTrue(rs.next());
            Assert.assertEquals(42, rs.getInt(1));
        }
    }
}
