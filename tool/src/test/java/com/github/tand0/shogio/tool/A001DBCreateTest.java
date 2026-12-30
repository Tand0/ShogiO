package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.TableDefine;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** A001DBCreate が棋譜 (CSA) から作る DB のテスト (DB への書き込み、同じ局面の加算、DB の結合) */
public class A001DBCreateTest {

    /** 一時フォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** 棋譜の zip が DB より新しければ作り直す。元のファイルが無ければ比べない */
    @Test
    public void isUpToDateTest() throws IOException {
        final File zip = tmp.newFile("a.zip");
        final File db = new File(tmp.getRoot(), "a.db");
        Assert.assertFalse(A001DBCreate.isUpToDate(db, List.of(zip)));  // DB が無い
        Assert.assertTrue(db.createNewFile());
        Assert.assertTrue(zip.setLastModified(1_000_000_000_000L));
        Assert.assertTrue(db.setLastModified(1_000_000_100_000L));
        Assert.assertTrue(A001DBCreate.isUpToDate(db, List.of(zip)));  // DB の方が新しい
        Assert.assertTrue(zip.setLastModified(1_000_000_200_000L));
        Assert.assertFalse(A001DBCreate.isUpToDate(db, List.of(zip)));  // 棋譜の方が新しい: 作り直す
        Assert.assertTrue(A001DBCreate.isUpToDate(db, List.of(new File(tmp.getRoot(), "none.zip"))));
        // 結合した DB は、元の DB のどれか 1 つでも新しければ作り直す
        final File old = tmp.newFile("old.db");
        Assert.assertTrue(old.setLastModified(1_000_000_000_000L));
        Assert.assertFalse(A001DBCreate.isUpToDate(db, List.of(old, zip)));
    }

    /** DB の 1 行 (mytable と turntable を結合したもの) */
    private record Row(long win, long los, long turn, long max) {
        @Override
        public String toString() {
            return "(win=" + win + " los=" + los + " turn=" + turn + " max=" + max + ")";
        }
    }

    /** 盤面の 1 段を CSA の P 行にする
     * @param row 段 (1～9)
     * @param cells 9 マス分 (9 筋から 1 筋の順。空白は null)
     * @return CSA の P 行
     */
    private static String row(int row, String... cells) {
        StringBuilder sb = new StringBuilder("P").append(row);
        for (String cell : cells) {
            sb.append(cell == null ? " * " : cell);
        }
        return sb.toString();
    }

    /** 後手玉 5一、先手の歩 5三、先手玉 5九で、先手が金を持っている局面 (先手番) から始まる棋譜
     * @param moves 指し手と終わり方 (%TORYO など)
     * @return CSA の棋譜
     */
    private static String csa(String... moves) {
        final String e = null;
        final List<String> lines = new ArrayList<>(List.of(
                "V2.2",
                row(1, e, e, e, e, "-OU", e, e, e, e),
                row(2, e, e, e, e, e, e, e, e, e),
                row(3, e, e, e, e, "+FU", e, e, e, e),
                row(4, e, e, e, e, e, e, e, e, e),
                row(5, e, e, e, e, e, e, e, e, e),
                row(6, e, e, e, e, e, e, e, e, e),
                row(7, e, e, e, e, e, e, e, e, e),
                row(8, e, e, e, e, e, e, e, e, e),
                row(9, e, e, e, e, "+OU", e, e, e, e),
                "P+00KI",
                "+"));
        lines.addAll(List.of(moves));
        lines.add("");
        return String.join("\n", lines);
    }

    /** テーブルを作った DB に接続する
     * @param file DB のファイル
     * @return 接続 (自動コミットなし)
     * @throws SQLException 接続できない場合
     */
    private static Connection open(File file) throws SQLException {
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        conn.setAutoCommit(false);
        try (Statement st = conn.createStatement()) {
            new A001DBCreate().createSQL(st);
        }
        conn.commit();
        return conn;
    }

    /** A001DBCreate.run() と同じ手順で、棋譜を 1 つの DB に書き込む
     * @param file DB のファイル
     * @param games 棋譜 (CSA)
     * @throws Exception 書き込めない場合
     */
    private static void write(File file, String... games) throws Exception {
        A001DBCreate db = new A001DBCreate();
        // runFile() を直接呼ぶとファイル数 (fileCountSum) が 0 のままで、途中経過の表示が 0 で割ってしまう。
        // 先に 1 回表示しておき、テスト中 (1 分以内) は表示しないようにする
        db.printTimer(1, null, null, null, "test");
        try (Connection conn = open(file);
             PreparedStatement ps1 = conn.prepareStatement(MyTimer.INSERT_SQL);
             PreparedStatement ps2 = conn.prepareStatement(MyTimer.INSERT_TURN_SQL)) {
            int i = 0;
            for (String game : games) {
                db.runFile("game" + (i++) + ".csa",
                        new ByteArrayInputStream(game.getBytes(StandardCharsets.UTF_8)),
                        true, conn, ps1, ps2, 0);
            }
            db.commit(conn, ps1, ps2);
        }
    }

    /** DB の全ての行を手数の順に読む
     * @param file DB のファイル
     * @return 行のリスト
     * @throws SQLException 読めない場合
     */
    private static List<Row> read(File file) throws SQLException {
        List<Row> rows = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(MyTimer.SELECT_ALL_TABLE + " ORDER BY t.turn")) {
            while (rs.next()) {
                rows.add(new Row(rs.getLong("win"), rs.getLong("los"),
                        rs.getLong("turn"), rs.getLong("max")));
            }
        }
        return rows;
    }

    /** 棋譜を 1 つ書き込んだ DB を読む
     * @param moves 指し手と終わり方
     * @return 行のリスト
     * @throws Exception 書き込めない場合
     */
    private List<Row> writeOne(String... moves) throws Exception {
        File file = tmp.newFile();
        write(file, csa(moves));
        return read(file);
    }

    /** 手数 (turn) は 0 から順に振られ、総手数 (max) は局面の数になる。
     * 棋譜 1 局分の勝敗の値 (win, los) は TableDefine.runFileCsaStream() が決めるので TableDefineTest でテストする。
     * ここでは A001DBCreate.runFile() が DB に入れる手数を確かめる
     */
    @Test
    public void turnAndMaxTest() throws Exception {
        List<Row> rows = writeOne("+5958OU", "-5141OU", "%TORYO");
        Assert.assertEquals(3, rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Assert.assertEquals("手数: " + rows, i, rows.get(i).turn);
            Assert.assertEquals("総手数: " + rows, rows.size(), rows.get(i).max);
        }
    }

    /** 同じ局面を通る先手勝ちの棋譜を 2 つ入れると、勝ち数だけが足される */
    @Test
    public void sameWinnerTwiceTest() throws Exception {
        File file = tmp.newFile();
        String game = csa("+5958OU", "%TORYO");
        write(file, game, game);
        for (Row r : read(file)) {
            Assert.assertEquals(2 * TableDefine.ONE_WIN, r.win);
            Assert.assertEquals(TableDefine.ONE_LOS, r.los);
        }
    }

    /** 同じ局面で先手勝ちと後手勝ちを 1 つずつ入れると、勝ち数と負け数が同じになる
     * (入れる順番で勝率が変わらない)
     */
    @Test
    public void winAndLoseSameCountTest() throws Exception {
        String senteWin = csa("+5958OU", "%TORYO");
        String goteWin = csa("+5958OU", "-5141OU", "%TORYO");
        // 両方の棋譜にある 最初の局面 と 5八玉 の局面 (turn 0, 1)
        File a = tmp.newFile();
        write(a, senteWin, goteWin);
        File b = tmp.newFile();
        write(b, goteWin, senteWin);
        List<Row> rowsA = read(a);
        List<Row> rowsB = read(b);
        for (int i = 0; i < 2; i++) {
            Assert.assertEquals("先手勝ち→後手勝ち: " + rowsA, rowsA.get(i).win, rowsA.get(i).los);
            Assert.assertEquals("後手勝ち→先手勝ち: " + rowsB, rowsB.get(i).win, rowsB.get(i).los);
        }
    }

    /** 詰みで勝ち確定 (1, 0) の局面に、同じ局面の後手勝ちを入れても先手勝ちのままにはならない */
    @Test
    public void mateThenLoseTest() throws Exception {
        File file = tmp.newFile();
        // 最初の局面は、先手勝ち (詰み) と後手勝ちの両方に出てくる
        write(file, csa("+0052KI", "%TORYO"), csa("+5958OU", "-5141OU", "%TORYO"));
        Row first = read(file).getFirst();
        Assert.assertEquals(0, first.turn);
        // 1 勝 1 敗なので、どちらか一方に寄った値 (勝ち確定 / 負け確定) にはならない
        Assert.assertTrue("最初の局面: " + first, (0 < first.win) && (0 < first.los));
    }

    /** 千日手は後手の勝ちとして数える。先手勝ちと 1 局ずつなら、勝ち数と負け数が同じになる */
    @Test
    public void repetitionIsGoteWinTest() throws Exception {
        File file = tmp.newFile();
        write(file, csa("+5958OU", "%TORYO"), csa("+5958OU", "-5141OU", "%SENNICHITE"));
        Row first = read(file).getFirst();
        Assert.assertEquals(TableDefine.ONE_WIN, first.win);
        Assert.assertEquals(TableDefine.ONE_WIN, first.los);
    }

    /** 勝敗が分からない棋譜 (1, 1) を入れても、先手勝ちの数は変わらない */
    @Test
    public void drawDoesNotChangeWinTest() throws Exception {
        File file = tmp.newFile();
        write(file, csa("+5958OU", "%TORYO"), csa("+5958OU", "-5141OU"));
        Row first = read(file).getFirst();
        Assert.assertEquals(TableDefine.ONE_WIN, first.win);
        Assert.assertEquals(TableDefine.ONE_LOS, first.los);
    }

    /** 対戦者の印は、棋譜の名前の先手と後手で決まる。名前の形が違う棋譜は、1 局ずつ別にする */
    @Test
    public void pairOfTest() {
        final long ab = A001DBCreate.pairOf("2025/wdoor+floodgate-300-10F+a+b+20250101000000.csa");
        Assert.assertEquals(ab, A001DBCreate.pairOf("2024/wdoor+floodgatea-900-5F+a+b+20240202000000.csa"));
        Assert.assertNotEquals(ab, A001DBCreate.pairOf("2025/wdoor+floodgate-300-10F+b+a+20250101000000.csa"));
        Assert.assertNotEquals(A001DBCreate.pairOf("self_1_g1_0.csa"), A001DBCreate.pairOf("self_1_g2_0.csa"));
    }

    /** 対戦者付きの作業用の表を通して、棋譜を書き込む (A001DBCreate.run() と同じ手順)
     * @param games 棋譜の名前と中身を交互に並べたもの
     * @return 行のリスト
     */
    private List<Row> writePairs(String... games) throws Exception {
        final File file = tmp.newFile();
        final A001DBCreate db = new A001DBCreate();
        db.printTimer(1, null, null, null, "test");
        try (Connection conn = open(file)) {
            try (Statement st = conn.createStatement()) {
                DBBase.createStageTables(st);
                st.execute(A001DBCreate.CREATE_PAIR_STAGE_SQL);
            }
            try (PreparedStatement ps1 = conn.prepareStatement(A001DBCreate.PAIR_STAGE_INSERT_SQL);
                 PreparedStatement ps2 = conn.prepareStatement(DBBase.STAGE_TURN_INSERT_SQL)) {
                for (int i = 0; i < games.length; i += 2) {
                    db.runFile(games[i], new ByteArrayInputStream(games[i + 1].getBytes(StandardCharsets.UTF_8)),
                            true, conn, ps1, ps2, 0);
                }
                db.commit(conn, ps1, ps2);
            }
            db.mergePairs(conn);
            DBBase.writeSorted(conn, db);
        }
        return read(file);
    }

    /** 同じ対戦者の同じ棋譜は、何回あっても 1 局分になる。別の対戦者なら、これまで通り足す */
    @Test
    public void samePairTest() throws Exception {
        final String win = csa("+5958OU", "%TORYO");
        final String los = csa("+5958OU", "-5141OU", "%TORYO");
        final String[] many = new String[200];
        for (int i = 0; i < 100; i++) {
            many[2 * i] = "2025/wdoor+x+a+b+" + i + ".csa";
            many[2 * i + 1] = win;
        }
        Row first = writePairs(many).getFirst();
        Assert.assertEquals(TableDefine.ONE_WIN, first.win);
        Assert.assertEquals(TableDefine.ONE_LOS, first.los);
        // 90 勝 10 敗は、勝率を保って 1 局分 (9.1 と 1.9 を丸めた値)
        for (int i = 0; i < 10; i++) {
            many[2 * i + 1] = los;
        }
        first = writePairs(many).getFirst();
        Assert.assertEquals(9, first.win);
        Assert.assertEquals(2, first.los);
        // 別の対戦者は、別の証拠として足す
        first = writePairs("y/wdoor+x+a+b+1.csa", win, "y/wdoor+x+a+c+2.csa", win, "g1.csa", win, "g2.csa", win).getFirst();
        Assert.assertEquals(4 * TableDefine.ONE_WIN, first.win);
        Assert.assertEquals(TableDefine.ONE_LOS, first.los);
    }

    /** 1 局ずつ別の対戦者なら、まとめても、直接足した値と同じになる (0 や 1 の印の扱いも同じ) */
    @Test
    public void mergePairMarksTest() throws Exception {
        final long[][] marks = {{10, 1}, {1, 10}, {9, 1}, {1, 0}, {0, 1}, {1, 1}};
        try (Connection conn = open(tmp.newFile()); Statement st = conn.createStatement()) {
            DBBase.createStageTables(st);
            st.execute(A001DBCreate.CREATE_PAIR_STAGE_SQL);
            int key = 0;
            for (long[] m : marks) {
                st.execute("INSERT INTO pair_stage VALUES (" + key++ + ",0,0,0," + m[0] + "," + m[1] + ",5)");
            }
            // 同じ対戦者の、勝ちの局と、詰みで勝ちが確定した局: 勝ちが確定したまま
            st.execute("INSERT INTO pair_stage VALUES (100,0,0,0,10,1,5), (100,0,0,0,1,0,5)");
            // 勝ち、負け、引き分け: 引き分けは平均に入れない
            st.execute("INSERT INTO pair_stage VALUES (101,0,0,0,10,1,5), (101,0,0,0,10,1,5), (101,0,0,0,1,1,5)");
            new A001DBCreate().mergePairs(conn);
            final List<String> rows = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("SELECT key1, win, los FROM mytable_stage ORDER BY key1")) {
                while (rs.next()) {
                    rows.add(rs.getLong(1) + ":" + rs.getLong(2) + "," + rs.getLong(3));
                }
            }
            Assert.assertEquals(List.of("0:10,1", "1:1,10", "2:9,1", "3:1,0", "4:0,1", "5:1,1", "100:10,0", "101:10,1"),
                    rows);
        }
    }

    /** 棋譜ごとの DB を attachDatabase で結合した値は、1 つの DB に全部入れた値と同じになる */
    @Test
    public void attachDatabaseTest() throws Exception {
        String senteWin = csa("+5958OU", "%TORYO");
        String goteWin = csa("+5958OU", "-5141OU", "%TORYO");
        File folder = tmp.newFolder("db");
        // zip の名前から DB の名前が決まる (x/a.zip → folder/a.db)
        write(new File(folder, "a.db"), senteWin);
        write(new File(folder, "b.db"), goteWin);
        write(new File(folder, "c.db"), senteWin, goteWin);
        File total = new File(folder, "total.db");
        new A001DBCreate().attachDatabase(total.getAbsolutePath(),
                List.of("x/a.zip", "x/b.zip", "x/c.zip"), folder.getAbsolutePath());
        // 作りかけの名前で書いて、最後に本来の名前に変えている
        Assert.assertTrue(total.exists());
        Assert.assertFalse(MyTimer.tempDbOf(total).exists());
        //
        File single = tmp.newFile();
        write(single, senteWin, goteWin, senteWin, goteWin);
        Assert.assertEquals(read(single), read(total));
    }
}
