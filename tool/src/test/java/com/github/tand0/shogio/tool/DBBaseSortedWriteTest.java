package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** DBBase の、並べ替えてから書き込む処理のテスト */
public class DBBaseSortedWriteTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 同じ局面 (印の 1 や、手数が同じで総手数だけ違うものを含む) が何回も出てくるデータを書き込む
     * @param sorted true: 作業用の表に入れて並べ替える、false: 直接書き込む
     * @return mytable と turntable の全行 (主キーの順)
     */
    private List<String> write(boolean sorted) throws Exception {
        final File file = new File(tmp.getRoot(), sorted + ".db");
        final A003DBDivide db = new A003DBDivide();
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath(),
                DBBase.bulkWriteConfig().toProperties())) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                db.createSQL(st);
                DBBase.createStageTables(st);
            }
            final String values = " VALUES (?, ?, ?, ?, ?, ?)";
            try (PreparedStatement ps1 = conn.prepareStatement(
                         sorted ? "INSERT INTO temp.mytable_stage" + values : MyTimer.INSERT_SQL);
                 PreparedStatement ps2 = conn.prepareStatement(
                         sorted ? "INSERT INTO temp.turntable_stage" + values : MyTimer.INSERT_TURN_SQL)) {
                final Random random = new Random(1);
                final long[] counts = {0, 1, 10, 20};
                for (int i = 0; i < 5000; i++) {
                    final long[] key = {random.nextInt(21) - 10, random.nextInt(5) - 2, random.nextInt(5), 7};
                    DBBase.setSQL(key, ps1, ps2, counts[random.nextInt(4)], counts[random.nextInt(4)],
                            // 総手数 1 以下は「手数が分からない」印なので、よく出す
                            random.nextInt(4), random.nextInt(3) == 0 ? random.nextInt(2) : random.nextInt(200));
                }
                db.commit(conn, ps1, ps2);
            }
            if (sorted) {
                db.writeSorted(conn);
            }
            return rows(conn);
        }
    }

    /** 全行を読む
     * @param conn コネクション
     * @return 行を文字列にしたもの
     */
    private static List<String> rows(Connection conn) throws SQLException {
        final List<String> result = new ArrayList<>();
        try (Statement st = conn.createStatement()) {
            for (String table : List.of("mytable", "turntable")) {
                try (ResultSet rs = st.executeQuery("SELECT * FROM main." + table + " ORDER BY 1, 2, 3, 4")) {
                    while (rs.next()) {
                        final StringBuilder sb = new StringBuilder(table);
                        for (int c = 1; c <= 6; c++) {
                            sb.append(' ').append(rs.getLong(c));
                        }
                        result.add(sb.toString());
                    }
                }
            }
        }
        return result;
    }

    /** 並べ替えて書き込んだ結果は、直接書き込んだ結果と同じになる */
    @Test
    public void sameAsDirectWriteTest() throws Exception {
        final List<String> direct = write(false);
        Assert.assertFalse(direct.isEmpty());
        Assert.assertEquals(direct, write(true));
    }
}
