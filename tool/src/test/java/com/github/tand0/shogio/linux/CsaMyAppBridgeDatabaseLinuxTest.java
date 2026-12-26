package com.github.tand0.shogio.linux;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/** MainDatabaseLinux のテスト */
public class CsaMyAppBridgeDatabaseLinuxTest {

    /** テスト用の一時フォルダ */
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** 2 局面だけ入った DB を作る
     * @return DB のファイル
     * @throws Exception 作れないとき
     */
    private File createDb() throws Exception {
        File db = folder.newFile("small.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("CREATE TABLE mytable (key1 INTEGER, key2 INTEGER, key3 INTEGER, key4 INTEGER,"
                    + " win INTEGER, los INTEGER)");
            st.execute("INSERT INTO mytable VALUES (1, 2, 3, 4, 100, 20), (5, 6, 7, 8, 30, 40)");
        }
        return db;
    }

    /** 検索するキーごとに、そのキーの値が返る (前の検索の値が返らない) */
    @Test
    public void getDataTest() throws Exception {
        try (MainDatabaseLinux db = new MainDatabaseLinux(createDb().getAbsolutePath())) {
            Assert.assertArrayEquals(new long[]{100, 20}, db.getData(new long[]{1, 2, 3, 4}));
            Assert.assertArrayEquals(new long[]{30, 40}, db.getData(new long[]{5, 6, 7, 8}));
            Assert.assertNull(db.getData(new long[]{9, 9, 9, 9}));
            Assert.assertArrayEquals(new long[]{100, 20}, db.getData(new long[]{1, 2, 3, 4}));
        }
    }

    /** WAL モードの DB を開いても -wal と -shm を作らない (閉じずに終わっても残らない) */
    @Test
    public void noWalFilesTest() throws Exception {
        final File file = createDb();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
        }
        try (MainDatabaseLinux db = new MainDatabaseLinux(file.getAbsolutePath())) {
            Assert.assertArrayEquals(new long[]{30, 40}, db.getData(new long[]{5, 6, 7, 8}));
            // まだ閉じていない
            Assert.assertArrayEquals(new String[]{"small.db"}, folder.getRoot().list());
        }
    }

    /** DB のファイルが無いときは null を返し、空の DB ファイルを作らない */
    @Test
    public void noFileTest() throws Exception {
        File none = new File(folder.getRoot(), "none.db");
        try (MainDatabaseLinux db = new MainDatabaseLinux(none.getAbsolutePath())) {
            Assert.assertNull(db.getData(new long[]{1, 2, 3, 4}));
        }
        Assert.assertFalse(none.exists());
        try (MainDatabaseLinux db = new MainDatabaseLinux(null)) {
            Assert.assertNull(db.getData(new long[]{1, 2, 3, 4}));
        }
    }
}
