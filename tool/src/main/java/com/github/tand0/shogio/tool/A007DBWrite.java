package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.MainDatabase;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * DB情報を InputGen 化してバイナリデータを出力する。
 * このバイナリデータを使って
 */
public class A007DBWrite extends DBBase {

    /** レイヤ情報 */
    private final InputGen inputGen = new InputGen();

    /** 入力データの生成用バッファ
     * 最初にループの外側で生成することで処理速度を上げる
     * Python は LITTLE_ENDIAN なのでそれに変更。
     **/
    private final ByteBuffer bufferInp = ByteBuffer.allocate(
            TableDefine.B_MAX * TableDefine.B_MAX * InputGen.MAX_CHANNEL * 4)
            .order(ByteOrder.LITTLE_ENDIAN);

    /** 教師信号の生成用バッファ
     * 最初にループの外側で生成することで処理速度を上げる
     * Python は LITTLE_ENDIAN なのでそれに変更。
     **/
    private final ByteBuffer bufferOut = ByteBuffer.allocate(4)
            .order(ByteOrder.LITTLE_ENDIAN);

    /** 学習の重みの生成用バッファ
     * Python は LITTLE_ENDIAN なのでそれに変更。
     **/
    private final ByteBuffer bufferWgt = ByteBuffer.allocate(4)
            .order(ByteOrder.LITTLE_ENDIAN);

    /** 入出力先 */
    private ZipOutputStream zFosInp = null;

    /** 出力出力先 */
    private ZipOutputStream zFosOut = null;

    /** 学習の重みの出力先 */
    private ZipOutputStream zFosWgt = null;

    /** 平滑化の進行度が 1.0 (終盤) になる手数。
     * 進行度は 手数 / この値 にする (それ以上の手数は 1.0)
     */
    public static final long PROGRESS_FULL_TURN = 120;

    /**
     * 平滑化の進行度に使う「総手数」を決める。
     * 対局の総手数は盤面からは分からない (モデルの入力に無い) ので、
     * 総手数の代わりに一定の手数 (PROGRESS_FULL_TURN) を使い、進行度を手数だけで決める。
     * ただし、max が 1 以下の局面 (定跡や悪手 DB など、手数が分からない局面。turn=0, max=1 で入っている)
     * は、これまで通り進行度 1.0 (平滑化が最小) になるように max をそのまま返す。
     * @param max DB の総手数
     * @return getWinLosToRate() に渡す総手数
     */
    public static long toProgressMax(long max) {
        return (max <= 1) ? max : PROGRESS_FULL_TURN;
    }

    /** 探索値を混ぜる割合 (序盤。進行度 0.0)。序盤ほど勝敗が当てにならないので、探索値を多くする */
    public static final float LAMBDA_OPENING = 0.7f;

    /** 探索値を混ぜる割合 (終盤。進行度 1.0) */
    public static final float LAMBDA_ENDING = 0.4f;

    /** 探索値の DB をアタッチするときの名前 (SELECT_ALL_TABLE_WITH_SEARCH の「search.」と合わせること) */
    private static final String SEARCH_SCHEMA = "search";

    /** 探索値付きで局面を select する SQL (A006bDBSearch の searchtable を LEFT JOIN する。
     * 探索値が無い局面は seval が NULL になる)。
     * ※ 最後の ";" はわざと削除しています。続きで ORDER BY などを付け加えます
     */
    public static final String SELECT_ALL_TABLE_WITH_SEARCH = """
        SELECT m.key1, m.key2, m.key3, m.key4, m.win, m.los, t.turn, t.max, s.eval AS seval FROM mytable m
            INNER JOIN turntable t ON  m.key1 = t.key1 AND m.key2 = t.key2
                AND m.key3 = t.key3 AND m.key4 = t.key4
            LEFT JOIN search.searchtable s ON  m.key1 = s.key1 AND m.key2 = s.key2
                AND m.key3 = s.key3 AND m.key4 = s.key4""";

    /**
     * 探索値付きの select 文を作る。
     * main() で設定した select 文 (SELECT_ALL_TABLE + ORDER BY など) の SELECT_ALL_TABLE の部分を
     * SELECT_ALL_TABLE_WITH_SEARCH に置き換える
     * @param selectSql main() で設定した select 文
     * @return 探索値付きの select 文
     */
    public static String toSelectWithSearch(String selectSql) {
        if (!selectSql.startsWith(SELECT_ALL_TABLE)) {
            throw new IllegalArgumentException("SELECT_ALL_TABLE で始まっていません: " + selectSql);
        }
        return SELECT_ALL_TABLE_WITH_SEARCH + selectSql.substring(SELECT_ALL_TABLE.length());
    }

    /** 今の局面の探索値 (手番側の勝率。無い場合は null)。createSaveData() に渡すために使う */
    private Float searchEval = null;

    /** 探索値を混ぜた局面数 */
    private long mixedCount = 0;

    /**
     * 探索値を混ぜる割合を求める。
     * 進行度 (手数 / 総手数) が 0.0 のとき LAMBDA_OPENING、1.0 のとき LAMBDA_ENDING にする
     * @param turn 手数
     * @param max 総手数 (toProgressMax() の後の値。0 以下の場合は終盤扱い)
     * @return 探索値を混ぜる割合 (0.0～1.0)
     */
    public static float searchLambda(long turn, long max) {
        final double progress = (max <= 0) ? 1.0 : Math.clamp((turn + 1) / (double) max, 0.0, 1.0);
        return (float) (LAMBDA_OPENING - (LAMBDA_OPENING - LAMBDA_ENDING) * progress);
    }

    /**
     * 勝敗から作った教師信号と探索値を混ぜる。
     *   教師信号 = λ × 探索値 + (1 - λ) × 勝敗の勝率
     * <ul>
     * <li>探索値が無い局面は、勝敗の勝率のまま</li>
     * <li>win か los が 0 の局面 (詰みなどで勝敗が確定している局面) は、勝敗の勝率のまま</li>
     * </ul>
     * @param result 勝敗から作った手番側の勝率
     * @param search 探索値 (手番側の勝率。無い場合は null)
     * @param win 勝ち数
     * @param los 負け数
     * @param turn 手数
     * @param max 総手数 (toProgressMax() の後の値)
     * @return 教師信号 (手番側の勝率)
     */
    public static float mixTarget(float result, Float search, long win, long los, long turn, long max) {
        if ((search == null) || search.isNaN() || (win <= 0) || (los <= 0)) {
            return result;
        }
        final float lambda = searchLambda(turn, max);
        final float s = Math.clamp(search, 0.0f, 1.0f);
        return lambda * s + (1.0f - lambda) * result;
    }

    /**
     * 探索値の DB (A006bDBSearch が作る 元の名前_search.db) があれば、アタッチする
     * @param stmtTarget 読み込む DB のステートメント
     * @return アタッチした場合は true
     * @throws IOException プロパティを読めない場合
     * @throws SQLException アタッチに失敗した場合
     */
    private boolean attachSearchDb(Statement stmtTarget) throws IOException, SQLException {
        final String sourceDb = MyPropertiesAccess.toLocalPath(MyPropertiesAccess.getString(getLoadDb()[0]));
        final String searchDb = A006bDBSearch.toSearchDbPath(sourceDb);
        if (!fileExists(searchDb)) {
            System.out.println("探索値の DB がありません (勝敗だけで教師信号を作ります): " + searchDb);
            return false;
        }
        stmtTarget.execute("ATTACH DATABASE '" + searchDb.replace("'", "''") + "' AS " + SEARCH_SCHEMA);
        System.out.println("探索値の DB をアタッチしました: " + searchDb);
        return true;
    }

    /** 重みが 1.0 になる対局数 (これ以上の対局に出てきた局面は同じ重みにする) */
    public static final double WEIGHT_FULL_GAMES = 10.0;

    /**
     * 学習の重みを求める。
     * 多くの対局に出てきた局面ほど勝率が信頼できるので重くする。
     * <ul>
     * <li>win か los が 0 の局面 (詰みが分かっている局面) は勝敗が確定しているので 1.0</li>
     * <li>それ以外は対局数 (≒ (win + los) / (ONE_WIN + ONE_LOS)) の対数で増やし、
     *     WEIGHT_FULL_GAMES 局で 1.0 にする</li>
     * </ul>
     * @param win 勝ち数 (重み付き)
     * @param los 負け数 (重み付き)
     * @return 学習の重み (0.0 より大きく 1.0 以下)
     */
    public static float getSampleWeight(long win, long los) {
        if ((win <= 0) || (los <= 0)) {
            return 1.0f;  // 勝敗が確定している (または片方の結果しかない)
        }
        final double games = (win + los) / (double) (TableDefine.ONE_WIN + TableDefine.ONE_LOS);
        final double weight = Math.log1p(games) / Math.log1p(WEIGHT_FULL_GAMES);
        return (float) Math.clamp(weight, 0.01, 1.0);
    }

    /**
     * メイン処理
     * @param arg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] arg) throws SQLException, IOException {
        A007DBWrite db = new A007DBWrite();
        //
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_ESTIMATE});
        db.setSelectSql(SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        db.setCountSql(COUNT_TABLE + ";");
        db.setSaveDB(db.setTargetDb());
        db.run();
        //
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_TOTAL});
        db.setSelectSql(SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        db.setCountSql(COUNT_TABLE + ";");
        db.setSaveDB(db.setTargetDb());
        db.run();
        //
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_REMAIN});
        db.setSelectSql(SELECT_ALL_TABLE + " ORDER BY RANDOM();");
        db.setCountSql(COUNT_TABLE + ";");
        db.setSaveDB(db.setTargetDb());
        db.run();
    }

    /** ターゲットDBを設定する
     * @throws IOException IOException
     */
    public String setTargetDb() throws IOException{
        String[] targets = getLoadDb();
        if (targets.length != 1) {
            throw new IOException("target.length != 1");
        }
        String target = targets[0];
        //
        // 対象のファイルパス
        Path path = Paths.get(MyPropertiesAccess.getString(target)).toAbsolutePath();
        //
        // フォルダ名（親ディレクトリのパス）を取得
        Path parentPath = path.getParent();
        String folderName = (parentPath != null) ? parentPath.toString() : "";
        //
        // ファイル名（拡張子を含む全体）を取得
        Path fileNamePath = path.getFileName();
        String fullFileName = (fileNamePath != null) ? fileNamePath.toString() : "";
        //
        // 拡張子と、拡張子なしのファイル名に分離する
        String baseName = fullFileName;
        int dotIndex = fullFileName.lastIndexOf('.');
        // ドットが存在し、かつドットが先頭（隠しファイル等）や末尾ではない場合
        if (dotIndex > 0 && dotIndex < fullFileName.length() - 1) {
            baseName = fullFileName.substring(0, dotIndex);
        }
        //
        return folderName + "/bin_" + baseName;
    }


    /** レイヤ―に変換して保存する
     *
     * @param stmtTarget ターゲットとなる DB
     * @param countMax カウント最大値
     * @throws IOException IO Exception
     * @throws SQLException SQL Exception
     */
    public void runSearch(Statement stmtTarget, long countMax)
            throws IOException, SQLException {
        try {
            Files.createDirectories(Paths.get(getSaveDb()));
        } catch (IOException e) {
            // EMPTY (既にファイルが作られている場合を許す)
        }
        //
        // 初めから削ったDBで処理しているので where はいらない
        // 探索値の DB があれば、探索値も一緒に読む
        final boolean withSearch = attachSearchDb(stmtTarget);
        final String selectSql = withSearch ? toSelectWithSearch(getSelectSql()) : getSelectSql();
        final String folderPathString = setTargetDb();
        System.out.println(selectSql);
        long countNow = 0;
        mixedCount = 0;
        searchEval = null;
        super.setCountMax(countMax); // カウント設定
        try (ResultSet rs = stmtTarget.executeQuery(selectSql)) {
            while (rs.next()) {
                if ((countNow % (1024 * 128)) == 0) {
                    //
                    // 先にクローズする
                    close();
                    final String zipEntryName = "raw_data.bin";
                    //
                    // ファイル名をつくる
                    String saveInpName = folderPathString
                            + "/inp_" +
                            String.format(Locale.JAPANESE,"%07d", countNow) + ".zip";
                    Path zipFileInp = Paths.get(saveInpName);
                    String saveOutName = folderPathString
                            + "/out_" +
                            String.format(Locale.JAPANESE,"%07d", countNow) + ".zip";
                    Path zipFileOut = Paths.get(saveOutName);
                    System.out.println(
                            getTime(System.currentTimeMillis()) + saveInpName);
                    zFosInp = new ZipOutputStream(Files.newOutputStream(zipFileInp));
                    ZipEntry entry = new ZipEntry(zipEntryName);
                    zFosInp.putNextEntry(entry);
                    zFosOut = new ZipOutputStream(Files.newOutputStream(zipFileOut));
                    entry = new ZipEntry(zipEntryName);
                    zFosOut.putNextEntry(entry);
                    String saveWgtName = folderPathString
                            + "/wgt_" +
                            String.format(Locale.JAPANESE,"%07d", countNow) + ".zip";
                    zFosWgt = new ZipOutputStream(Files.newOutputStream(Paths.get(saveWgtName)));
                    entry = new ZipEntry(zipEntryName);
                    zFosWgt.putNextEntry(entry);
                }
                //
                // カウントアップ
                countNow++;
                //
                long[] key = new long[4];
                key[0] = rs.getLong("key1");
                key[1] = rs.getLong("key2");
                key[2] = rs.getLong("key3");
                key[3] = rs.getLong("key4");
                long win = rs.getLong("win");
                long los = rs.getLong("los");
                long turn = rs.getLong("turn");
                long max = rs.getLong("max");
                if (withSearch) {
                    final double eval = rs.getDouble("seval");
                    searchEval = rs.wasNull() ? null : (float) eval;
                }
                TableKey tableKey = new TableKey(key);
                createSaveData(
                        null,  null, null,
                        tableKey, win, los, turn, toProgressMax(max));
                //
                printTimer(countNow, null, null, null, "DB write mixed=" + mixedCount);
                //
            }
        } finally {
            close();
            searchEval = null;
            if (withSearch) {
                stmtTarget.execute("DETACH DATABASE " + SEARCH_SCHEMA);
            }
        }
        System.out.println(getTime(System.currentTimeMillis()) + "DB write end count="
                + String.format(Locale.JAPANESE, "%,d", countNow)
                + " 探索値を混ぜた局面=" + String.format(Locale.JAPANESE, "%,d", mixedCount));
    }

    /**
     * 終了処理
     */
    public void close() {
        if (zFosInp != null) {
            try {
                zFosInp.closeEntry();
            } catch (IOException e) {
                // EMPTY
            }
            try {
                zFosInp.close();
            } catch (IOException e) {
                // EMPTY
            }
            zFosInp = null;
        }
        if (zFosOut != null) {
            try {
                zFosOut.closeEntry();
            } catch (IOException e) {
                // EMPTY
            }
            try {
                zFosOut.close();
            } catch (IOException e) {
                // EMPTY
            }
            zFosOut = null;
        }
        if (zFosWgt != null) {
            try {
                zFosWgt.closeEntry();
            } catch (IOException e) {
                // EMPTY
            }
            try {
                zFosWgt.close();
            } catch (IOException e) {
                // EMPTY
            }
            zFosWgt = null;
        }
    }

    @Override
    public void createSaveData(
            MainDatabase ignore1,
            PreparedStatement ignore2,
            PreparedStatement ignore3,
            TableKey tableKey,
            long win, long los,
            long turn, long max)
            throws SQLException {
        try {
            inputGen.updateTable(tableKey.createTable());
            float[] input = inputGen.getInput();
            //
            bufferInp.clear();
            for (float oneData : input) {
                bufferInp.putFloat(oneData);
            }
            zFosInp.write(bufferInp.array());
            //
            //inputGen.print(input); // 表示
            //
            bufferOut.clear();
            float output = DatabaseTable.getWinLosToRate(win, los, turn, max);
            if (tableKey.getSide() != 0) {
                output = 1.0f - output; // 反転する
            }
            //
            // 探索値 (手番側の勝率) があれば混ぜる
            if ((searchEval != null) && (0 < win) && (0 < los)) {
                mixedCount++;
            }
            output = mixTarget(output, searchEval, win, los, turn, max);
            bufferOut.putFloat(output);
            zFosOut.write(bufferOut.array());
            //
            // 学習の重み (多くの対局に出てきた局面ほど重い)
            bufferWgt.clear();
            bufferWgt.putFloat(getSampleWeight(win, los));
            zFosWgt.write(bufferWgt.array());
            //
        } catch (IOException e) {
            throw new SQLException(e);
        }
    }
}
