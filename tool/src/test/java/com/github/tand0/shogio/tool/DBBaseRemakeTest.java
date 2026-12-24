package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/** DBBase が、前の工程の DB の方が新しいときに作り直すことのテスト (A002DBSmall、A003DBDivide が使う) */
public class DBBaseRemakeTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /**
     * 空の DB を作る
     * @param file DB のファイル
     */
    private static void createEmptyDb(File file) throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement st = conn.createStatement()) {
            new A003DBDivide().createSQL(st);
        }
    }

    /**
     * A002DBSmall と同じ形で 1 回動かす (プロパティに無い名前はそのまま値になるので、パスをそのまま渡す)
     * @param load 読み込む DB
     * @param save 書き出す DB
     */
    private static void run(File load, File save) throws Exception {
        final A002DBSmall db = new A002DBSmall();
        final String where = A002DBSmall.createWhere(-1, 1000);
        db.setLoadDB(new String[]{load.getAbsolutePath()});
        db.setSelectSql(DBBase.SELECT_ALL_TABLE + where);
        db.setCountSql(DBBase.COUNT_TABLE + where);
        db.setSaveDB(save.getAbsolutePath());
        db.run();
    }

    /** 前の工程の DB より新しければ飛ばし、古ければ消して作り直す */
    @Test
    public void remakeTest() throws Exception {
        // テストはプロジェクトのルート以外で動くので、設定ファイルを読まないようにする
        // (設定に無いキーはそのまま返るので、パスをそのまま渡せる)
        final java.lang.reflect.Field props = MyPropertiesAccess.class.getDeclaredField("properties");
        props.setAccessible(true);
        props.set(null, new java.util.Properties());
        final File all = new File(tmp.getRoot(), "all.db");
        final File small = new File(tmp.getRoot(), "small.db");
        createEmptyDb(all);
        Assert.assertTrue(all.setLastModified(1_000_000_000_000L));
        run(all, small);
        Assert.assertTrue(small.exists());
        //
        // 一度読んだ (WAL になった) DB は、もう一度読んでも日付が変わらない
        // (変わると、A003 の 2 つ目の DB を作ったときに 1 つ目が古くなり、毎回作り直してしまう)
        Assert.assertTrue(all.setLastModified(1_000_000_000_000L));
        run(all, new File(tmp.getRoot(), "small2.db"));
        Assert.assertEquals(1_000_000_000_000L, all.lastModified());
        //
        // 書き出した DB の方が新しい: 飛ばす (日付が変わらない)
        Assert.assertTrue(small.setLastModified(1_000_000_100_000L));
        run(all, small);
        Assert.assertEquals(1_000_000_100_000L, small.lastModified());
        //
        // 前の工程の DB の方が新しい: 作り直す (日付が新しくなる)
        Assert.assertTrue(all.setLastModified(1_000_000_200_000L));
        run(all, small);
        Assert.assertTrue(small.exists());
        Assert.assertTrue(small.lastModified() > 1_000_000_200_000L);
        Assert.assertFalse(MyTimer.tempDbOf(small).exists());
    }
}
