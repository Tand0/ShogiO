package com.github.tand0.shogio.tool;

import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.DatabaseInfo;
import com.github.tand0.shogio.util.InputGen;
import com.github.tand0.shogio.util.Material;
import com.github.tand0.shogio.util.PropertyDefine;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TableKey;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/**
 * DB情報を InputGen 化して、TensorFlow の tf.data.FixedLengthRecordDataset で直接読める
 * GZIP 圧縮の固定長レコードのファイルに出力する。
 * <p>
 * 出力先は bin_元の名前 フォルダ。
 * </p>
 * <ul>
 * <li>train_0000000.gz, train_0000001.gz, ... : 学習用の局面</li>
 * <li>val_0000000.gz, val_0000001.gz, ... : 推定用 (検証用) の局面 (局面のキーのハッシュ値で約 1/VALIDATION_BUCKETS)</li>
 * <li>count.json : レコードの大きさ、チャネル数、件数 (最後に書くので、終わった印にもなる)</li>
 * </ul>
 * <p>
 * 1 レコード (1 局面) は little endian で、
 * 入力 (1 バイトの整数が INPUT_BYTES 個)、教師信号 (float32、手番側の勝率)、学習の重み (float32) の順に並べる。
 * 入力は、InputGen の入力を詰めたもので、次の順に並べる (マスの順は x × 9 + y)。
 * </p>
 * <ul>
 * <li>駒の番号 (81 個): 0 は駒なし、それ以外は InputGen の駒のチャネル + 1</li>
 * <li>持ち駒の枚数 (14 個): InputGen の持ち駒のチャネルの順 (最大枚数で割る前の枚数)</li>
 * <li>利きの数 (81 × 2 個): マスごとに先手、後手の順 (0.1 を掛ける前の数)</li>
 * </ul>
 * <p>
 * Python の A001_create.py の make_parse_batch() が、model の入力 (9 × 9 × MAX_CHANNEL) に戻す。
 * 入力をそのまま float16 で書くより 27 倍小さいので、書き出しと、学習のときの読み込みと展開が速い。
 * 1 ファイルには最大 RECORDS_PER_FILE 局面を入れる。
 * </p>
 */
public class A006DBWrite extends DBBase {
    /** 探索値の DB を使うかフラグ */
    private boolean useSearchFlag = false;

    /** セーブ先が存在するとき、オーバライドするか？ */
    private boolean overrideFlag = false;

    /** レイヤ情報 */
    private final InputGen inputGen = new InputGen();

    /** 入力の型 (count.json に書き、Python 側で確かめる) */
    public static final String INPUT_DTYPE = "uint8";

    /** マスの数 */
    private static final int SQUARES = TableDefine.B_MAX * TableDefine.B_MAX;

    /** 持ち駒のチャネルの数 (先手と後手) */
    private static final int HAND_CHANNELS = InputGen.TEGOMA_TYPE_NUM * 2;

    /** 利きのチャネルの数 (先手と後手) */
    private static final int DANGER_CHANNELS = 2;

    /** 入力の大きさ (バイト)。駒の番号、持ち駒の枚数、利きの数 */
    public static final int INPUT_BYTES = SQUARES + HAND_CHANNELS + SQUARES * DANGER_CHANNELS;

    /** 持ち駒の最大枚数 (歩、香、桂、銀、金、角、飛。InputGen が割っている数) */
    private static final int[] HAND_MAX = {18, 4, 4, 4, 4, 2, 2};

    /** 1 レコード (入力 + 教師信号 + 学習の重み) の大きさ (バイト) */
    public static final int RECORD_BYTES = INPUT_BYTES + 4 + 4;

    /** 1 ファイルに入れる局面数の上限 */
    public static final int RECORDS_PER_FILE = 1024 * 128;

    /** 推定用 (検証用) にする割合の分母。キーのハッシュ値をこの数で割った余りが 0 の局面を推定用にする (1/20 = 5%) */
    public static final int VALIDATION_BUCKETS = 20;

    /** 学習用のファイル名の先頭 */
    public static final String TRAIN_PREFIX = "train_";

    /** 推定用 (検証用) のファイル名の先頭 */
    public static final String VAL_PREFIX = "val_";

    /** ファイル名の末尾 */
    public static final String RECORD_SUFFIX = ".gz";

    /** 件数などを書くファイル (最後に書くので、終わった印にもなる) */
    public static final String COUNT_FILE = "count.json";

    /**
     * InputGen の入力を詰めて書く (形はクラスの説明を参照)
     * @param out 書き込む先
     * @param input InputGen の入力 (INPUT_SIZE 個)
     */
    static void putInput(ByteBuffer out, float[] input) {
        for (int base = 0; base < InputGen.INPUT_SIZE; base += InputGen.MAX_CHANNEL) {
            int id = 0;
            for (int c = InputGen.KOMA_CHANNEL; c < InputGen.TEGOMA_CHANNEL; c++) {
                if (input[base + c] != 0f) {
                    id = c - InputGen.KOMA_CHANNEL + 1;
                    break;  // 1 つのマスに駒は 1 つ
                }
            }
            out.put((byte) id);
        }
        for (int c = 0; c < HAND_CHANNELS; c++) {
            // どのマスにも同じ値が入っているので、先頭のマスを見る
            out.put((byte) Math.round(input[InputGen.TEGOMA_CHANNEL + c] * HAND_MAX[c % HAND_MAX.length]));
        }
        for (int base = InputGen.DANGER_CHANNEL; base < InputGen.INPUT_SIZE; base += InputGen.MAX_CHANNEL) {
            for (int side = 0; side < DANGER_CHANNELS; side++) {
                out.put((byte) Math.round(input[base + side] * 10f));
            }
        }
    }

    /** 1 レコードの生成用バッファ
     * 最初にループの外側で生成することで処理速度を上げる
     * Python は LITTLE_ENDIAN なのでそれに変更。
     **/
    private final ByteBuffer bufferRec = ByteBuffer.allocate(RECORD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN);

    /** 学習用の出力先 */
    private RecordWriter trainWriter = null;

    /** 推定用 (検証用) の出力先 */
    private RecordWriter valWriter = null;

    /** 学習データの gzip の圧縮レベル。
     * 5 万局面で測ると、既定のレベル 6 は 1 局面 45 µs (A006 の書き出しの約 8 割)、レベル 1 は 13 µs だった。
     * ファイルは約 1.9 倍になるが、圧縮しない場合の 6% ほどの大きさで済む
     * (入力を float16 で書いていたときの計測。今は 1 局面が 27 分の 1 なので、圧縮の時間はずっと短い)
     */
    static final int GZIP_LEVEL = Deflater.BEST_SPEED;

    /**
     * 圧縮レベルを指定できる GZIPOutputStream を作る
     * @param out 書き込む先
     * @param size バッファの大きさ
     * @param level 圧縮レベル
     * @return GZIPOutputStream
     * @throws IOException 作れない場合
     */
    static GZIPOutputStream newGzip(OutputStream out, int size, int level) throws IOException {
        return new GZIPOutputStream(out, size) {
            {
                def.setLevel(level);
            }
        };
    }

    /**
     * 固定長レコードを GZIP 圧縮のファイルに書く。
     * RECORDS_PER_FILE 件ごとに次のファイル (prefix + 7 桁の番号 + .gz) に切り替える。
     */
    public static class RecordWriter implements AutoCloseable {
        /** 出力先のフォルダ */
        private final Path dir;
        /** ファイル名の先頭 */
        private final String prefix;
        /** 1 ファイルに入れるレコード数の上限 */
        private final int recordsPerFile;
        /** 今のファイル (開いていない場合は null) */
        private OutputStream out = null;
        /** 書いたレコード数 */
        private long count = 0;
        /** 作ったファイル数 */
        private int fileCount = 0;

        /** コンストラクタ
         * @param dir 出力先のフォルダ
         * @param prefix ファイル名の先頭
         * @param recordsPerFile 1 ファイルに入れるレコード数の上限
         */
        public RecordWriter(Path dir, String prefix, int recordsPerFile) {
            this.dir = dir;
            this.prefix = prefix;
            this.recordsPerFile = recordsPerFile;
        }

        /** 1 レコードを書く
         * @param record レコード
         * @param length レコードの大きさ (バイト)
         * @throws IOException 書けなかった場合
         */
        public void write(byte[] record, int length) throws IOException {
            if ((count % recordsPerFile) == 0) {
                close();
                Path file = dir.resolve(prefix + String.format(Locale.JAPANESE, "%07d", fileCount) + RECORD_SUFFIX);
                fileCount++;
                out = newGzip(new BufferedOutputStream(Files.newOutputStream(file), 1 << 20), 1 << 16, GZIP_LEVEL);
            }
            out.write(record, 0, length);
            count++;
        }

        /** @return 書いたレコード数 */
        public long getCount() {
            return count;
        }

        /** @return 作ったファイル数 */
        public int getFileCount() {
            return fileCount;
        }

        /** 今のファイルを閉じる
         * @throws IOException 閉じられなかった場合 (GZIP の最後の書き込みに失敗した場合など)
         */
        @Override
        public void close() throws IOException {
            if (out != null) {
                try {
                    out.close();
                } finally {
                    out = null;
                }
            }
        }
    }



    /**
     * overrideFlag の設定
     * @param overrideFlag override Flag
     */
    public void setOverrideFlag(boolean overrideFlag) {
        this.overrideFlag = overrideFlag;
    }

    /**
     * overrideFlag の取得
     * @return overrideFlag
     */
    public boolean getOverrideFlag() {
        return overrideFlag;
    }

    /**
     * useSearchFlag の設定
     * @param useSearchFlag サーチフラグ
     */
    public void setUseSearchFlag(boolean useSearchFlag) {
        this.useSearchFlag = useSearchFlag;
    }

    /**
     * useSearchFlag の取得
     * @return useSearchFlag
     */
    public boolean getUseSearchFlag() {
        return useSearchFlag;
    }
    /**
     * 局面を推定用 (検証用) にするかどうかを、局面のキーのハッシュ値で決める。
     * キーだけで決まるので、DB の読み込み順に関係なく、同じ局面は必ず同じ側 (学習用か推定用) になる。
     * @param key 局面のキー (4 つ)
     * @return 推定用にする場合は true
     */
    public static boolean isValidation(long[] key) {
        return Long.remainderUnsigned(hash(key), VALIDATION_BUCKETS) == 0;
    }

    /** 局面のキーのハッシュ値
     * @param key 局面のキー (4 つ)
     * @return ハッシュ値
     */
    static long hash(long[] key) {
        long h = 0x9E3779B97F4A7C15L;
        for (long k : key) {
            h = mix64(h ^ k);
        }
        return h;
    }

    /** 64 ビットのハッシュ値を混ぜる (SplitMix64 の最後の処理)
     * @param z 値
     * @return 混ぜた値
     */
    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** count.json のうち、レコードの形を書く部分 (先頭)
     * @return JSON の文字列の先頭
     */
    private static String formatJson() {
        return "{\"record_bytes\": " + RECORD_BYTES
                + ", \"input_dtype\": \"" + INPUT_DTYPE + "\""
                + ", \"channel_max\": " + InputGen.MAX_CHANNEL;
    }

    /** count.json の中身を作る
     * @param train 学習用の件数
     * @param val 推定用 (検証用) の件数
     * @return JSON の文字列
     */
    public static String toCountJson(long train, long val) {
        return formatJson()
                + ", \"train\": " + train
                + ", \"val\": " + val + "}\n";
    }

    /** 平滑化の進行度が 1.0 (終盤) になる手数。
     * 進行度は 手数 / この値 にする (それ以上の手数は 1.0)。
     * ふつうは 120 手。最大手数 (config.properties の app.max.moves) がそれより短ければ、最大手数にする
     */
    public static final long PROGRESS_FULL_TURN = progressFullTurn();

    /** PROGRESS_FULL_TURN を最大手数から決める
     * @return 手数
     */
    private static long progressFullTurn() {
        try {
            return MaxMoves.fullProgress(MaxMoves.parse(MyPropertiesAccess.getString(PropertyDefine.APP_MAX_MOVES)));
        } catch (IOException e) {
            return MaxMoves.fullProgress(MaxMoves.DEFAULT);  // 設定が読めない
        }
    }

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

    /** 勝敗から勝率を作るときに、事前の勝率 (対局数が少ない局面ほど近づく値) を駒の損得から作るか。
     * false の場合は 0.5 (中立)。
     * 1 局しか出てこない局面は勝敗だけでは教師信号がばらつくので、駒の損得に寄せて「駒得は有利」を学ばせる
     */
    public static final boolean USE_MATERIAL_PRIOR = true;

    /** 勝敗から教師信号 (先手勝率) を作る
     * @param table 局面テーブル
     * @param win 先手勝数
     * @param los 先手負数
     * @param turn 手数
     * @param max 総手数
     * @return 先手勝率
     */
    public static float resultRate(Table table, long win, long los, long turn, long max) {
        final double prior = USE_MATERIAL_PRIOR ? Material.senteRate(table) : 0.5;
        return DatabaseInfo.getWinLosToRate(win, los, turn, max, prior);
    }

    /** 探索値を混ぜる割合 (序盤。進行度 0.0)。序盤ほど勝敗が当てにならないので、探索値を多くする */
    public static final float LAMBDA_OPENING = 0.7f;

    /** 探索値を混ぜる割合 (終盤。進行度 1.0) */
    public static final float LAMBDA_ENDING = 0.4f;

    /** 探索値の DB をアタッチするときの名前 (SELECT_ALL_TABLE_WITH_SEARCH の「search.」と合わせること) */
    private static final String SEARCH_SCHEMA = "search";

    /** 探索値付きで局面を select する SQL (A004DBSearch の searchtable を LEFT JOIN する。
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

    /**
     * 探索値がある局面だけを読む select 文にする (探索値の DB を LEFT JOIN から INNER JOIN に変える)
     * @param selectWithSearch {@link #toSelectWithSearch} で作った select 文
     * @return 探索値がある局面だけを読む select 文
     */
    static String toSearchedOnly(String selectWithSearch) {
        return selectWithSearch.replace("LEFT JOIN search.searchtable", "INNER JOIN search.searchtable");
    }

    /** true: 探索値がある局面だけを書き出す */
    private boolean searchedOnly = false;

    /**
     * 探索値がある局面だけを書き出すかを設定する (中盤の局面で使う。
     * 同じ局面が remain に勝敗だけの教師信号で入っているので、読み直していないものを混ぜても意味が無い)
     * @param searchedOnly true: 探索値がある局面だけを書き出す
     */
    void setSearchedOnly(boolean searchedOnly) {
        this.searchedOnly = searchedOnly;
    }

    /** true: 勝敗を使わず、探索値だけを教師信号にする */
    private boolean searchTargetOnly = false;

    /**
     * 探索値だけを教師信号にするかを設定する (見誤りやすい局面で使う。棋譜に無い局面なので、勝敗が分からない)
     * @param searchTargetOnly true: 探索値だけを教師信号にする
     */
    void setSearchTargetOnly(boolean searchTargetOnly) {
        this.searchTargetOnly = searchTargetOnly;
    }

    /** 勝敗が分からない局面の学習の重み (1 局だけの局面と同じにする) */
    static final float SEARCH_TARGET_WEIGHT = getSampleWeight(TableDefine.ONE_WIN, TableDefine.ONE_LOS);

    /** 今の局面の探索値 (手番側の勝率。無い場合は null)。createSaveData() に渡すために使う */
    private Float searchEval = null;

    /** 探索値の偏りの補正 (1 回目の読み込みで集計し、2 回目の書き出しで使う) */
    private final SearchBias searchBias = new SearchBias();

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
     * <li>何局も指されていて、探索値が勝敗と大きく食い違う局面は、λ を減らす ({@link #disagreeScale})</li>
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
        final float s = Math.clamp(search, 0.0f, 1.0f);
        final float lambda = searchLambda(turn, max) * disagreeScale(result, s, win, los);
        return lambda * s + (1.0f - lambda) * result;
    }

    /** 探索値と勝敗の勝率が、これ以上違えば「食い違っている」とみなす (勝率の差) */
    public static final float DISAGREE_GAP = 0.25f;

    /** 食い違いを勝敗の側に寄せる、最低の対局数 (これより少ない局面は勝敗がばらつくので寄せない) */
    public static final double DISAGREE_MIN_GAMES = 5.0;

    /** 食い違っているときに、探索値を混ぜる割合 λ に掛ける値 */
    public static final float DISAGREE_LAMBDA_SCALE = 0.5f;

    /**
     * 探索値と勝敗の勝率が大きく食い違う局面では、探索値を混ぜる割合を減らす (自分の甘さを学び直させる)。
     * <p>
     * 探索値は今の model で読んだ値なので、model の見落とし (端攻めや、早すぎる仕掛けの危なさなど) を
     * そのまま引き継ぐ。何局も指されて勝敗がはっきりしている局面で、探索値がそれと大きく違うなら、
     * 見落としている可能性が高いので、勝敗の方を信じる。
     * やねうら王との対局で見えた「中盤で自分を甘く見る」傾向を、ShogiO 自身のデータだけで直すための補正。
     * </p>
     * @param result 勝敗から作った手番側の勝率
     * @param search 探索値 (手番側の勝率。0.0～1.0 に収めたもの)
     * @param win 勝ち数 (重み付き)
     * @param los 負け数 (重み付き)
     * @return λ に掛ける値 (食い違っていなければ 1.0)
     */
    public static float disagreeScale(float result, float search, long win, long los) {
        final double games = (win + los) / (double) (TableDefine.ONE_WIN + TableDefine.ONE_LOS);
        if ((games < DISAGREE_MIN_GAMES) || (Math.abs(search - result) < DISAGREE_GAP)) {
            return 1.0f;
        }
        return DISAGREE_LAMBDA_SCALE;
    }

    /**
     * 探索値の DB を、読み取り専用でアタッチする SQL を作る (接続は {@link DBBase#readOnlyConfig()} で開いておく)
     * @param searchDb 探索値の DB のパス
     * @return SQL
     */
    static String toAttachSql(String searchDb) {
        return "ATTACH DATABASE '" + toReadOnlyUri(searchDb).replace("'", "''") + "' AS " + SEARCH_SCHEMA;
    }

    /**
     * 探索値の DB (A004DBSearch が作る 元の名前_search.db) があれば、アタッチする
     * @param stmtTarget 読み込む DB のステートメント
     * @return アタッチした場合は true
     * @throws IOException プロパティを読めない場合
     * @throws SQLException アタッチに失敗した場合
     */
    private boolean attachSearchDb(Statement stmtTarget) throws IOException, SQLException {
        final String sourceDb = MyPropertiesAccess.toLocalPath(MyPropertiesAccess.getString(getLoadDb()[0]));
        final String searchDb = A004DBSearch.toSearchDbPath(sourceDb);
        if (! this.getUseSearchFlag()) {
            System.out.println("探索値の DB はこの処理では使用しません: " + searchDb);
            return false;
        }
        if (!fileExists(searchDb)) {
            System.out.println("探索値の DB がありません (勝敗だけで教師信号を作ります): " + searchDb);
            return false;
        }
        System.out.println("探索値の DB があります (教師信号としてattachします): " + searchDb);
        final String execute = toAttachSql(searchDb);
        stmtTarget.execute(execute);
        System.out.println(execute);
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
     * @param ignoredArg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws SQLException, IOException {
        A006DBWrite db = new A006DBWrite();

        final String sourceDb = MyPropertiesAccess.toLocalPath(
                MyPropertiesAccess.getString(A004DBSearch.READ_DB));
        final File searchDb = new File(A004DBSearch.toSearchDbPath(sourceDb));
        //
        // 序盤の局面は、定跡で指すので学習データに書き出さない (total と remain)。
        // estimate は初期局面から数手の局面だけを、学習の後の表示に使うので、そのまま書き出す
        // (この手数 0 の行は、定跡ではなく、棋譜を集計した初期局面)
        final String where = skipOpeningWhere(MyPropertiesAccess.getString(PropertyDefine.APP_DB_WRITE_SKIP_TURN));
        System.out.println("序盤の局面を除く条件: " + where);
        //
        db.setUseSearchFlag(false);
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_ESTIMATE});
        db.setSelectSql(SELECT_ALL_TABLE + ";");
        db.setCountSql(COUNT_TABLE + ";");
        runIfStale(db, List.of());
        //
        // 探索値を使うのは total だけ。探索値の DB が total の学習データより新しい場合も作り直す
        db.setUseSearchFlag(true);
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_TOTAL});
        db.setSelectSql(SELECT_ALL_TABLE + where + ";");
        db.setCountSql(COUNT_TABLE + where + ";");
        runIfStale(db, List.of(searchDb));
        //
        // 中盤の局面 (A003DBDivide が選び、A004DBSearch が読み直したもの)
        writeMiddle(db);
        //
        // 見誤りやすい局面 (A005DBOverlook が選び、読み直したもの)
        writeOverlook(db);
        //
        db.setUseSearchFlag(false);
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_REMAIN});
        db.setSelectSql(SELECT_ALL_TABLE + where + ";");
        db.setCountSql(COUNT_TABLE + where + ";");
        runIfStale(db, List.of());
    }

    /** 手数 0 の局面 (定跡ファイルだけにある局面と、初期局面) を除く条件 */
    static final String WITHOUT_BOOK_WHERE = " WHERE (0 < t.turn)";

    /**
     * 序盤の局面を除く条件を作る。
     * 手数は turntable の turn (初期局面が 0)。何局にも出た局面は、いちばん早い手数が入っている。
     * 定跡ファイルだけにある局面は、手数が分からず 0 なので、これも除く (30 手目までの定跡で、対局では定跡で指す)。
     * 棋譜にも出てくる定跡の局面には、棋譜の手数が入っている (MyTimer.TURN_UPDATE_WHERE)。
     * 手数 0 の局面の勝敗は定跡から入れた値で、正確ではないので、設定が無くても (0 や負の値でも) 必ず除く
     * @param value 設定の値 (この手数までを除く。設定が無いとキーの名前が入っている)
     * @return WHERE 句
     */
    static String skipOpeningWhere(String value) {
        if ((value == null) || value.isBlank() || value.equals(PropertyDefine.APP_DB_WRITE_SKIP_TURN)) {
            return WITHOUT_BOOK_WHERE;
        }
        return " WHERE (" + Math.max(0, Integer.parseInt(value.trim())) + " < t.turn)";
    }

    /**
     * 中盤の局面のうち、探索値がある局面だけを書き出す。
     * まだ読み直していない (最初の学習の前で model が無い) 場合は書き出さない (A001_create.py は混ぜずに学習する)
     * @param db 書き出しに使う A006DBWrite
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    private static void writeMiddle(A006DBWrite db) throws SQLException, IOException {
        if (!A003DBDivide.isMiddleEnabled()) {
            return;
        }
        final File middleSearch = new File(A004DBSearch.toSearchDbPath(MyPropertiesAccess.toLocalPath(
                MyPropertiesAccess.getString(PropertyDefine.APP_DB_MIDDLE))));
        if (!middleSearch.exists()) {
            System.out.println("skip 中盤の局面: 探索値の DB がまだありません: " + middleSearch);
            return;
        }
        db.setUseSearchFlag(true);
        db.setSearchedOnly(true);
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_MIDDLE});
        // 手数の範囲は A003DBDivide が選んでいるが、範囲を 0 からに変えても、手数 0 の局面は入れない
        db.setSelectSql(SELECT_ALL_TABLE + WITHOUT_BOOK_WHERE + ";");
        db.setCountSql(COUNT_TABLE + WITHOUT_BOOK_WHERE + ";");
        runIfStale(db, List.of(middleSearch));
        db.setSearchedOnly(false);
    }

    /**
     * 見誤りやすい局面を、読み直した値だけを教師信号にして書き出す。まだ読み直していなければ書き出さない
     * @param db 書き出しに使う A006DBWrite
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    private static void writeOverlook(A006DBWrite db) throws SQLException, IOException {
        if (!A005DBOverlook.isEnabled()) {
            return;
        }
        final File overlook = A005DBOverlook.overlookDb();
        final File search = new File(A004DBSearch.toSearchDbPath(overlook.getPath()));
        if (!overlook.exists() || !search.exists()) {
            System.out.println("skip 見誤りやすい局面: 探索値の DB がまだありません: " + search);
            return;
        }
        db.setUseSearchFlag(true);
        db.setSearchedOnly(true);
        db.setSearchTargetOnly(true);
        db.setLoadDB(new String[] {PropertyDefine.APP_DB_OVERLOOK});
        db.setSelectSql(SELECT_ALL_TABLE + ";");
        db.setCountSql(COUNT_TABLE + ";");
        runIfStale(db, List.of(search));
        db.setSearchedOnly(false);
        db.setSearchTargetOnly(false);
    }

    /**
     * 学習データを書き出す。読み込む DB か、ほかに使うファイルが学習データより新しければ、作り直す
     * @param db 読み込む DB などを設定した A006DBWrite
     * @param others 読み込む DB のほかに使うファイル (探索値の DB など)
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     */
    static void runIfStale(A006DBWrite db, List<File> others) throws SQLException, IOException {
        final String binDir = db.setTargetDb();
        final List<File> sources = new ArrayList<>(db.loadDbFiles());
        sources.addAll(others);
        db.setOverrideFlag(isAnyNewer(sources, Paths.get(binDir)) || isOtherFormat(Paths.get(binDir)));
        db.setSaveDB(binDir);
        db.run();
        db.setOverrideFlag(false);
    }

    /** 元のファイルのどれかが、学習データ (A006 が最後に書く count.json) より新しいか
     * @param sources 元のファイル (読み込む DB、探索値の DB。無いファイルは比べない)
     * @param binDir 学習データのフォルダ
     * @return 元のファイルのどれかの方が新しい場合は true。学習データが無い場合は false
     *     (学習データが無い場合は、どのみち作るので false でよい)
     */
    static boolean isAnyNewer(List<File> sources, Path binDir) {
        final File count = binDir.resolve(COUNT_FILE).toFile();
        return count.exists() && !isUpToDate(count, sources);
    }

    /** 書き出してある学習データのレコードの形が、今の形と違うか (違えば、そのままでは学習に使えない)
     * @param binDir 学習データのフォルダ
     * @return 違う場合は true。学習データが無い場合は false (どのみち作るので false でよい)
     * @throws IOException count.json を読めない場合
     */
    static boolean isOtherFormat(Path binDir) throws IOException {
        final Path count = binDir.resolve(COUNT_FILE);
        return Files.exists(count) && !Files.readString(count, StandardCharsets.UTF_8).startsWith(formatJson());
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

    /**
     * 保存先は DB ではなくフォルダで、出来上がりは count.json で見分けるので、作りかけの名前は使わない。
     * @return false
     */
    @Override
    protected boolean useTempDb() {
        return false;
    }

    /**
     * メイン処理。
     * count.json がある場合は、出力済みなので飛ばす。
     * count.json が無い場合は、途中で止まった残りや古い形式 (inp_/out_/wgt_*.zip) のファイルを消してから作り直す。
     * @throws IOException IO Exception
     * @throws SQLException sql exception
     */
    @Override
    public void run() throws IOException, SQLException {
        final Path dir = Paths.get(MyPropertiesAccess.getString(getSaveDb()));
        if (this.getOverrideFlag()) {
            // オーバーライドフラグが立っていたらメッセージを出して継続
            System.out.println("override db=" + dir);
        } else if (Files.exists(dir.resolve(COUNT_FILE))) {
            // ファイルが出力済であるならskip
            System.out.println("skip db=" + dir);
            return;
        }
        if (Files.isDirectory(dir)) {
            cleanSaveDir(dir);
        }
        super.run();  // フォルダが無いので、DBBase は飛ばさずに runSearch() を呼ぶ
    }

    /**
     * 出力先のフォルダから、このクラスが作るファイル (と古い形式の zip) を消し、フォルダも消す。
     * 知らないファイルが残っている場合は、フォルダを消せないので例外にする
     * @param dir 出力先のフォルダ
     * @throws IOException 消せなかった場合
     */
    public static void cleanSaveDir(Path dir) throws IOException {
        long deleted = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path f : files) {
                final String name = f.getFileName().toString();
                final boolean record = (name.startsWith(TRAIN_PREFIX) || name.startsWith(VAL_PREFIX))
                        && name.endsWith(RECORD_SUFFIX);
                final boolean oldZip = name.matches("(inp|out|wgt)_\\d+\\.zip");
                if (record || oldZip || name.equals(COUNT_FILE)) {
                    Files.delete(f);
                    deleted++;
                }
            }
        }
        System.out.println("作り直すので古いファイルを消しました: " + dir + " " + deleted + " 個");
        Files.delete(dir);  // 知らないファイルが残っている場合は DirectoryNotEmptyException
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
        final String joinedSql = withSearch ? toSelectWithSearch(getSelectSql()) : getSelectSql();
        final String selectSql = (withSearch && searchedOnly) ? toSearchedOnly(joinedSql) : joinedSql;
        final String folderPathString = setTargetDb();
        System.out.println(selectSql);
        final Path folderPath = Paths.get(folderPathString);
        mixedCount = 0;
        searchEval = null;
        searchBias.clear();
        trainWriter = new RecordWriter(folderPath, TRAIN_PREFIX, RECORDS_PER_FILE);
        valWriter = new RecordWriter(folderPath, VAL_PREFIX, RECORDS_PER_FILE);
        //
        // ORDER BY RANDOM() は DB 全体を並べ替えるのでとても遅い。
        // かわりに、1 回目で行をランダムに選んだ作業ファイルに振り分け、
        // 2 回目で作業ファイルを 1 つずつメモリで並べ替えて書き出す (外部シャッフル)
        final Path shuffleDir = Paths.get(folderPathString + SHUFFLE_DIR_SUFFIX);
        final int shardCount = toShardCount(countMax);
        super.setCountMax(countMax * 2); // 振り分けと書き出しの 2 回分
        boolean completed = false;
        long countNow = 0;
        try {
            prepareShuffleDir(shuffleDir);
            //
            // 1 回目: 作業ファイルに振り分ける
            final SplittableRandom random = new SplittableRandom();
            final DataOutputStream[] shards = new DataOutputStream[shardCount];
            try {
                for (int i = 0; i < shardCount; i++) {
                    shards[i] = new DataOutputStream(new BufferedOutputStream(
                            Files.newOutputStream(shardPath(shuffleDir, i)), SHARD_BUFFER));
                }
                try (ResultSet rs = executeQueryWithProgress(stmtTarget, selectSql, countMax)) {
                    while (rs.next()) {
                        countNow++;
                        final DataOutputStream out = shards[random.nextInt(shardCount)];
                        out.writeLong(rs.getLong("key1"));
                        out.writeLong(rs.getLong("key2"));
                        out.writeLong(rs.getLong("key3"));
                        out.writeLong(rs.getLong("key4"));
                        out.writeLong(rs.getLong("win"));
                        out.writeLong(rs.getLong("los"));
                        out.writeLong(rs.getLong("turn"));
                        out.writeLong(toProgressMax(rs.getLong("max")));
                        double eval = Double.NaN;  // 探索値が無い印
                        if (withSearch) {
                            final double v = rs.getDouble("seval");
                            if (!rs.wasNull()) {
                                eval = v;
                                if (!searchTargetOnly) {
                                    addSearchBias(rs, (float) v);
                                }
                            }
                        }
                        out.writeDouble(eval);
                        printTimer(
                                countNow, null, null, null,
                                "1/2 sort");
                    }
                } finally {
                    endQueryProgress(stmtTarget);
                }
            } finally {
                for (DataOutputStream out : shards) {
                    if (out != null) {
                        out.close();
                    }
                }
            }
            if (withSearch && !searchTargetOnly) {
                System.out.println(searchBias);
            }
            //
            // 2 回目: 作業ファイルを 1 つずつ読み、並べ替えて書き出す
            final long[] key = new long[4];
            for (int i = 0; i < shardCount; i++) {
                final Path shard = shardPath(shuffleDir, i);
                final int rows = (int) (Files.size(shard) / SHARD_ROW_BYTES);
                final long[][] data = new long[rows][];
                final double[] evals = new double[rows];
                try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                        Files.newInputStream(shard), SHARD_BUFFER))) {
                    for (int r = 0; r < rows; r++) {
                        final long[] row = new long[8];
                        for (int c = 0; c < row.length; c++) {
                            row[c] = in.readLong();
                        }
                        data[r] = row;
                        evals[r] = in.readDouble();
                    }
                }
                Files.delete(shard);
                // Fisher-Yates で並べ替えながら書き出す
                for (int r = rows - 1; 0 <= r; r--) {
                    final int j = random.nextInt(r + 1);
                    final long[] row = data[j];
                    final double eval = evals[j];
                    data[j] = data[r];
                    evals[j] = evals[r];
                    //
                    countNow++;
                    key[0] = row[0];
                    key[1] = row[1];
                    key[2] = row[2];
                    key[3] = row[3];
                    searchEval = Double.isNaN(eval) ? null : (float) eval;
                    createSaveData(null, null,
                            new TableKey(key), row[4], row[5], row[6], row[7]);
                    printTimer(countNow, null, null, null, "2/2 write mixed=" + mixedCount);
                }
            }
            completed = true;
        } finally {
            if (completed) {
                close();  // 正常に終わった場合は、閉じるときの例外 (書き込みの失敗) をそのまま投げる
            } else {
                try {
                    close();
                } catch (IOException e) {
                    // 先に起きた例外を優先する
                }
            }
            searchEval = null;
            deleteShuffleDir(shuffleDir);
            if (withSearch) {
                stmtTarget.execute("DETACH DATABASE " + SEARCH_SCHEMA);
            }
        }
        countNow /= 2;  // 振り分けと書き出しで 2 回数えている
        //
        // 件数を書く (最後に書くので、終わった印にもなる)
        Files.writeString(folderPath.resolve(COUNT_FILE),
                toCountJson(trainWriter.getCount(), valWriter.getCount()), StandardCharsets.UTF_8);
        System.out.println(getTime(System.currentTimeMillis()) + "DB write end count="
                + String.format(Locale.JAPANESE, "%,d", countNow)
                + " train=" + String.format(Locale.JAPANESE, "%,d", trainWriter.getCount())
                + " val=" + String.format(Locale.JAPANESE, "%,d", valWriter.getCount())
                + " 探索値を混ぜた局面=" + String.format(Locale.JAPANESE, "%,d", mixedCount));
    }

    /** 探索値の偏りの集計に、今の行を足す (探索値を混ぜない局面は足さない)
     * @param rs 今の行
     * @param search 探索値 (手番側の勝率)
     * @throws SQLException 読めなかった場合
     */
    private void addSearchBias(ResultSet rs, float search) throws SQLException {
        final long win = rs.getLong("win");
        final long los = rs.getLong("los");
        if ((win <= 0) || (los <= 0) || Float.isNaN(search)) {
            return;
        }
        final long turn = rs.getLong("turn");
        final long max = toProgressMax(rs.getLong("max"));
        final TableKey key = new TableKey(new long[] {
                rs.getLong("key1"), rs.getLong("key2"), rs.getLong("key3"), rs.getLong("key4")});
        searchBias.add(moverResultRate(key.createTable(), win, los, turn, max), search,
                getSampleWeight(win, los), turn, max);
    }

    /** 勝敗から教師信号 (手番側の勝率) を作る
     * @param table 局面テーブル
     * @param win 先手勝数
     * @param los 先手負数
     * @param turn 手数
     * @param max 総手数 (toProgressMax() の後の値)
     * @return 手番側の勝率
     */
    private static float moverResultRate(Table table, long win, long los, long turn, long max) {
        // 対局数が少ない局面は、駒の損得から見た勝率に寄せる
        final float rate = resultRate(table, win, los, turn, max);
        return (table.getSide() == 0) ? rate : 1.0f - rate;  // 後手番のときは反転する
    }

    /** 並べ替えの作業ファイルを置くフォルダ (出力先のフォルダ名の後ろに付ける) */
    public static final String SHUFFLE_DIR_SUFFIX = "_shuffle";

    /** 作業ファイルの 1 行の大きさ (key1～4、win、los、turn、max、探索値) */
    public static final int SHARD_ROW_BYTES = 8 * 9;

    /** 作業ファイルの読み書きのバッファ */
    private static final int SHARD_BUFFER = 1 << 16;

    /** 作業ファイルの数を決める (1 ファイルが出力の 1 ファイル分 (RECORDS_PER_FILE 行) くらいになるようにする)
     * @param countMax 全体の行数
     * @return 作業ファイルの数
     */
    public static int toShardCount(long countMax) {
        return (int) Math.max(1L, (countMax + RECORDS_PER_FILE - 1) / RECORDS_PER_FILE);
    }

    /** 作業ファイルのパス
     * @param dir 作業フォルダ
     * @param index 番号
     * @return パス
     */
    static Path shardPath(Path dir, int index) {
        return dir.resolve(String.format(Locale.JAPANESE, "shard_%05d.bin", index));
    }

    /** 作業フォルダを用意する (前に止まったときの作業ファイルが残っていたら消す)
     * @param dir 作業フォルダ
     * @throws IOException 用意できなかった場合
     */
    static void prepareShuffleDir(Path dir) throws IOException {
        deleteShuffleDir(dir);
        Files.createDirectories(dir);
    }

    /** 作業フォルダと作業ファイルを消す (無い場合は何もしない)
     * @param dir 作業フォルダ
     * @throws IOException 消せなかった場合
     */
    static void deleteShuffleDir(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "shard_*.bin")) {
            for (Path f : files) {
                Files.delete(f);
            }
        }
        Files.delete(dir);  // 知らないファイルが残っている場合は DirectoryNotEmptyException
    }

    /** テスト用に、書き出し先を開いて今の局面の探索値を入れる
     * @param dir 出力先のフォルダ
     * @param search 探索値
     */
    void openForTest(Path dir, Float search) {
        trainWriter = new RecordWriter(dir, TRAIN_PREFIX, RECORDS_PER_FILE);
        valWriter = new RecordWriter(dir, VAL_PREFIX, RECORDS_PER_FILE);
        searchEval = search;
    }

    /**
     * 終了処理 (学習用と推定用のファイルを閉じる)
     * @throws IOException 閉じられなかった場合
     */
    public void close() throws IOException {
        try {
            if (trainWriter != null) {
                trainWriter.close();
            }
        } finally {
            if (valWriter != null) {
                valWriter.close();
            }
        }
    }

    @Override
    public void createSaveData(
            PreparedStatement ignore2,
            PreparedStatement ignore3,
            TableKey tableKey,
            long win, long los,
            long turn, long max)
            throws SQLException {
        try {
            final Table table = tableKey.createTable();
            inputGen.updateTable(table);
            float[] input = inputGen.getInput();
            //
            // 入力
            bufferRec.clear();
            putInput(bufferRec, input);
            //
            //inputGen.print(input); // 表示
            //
            // 勝敗が分からない局面は、探索値をそのまま教師信号にする (勝敗が無いので、偏りの補正もしない)
            if (searchTargetOnly) {
                if (searchEval == null) {
                    throw new IOException("探索値がありません: " + tableKey);
                }
                mixedCount++;
                bufferRec.putFloat(Math.clamp(searchEval, 0.0f, 1.0f));
                bufferRec.putFloat(SEARCH_TARGET_WEIGHT);
                final RecordWriter target = isValidation(tableKey.getKey()) ? valWriter : trainWriter;
                target.write(bufferRec.array(), RECORD_BYTES);
                return;
            }
            //
            // 教師信号
            float output = moverResultRate(table, win, los, turn, max);
            //
            // 探索値 (手番側の勝率) があれば、偏りを補正してから混ぜる
            final Float search = (searchEval == null) ? null : (Float) searchBias.correct(searchEval, turn, max);
            if ((search != null) && (0 < win) && (0 < los)) {
                mixedCount++;
            }
            output = mixTarget(output, search, win, los, turn, max);
            bufferRec.putFloat(output);
            //
            // 学習の重み (多くの対局に出てきた局面ほど重い)
            bufferRec.putFloat(getSampleWeight(win, los));
            //
            // 局面のキーで学習用か推定用 (検証用) かに振り分けて書く
            RecordWriter writer = isValidation(tableKey.getKey()) ? valWriter : trainWriter;
            writer.write(bufferRec.array(), RECORD_BYTES);
            //
        } catch (IOException e) {
            throw new SQLException(e);
        }
    }
}
