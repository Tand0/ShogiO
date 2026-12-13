package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableKey;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** A005DBWrite の並べ替え (ORDER BY RANDOM() のかわりの外部シャッフル) のテスト */
public class A005DBWriteShuffleTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 作業ファイルの数は、1 ファイルが RECORDS_PER_FILE 行くらいになる数 */
    @Test
    public void testShardCount() {
        Assert.assertEquals(1, A005DBWrite.toShardCount(0));
        Assert.assertEquals(1, A005DBWrite.toShardCount(1));
        Assert.assertEquals(1, A005DBWrite.toShardCount(A005DBWrite.RECORDS_PER_FILE));
        Assert.assertEquals(2, A005DBWrite.toShardCount(A005DBWrite.RECORDS_PER_FILE + 1));
        Assert.assertEquals(458, A005DBWrite.toShardCount(60_000_000L));
    }

    /** 前に止まったときの作業ファイルが残っていても消してから始め、終わったら作業フォルダを消す */
    @Test
    public void testShuffleDir() throws IOException {
        Path dir = tmp.getRoot().toPath().resolve("bin_x" + A005DBWrite.SHUFFLE_DIR_SUFFIX);
        Files.createDirectories(dir);
        Files.writeString(A005DBWrite.shardPath(dir, 3), "old");
        A005DBWrite.prepareShuffleDir(dir);
        Assert.assertTrue(Files.isDirectory(dir));
        Assert.assertFalse(Files.exists(A005DBWrite.shardPath(dir, 3)));
        A005DBWrite.deleteShuffleDir(dir);
        Assert.assertFalse(Files.exists(dir));
        A005DBWrite.deleteShuffleDir(dir);  // 無くても例外にしない
    }

    /** DB の全ての局面が、学習用か推定用のどちらかに 1 回ずつ書き出される */
    @Test
    public void testRunWritesAllRows() throws Exception {
        // 初期局面から 2 手先までの局面 (先手番の局面だけ)
        Set<TableKey> keys = new LinkedHashSet<>();
        Table init = new Table(null, 0);
        keys.add(new TableKey(init));
        for (AbstractTable c1 : init.createChild()) {
            for (AbstractTable c2 : c1.table.createChild()) {
                keys.add(new TableKey(c2.table));
            }
        }
        File db = tmp.newFile("mytable_shuffle.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute(MyTimer.CREATE_TABLE_SQL);
            st.execute(MyTimer.CREATE_TURN_TABLE_SQL);
            c.setAutoCommit(false);
            try (PreparedStatement p1 = c.prepareStatement("INSERT INTO mytable VALUES (?, ?, ?, ?, ?, ?)");
                 PreparedStatement p2 = c.prepareStatement("INSERT INTO turntable VALUES (?, ?, ?, ?, ?, ?)")) {
                int i = 0;
                for (TableKey k : keys) {
                    long[] key = k.getKey();
                    for (int j = 0; j < 4; j++) {
                        p1.setLong(j + 1, key[j]);
                        p2.setLong(j + 1, key[j]);
                    }
                    p1.setLong(5, 2 + i);
                    p1.setLong(6, 3);
                    p1.addBatch();
                    p2.setLong(5, 2);
                    p2.setLong(6, 100);
                    p2.addBatch();
                    i++;
                }
                p1.executeBatch();
                p2.executeBatch();
            }
            c.commit();
        }
        // テストはプロジェクトのルート以外で動くので、設定ファイルを読まないようにする
        // (設定に無いキーはそのまま返るので、パスをそのまま渡せる)
        java.lang.reflect.Field props = MyPropertiesAccess.class.getDeclaredField("properties");
        props.setAccessible(true);
        props.set(null, new java.util.Properties());
        A005DBWrite w = new A005DBWrite();
        w.setUseSearchFlag(false);
        w.setLoadDB(new String[]{db.getAbsolutePath()});
        w.setSelectSql(MyTimer.SELECT_ALL_TABLE + ";");
        w.setCountSql(MyTimer.COUNT_TABLE + ";");
        String out = w.setTargetDb();
        w.setSaveDB(out);
        w.run();
        //
        Path outDir = Path.of(out);
        String json = Files.readString(outDir.resolve(A005DBWrite.COUNT_FILE), StandardCharsets.UTF_8);
        long records = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(outDir, "*" + A005DBWrite.RECORD_SUFFIX)) {
            for (Path f : files) {
                records += gunzipLength(f) / A005DBWrite.RECORD_BYTES;
            }
        }
        Assert.assertEquals(json, keys.size(), records);
        Assert.assertFalse(Files.exists(Path.of(out + A005DBWrite.SHUFFLE_DIR_SUFFIX)));
    }

    /** GZIP を展開した大きさ
     * @param f ファイル
     * @return 展開した大きさ (バイト)
     * @throws IOException 読めなかった場合
     */
    private static long gunzipLength(Path f) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(f))) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            in.transferTo(bos);
            return bos.size();
        }
    }
}
