package com.github.tand0.shogio.util;


import static com.github.tand0.shogio.util.TableDefine.B_MAX;

import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Locale;

/** Input 変換を行う。
 * Tableを変換して３次元のデータ [x][y][チャネル] にする
 * (後手番の場合は上下反転して先手番にしてから変換するので、先手が自分、後手が相手になる)
 * <ul>
 *   <li>0面目～13面目は自分 (先手) のコマ。
 *       歩、香、桂、銀、金、角、飛、王、と、成香、成桂、成銀、馬、竜 の順 (コマがあるマスが 1)</li>
 *   <li>14面目～27面目は相手 (後手) のコマ。並びは自分と同じ</li>
 *   <li>28面目～34面目は自分 (先手) の持ちコマ。
 *       歩、香、桂、銀、金、角、飛 の順 (全てのマスに 持っている枚数 / 最大枚数)</li>
 *   <li>35面目～41面目は相手 (後手) の持ちコマ。並びは自分と同じ</li>
 *   <li>42面目は自分 (先手) の効き、43面目は相手 (後手) の効き (効いているコマの数 × 0.1)</li>
 * </ul>
 */
public class InputGen {
    /** コマの種類の数 (歩～王の 8 種類と、成りゴマ 6 種類) */
    public static final int KOMA_TYPE_NUM = 14;

    /** コマのチャネルの先頭 (先手は KOMA_CHANNEL から、後手は KOMA_CHANNEL + KOMA_TYPE_NUM から) */
    public static final int KOMA_CHANNEL = 0;

    /** 持ちコマの種類の数 (歩、香、桂、銀、金、角、飛) */
    public static final int TEGOMA_TYPE_NUM = 7;

    /** 持ちコマのチャネルの先頭 (先手は TEGOMA_CHANNEL から、後手は TEGOMA_CHANNEL + TEGOMA_TYPE_NUM から) */
    public static final int TEGOMA_CHANNEL = KOMA_CHANNEL + KOMA_TYPE_NUM * 2;

    /** 利きコマチャネルの位置 (先手は DANGER_CHANNEL、後手は DANGER_CHANNEL + 1) */
    public static final int DANGER_CHANNEL = TEGOMA_CHANNEL + TEGOMA_TYPE_NUM * 2;

    /** 全チャネル数 */
    public static final int MAX_CHANNEL = DANGER_CHANNEL + 2;

    /** 1局面分のインプットの大きさ */
    public static final int INPUT_SIZE = TableDefine.B_MAX * TableDefine.B_MAX * MAX_CHANNEL;

    /** 効き 1 つ分の値 */
    private static final float DANGER_VALUE = 0.1f;

    /** 持ちコマの最大枚数 (添字は歩=0 ～ 飛=6) */
    private static final int[] TEGOMA_MAX = {18, 4, 4, 4, 4, 2, 2};

    /** 成り情報付きのコマ種別 (コマの下位 4 bit) から、コマのチャネルの位置への変換表。
     * 使わない値 (空白と成金) は -1
     */
    private static final int[] KOMA_TO_INDEX = new int[16];

    /** コマのチャネルの位置から、成り情報付きのコマ種別への変換表 */
    private static final byte[] INDEX_TO_KOMA = new byte[KOMA_TYPE_NUM];

    static {
        Arrays.fill(KOMA_TO_INDEX, -1);
        int index = 0;
        // 歩～王
        for (byte koma = TableDefine.pP; koma <= TableDefine.pK; koma++) {
            INDEX_TO_KOMA[index] = koma;
            KOMA_TO_INDEX[koma] = index++;
        }
        // と、成香、成桂、成銀、馬、竜 (金は成れないので除く)
        final byte[] nari = {TableDefine.pP, TableDefine.pL, TableDefine.pN,
                TableDefine.pS, TableDefine.pB, TableDefine.pR};
        for (byte base : nari) {
            byte koma = (byte) (base + TableDefine.pK);
            INDEX_TO_KOMA[index] = koma;
            KOMA_TO_INDEX[koma] = index++;
        }
    }

    /** データそのもの */
    private final float[] result = new float[INPUT_SIZE];

    /** 上下反転用の作業テーブル (updateTable() のたびに局面テーブルを作らないように使い回す) */
    private final Table workVertical = Table.createNullTable();

    /** 左右反転用の作業テーブル (updateTable() のたびに局面テーブルを作らないように使い回す) */
    private final Table workHorizontal = Table.createNullTable();

    /** コマが無いマスの bitboard の作業領域 (玉は効きを通過させるので空き扱いにする) */
    private final long[] space = new long[2];

    /** コマの効きの bitboard の作業領域 */
    private final long[] effect = new long[2];

    /** 効いているコマの数の桁数 (1 つのマスに効くコマは多くても 18 なので 5 桁で足りる) */
    private static final int COUNT_BITS = 5;

    /** 効いているコマの数の桁 0～63 のマス (先手は 0～4、後手は 5～9。添字 k は 2^(k % 5) の桁) */
    private final long[] countLo = new long[COUNT_BITS * 2];

    /** 効いているコマの数の桁 64～80 のマス (添字は countLo と同じ) */
    private final long[] countHi = new long[COUNT_BITS * 2];

    /** 盤面の位置 (x + y * B_MAX) から、result のそのマスの先頭の位置への変換表 */
    private static final int[] SQUARE_BASE = new int[B_MAX * B_MAX];

    static {
        for (int pos = 0; pos < B_MAX * B_MAX; pos++) {
            SQUARE_BASE[pos] = (((pos % B_MAX) * B_MAX) + (pos / B_MAX)) * MAX_CHANNEL;
        }
    }

    /** 1 局面で、マスごとに値を入れる数の上限 (コマ 40 + 効き 81 × 2) */
    private static final int MAX_WRITTEN = 40 + (B_MAX * B_MAX * 2);

    /** 0 以外を入れた result の位置 (次の updateTable() で 0 に戻す) */
    private final int[] written = new int[MAX_WRITTEN];

    /** written に入っている数 */
    private int writtenNum = 0;

    /** 持ちコマのチャネルに今入っている値 (添字は チャネル - TEGOMA_CHANNEL。値が変わったチャネルだけを書き直す) */
    private final float[] tegomaValue = new float[TEGOMA_TYPE_NUM * 2];

    /** コンストラクタ */
    public InputGen() {
    }

    /** コマのチャネルの位置を取得する
     * @param koma 手番の情報を付けたコマ
     * @return チャネルの位置 (コマでない場合は -1)
     */
    public static int getKomaChannel(byte koma) {
        // Table.getKomaOnly() は成り情報も消してしまうので、下位 4 bit (成り情報付きのコマ種別) を使う
        final int index = KOMA_TO_INDEX[koma & 0xF];
        if (index < 0) {
            return -1;
        }
        return KOMA_CHANNEL + (Table.isSideKoma(koma) * KOMA_TYPE_NUM) + index;
    }

    /** 持ちコマのチャネルの位置を取得する
     * @param koma 持ちコマの種類 (歩～飛)
     * @param side 手番 (0:先手, 1:後手)
     * @return チャネルの位置
     */
    public static int getTegomaChannel(byte koma, int side) {
        return TEGOMA_CHANNEL + (side * TEGOMA_TYPE_NUM) + (koma - TableDefine.pP);
    }

    /**
     * テーブルキーから Layer が生成するテーブルを取得する。
     * 1. 後手番の場合、先手番になる
     * 2. 反転している可能性がある
     * <p>
     * updateTable() で入力を作って get3DToTable() で戻した局面と同じだが、
     * キーに要るのは局面だけなので、入力は作らない (getInput() の中身は変わらない)
     * @param key 元となるテーブルキー
     * @return InputGen が生成するテーブルキー
     */
    public synchronized TableKey createInputGenKey(TableKey key) {
        return new TableKey(normalize(key.createTable(), workVertical, workHorizontal));
    }

    /**
     * 入力にする向きの局面を選ぶ
     * 後手番の場合は上下反転して先手番にし、左右反転したものと比べて小さい方を使う。
     * 指し手の番号 (MoveLabel) の向きも、このメソッドで決める
     * @param table 局面テーブル
     * @param vertical 上下反転の結果を書き込む作業テーブル (先手番の局面なら使わないので null でもよい)
     * @param horizontal 左右反転の結果を書き込む作業テーブル
     * @return 必ず先手番の局面テーブル (table、vertical、horizontal のどれか。左右反転したときだけ horizontal になる)
     */
    static Table normalize(Table table, Table vertical, Table horizontal) {
        // 元のテーブルが後手番の場合、上下反転して先手番に替える
        // (作業テーブルを使い回すので、局面テーブルは新しく作らない)
        final Table fv = (0 == table.getSide()) ? table : table.flippingVertical(vertical);
        //
        // 左右反転しても評価値は同じだが、より小さい方を選ぶ
        final Table fh = fv.flippingHorizontal(horizontal);
        return (fv.compareTo(fh) <= 0) ? fv : fh;
    }

    /** resultから値を取得する
     * @param x 盤面の x 位置
     * @param y 盤面の y 位置
     * @param channel チャネルの位置
     * @return 値
     */
    public float get(int x, int y, int channel) {
        return result[((x * TableDefine.B_MAX) + y) * MAX_CHANNEL + channel];
    }
    /**
     * インプットを取得する
     * @return TensorFlow に渡すインプット (コピーせずに内部の配列をそのまま返す)
     */
    public synchronized float[] getInput() {
        return result;
    }

    /**
     * テーブルをレイヤ―に変換する
     * 後手番の場合は上下反転して先手番にし、左右反転したものと比べて小さい方を使う
     * @param paramTable 局面テーブル
     */
    public synchronized void updateTable(Table paramTable) {
        // 前回 0 以外を入れた所だけを 0 に戻す (全体の 3,564 個を毎回 0 で埋めない)
        clearWritten();
        //
        // 先手番にそろえて、左右の向きを選ぶ
        final Table table = normalize(paramTable, workVertical, workHorizontal);
        //
        // コマがあるマス (AllBitboard を作らずに局面テーブルから直接求める)
        final long occLo = table.occupiedLo();
        final long occHi = table.occupiedHi();
        space[0] = ~occLo;
        space[1] = ~occHi & 0x1FFFFL;  // 81ビット枠より先をクリアする
        AllBitboard.setBit(space, table.getMyOu(0));  // 玉は効きを通過させる
        AllBitboard.setBit(space, table.getMyOu(1));  // 玉は効きを通過させる
        //
        // 効いているコマの数 (手番ごと、ビットごとの桁) を 0 にする
        Arrays.fill(countLo, 0L);
        Arrays.fill(countHi, 0L);
        //
        // コマ数分のループ
        long lo = occLo;
        long hi = occHi;
        while ((lo | hi) != 0) {
            final int pos;
            if (lo != 0) {
                pos = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;  // 最下位ビットを落とす
            } else {
                pos = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            //
            // 局面上のコマの取得
            final byte koma = table.getKoma(pos);
            //
            // コマの種類と手番ごとのチャネルに 1 を入れる (空白は無視する)
            final int channel = getKomaChannel(koma);
            if (channel < 0) {
                continue;
            }
            put(SQUARE_BASE[pos] + channel, 1.0f);
            //
            // ここから利きの指定 (効いているコマの数を数える)
            final int side = Table.isSideKoma(koma);
            AllBitboard.createKomaBitboardEffect(effect, space, side, koma, pos);
            // 効きのあるマスの数を、マスごとではなく 81 マスまとめて 1 を足す (ビットごとの足し算)
            final int base = side * COUNT_BITS;
            addCount(countLo, base, effect[0]);
            addCount(countHi, base, effect[1] & 0x1FFFFL);
        }
        // 利きの場所に 効いているコマの数 × DANGER_VALUE を設定する (効きのあるマスだけを処理する)
        putDanger(0, DANGER_CHANNEL);
        putDanger(COUNT_BITS, DANGER_CHANNEL + 1);
        //
        // 持ちコマ (全てのマスに 持っている枚数 / 最大枚数 を入れる)
        // 前の局面と値が同じチャネルは、0 に戻すのも書き直すのも省く
        for (int side = 0 ; side <= 1 ; side++) {
            final boolean none = (table.getTegomaNum(side) == 0);
            for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
                final int sum = none ? 0 : table.getTegoma(koma, side);
                final float value = (sum == 0) ? 0f : (float) sum / TEGOMA_MAX[koma - TableDefine.pP];
                final int channel = getTegomaChannel(koma, side);
                if (tegomaValue[channel - TEGOMA_CHANNEL] == value) {
                    continue;  // 前と同じ値が入っている
                }
                tegomaValue[channel - TEGOMA_CHANNEL] = value;
                for (int i = channel; i < INPUT_SIZE; i += MAX_CHANNEL) {
                    result[i] = value;
                }
            }
        }
    }

    /** 効いているコマの数に 1 を足す (81 マス分をまとめて足す。桁ごとに繰り上がりを計算する)
     * @param count 効いているコマの数の桁 (count[base + k] が 2^k の桁)
     * @param base この手番の先頭の位置
     * @param effect 1 を足すマス
     */
    private static void addCount(long[] count, int base, long effect) {
        long carry = effect;
        for (int k = base; (carry != 0) && (k < base + COUNT_BITS); k++) {
            final long now = count[k];
            count[k] = now ^ carry;
            carry = now & carry;
        }
    }

    /** 効きの数を入れる (効きのあるマスだけを処理する)
     * @param base 効いているコマの数の、この手番の先頭の位置
     * @param channel チャネルの位置
     */
    private void putDanger(int base, int channel) {
        // [高速化] マスごとに 5 桁を 1 つずつ取り出さずに、桁ごとに立っているビットのマスだけに足す
        // (ほとんどのマスは効いているコマが 1 つなので、1 桁目しか立っていない)
        long lo = 0;
        long hi = 0;
        for (int k = 0; k < COUNT_BITS; k++) {
            final int add = 1 << k;
            long bLo = countLo[base + k];
            long bHi = countHi[base + k];
            lo |= bLo;
            hi |= bHi;
            while (bLo != 0) {
                dangerNum[Long.numberOfTrailingZeros(bLo)] += add;
                bLo &= bLo - 1;
            }
            while (bHi != 0) {
                dangerNum[64 + Long.numberOfTrailingZeros(bHi)] += add;
                bHi &= bHi - 1;
            }
        }
        while (lo != 0) {
            final int pos = Long.numberOfTrailingZeros(lo);
            lo &= lo - 1;
            put(SQUARE_BASE[pos] + channel, dangerNum[pos] * DANGER_VALUE);
            dangerNum[pos] = 0;
        }
        while (hi != 0) {
            final int pos = 64 + Long.numberOfTrailingZeros(hi);
            hi &= hi - 1;
            put(SQUARE_BASE[pos] + channel, dangerNum[pos] * DANGER_VALUE);
            dangerNum[pos] = 0;
        }
    }

    /** putDanger() の作業領域 (マスごとの効いているコマの数。使い終わったら 0 に戻す) */
    private final int[] dangerNum = new int[B_MAX * B_MAX];

    /** 値を入れて、入れた位置を覚えておく (次の updateTable() で 0 に戻すため)
     * @param index result の位置
     * @param value 値
     */
    private void put(int index, float value) {
        result[index] = value;
        written[writtenNum++] = index;
    }

    /** 前回 0 以外を入れた所を 0 に戻す (持ちコマのチャネルは updateTable() で値が変わったときだけ書き直す) */
    private void clearWritten() {
        for (int i = 0; i < writtenNum; i++) {
            result[written[i]] = 0f;
        }
        writtenNum = 0;
    }
    /** レイヤ―をテーブルにもどす
     * @return 局面テーブル (必ず先手番)
     */
    public Table get3DToTable() {
        //
        Table table = new Table(null, 0);
        this.restoreBoard(table); // 盤面
        this.restoreTegoma(table); // 持ち駒
        //
        return table;
    }

    /** テーブル取得／盤面の処理
     * @param table 設定先の局面テーブル
     */
    private void restoreBoard(Table table) {
        table.endForCSAProtocol();
        //
        // 局面上の確認処理
        for (int x = 0; x < TableDefine.B_MAX ; x++) {
            for (int y = 0; y < TableDefine.B_MAX ; y++) {
                table.setKoma(TableDefine.pNull,x + y*B_MAX); // 空入力
                //
                // 先手と後手のコマのチャネルから 1 が入っているものを探す
                for (int side = 0; side <= 1; side++) {
                    for (int index = 0; index < KOMA_TYPE_NUM; index++) {
                        if (get(x, y, KOMA_CHANNEL + side * KOMA_TYPE_NUM + index) != 1.0f) {
                            continue; // 空入力
                        }
                        byte koma = Table.addSideKoma(INDEX_TO_KOMA[index], side);
                        table.setKoma(koma, x + y*B_MAX);
                    }
                }
            }
        }
        // 手番の設定 (必ず先手)
        table.setSide(0);
    }

    /**
     * テーブル取得／持ち駒の処理
     * @param table 設定先の局面テーブル
     */
    private void restoreTegoma(Table table) {
        //
        for (int side = 0 ; side <= 1 ; side++) {
            for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
                // どのマスにも同じ値が入っているので (0, 0) を見る
                final float value = get(0, 0, getTegomaChannel(koma, side));
                final int sum = Math.round(value * TEGOMA_MAX[koma - TableDefine.pP]);
                table.setTegoma(koma, side, sum);
            }
        }
    }

    /** デバッグ用
     * @return チャネルごとの値を盤面の形に並べた文字列
     */
    @NotNull
    @Override
    public String toString() {
        StringBuilder buff = new StringBuilder();
        for (int channel = 0; channel < InputGen.MAX_CHANNEL ; channel++) {
            buff.append("Channel=").append(channel).append("\n");
            for (int y = 0 ; y < TableDefine.B_MAX ; y++) {
                for (int x = 0 ; x < TableDefine.B_MAX ; x++) {
                    buff.append(String.format(
                            Locale.JAPANESE,
                            "%2.1f",
                            this.get(x, y, channel)));
                }
                buff.append("\n");
            }
        }
        return buff.toString();
    }
}
