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
 *   <li>42面目は自分 (先手) の玉、43面目は相手 (後手) の玉への王手。
 *       全てのマスに 王手をかけているコマの数 × 0.5 (0:王手なし、0.5:王手、1:両王手)。
 *       さらに、その玉の手番のコマのうち、動くと玉が取られるコマ (ピンされたコマ) のマスに 0.25 を足す</li>
 *   <li>44面目は自分 (先手) の効き、45面目は相手 (後手) の効き (効いているコマの数 × 0.1)</li>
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

    /** 王手のチャネルの位置 (先手の玉は CHECK_CHANNEL、後手の玉は CHECK_CHANNEL + 1) */
    public static final int CHECK_CHANNEL = TEGOMA_CHANNEL + TEGOMA_TYPE_NUM * 2;

    /** 利きコマチャネルの位置 (先手は DANGER_CHANNEL、後手は DANGER_CHANNEL + 1) */
    public static final int DANGER_CHANNEL = CHECK_CHANNEL + 2;

    /** 全チャネル数 */
    public static final int MAX_CHANNEL = DANGER_CHANNEL + 2;

    /** 1局面分のインプットの大きさ */
    public static final int INPUT_SIZE = TableDefine.B_MAX * TableDefine.B_MAX * MAX_CHANNEL;

    /** 効き 1 つ分の値 */
    private static final float DANGER_VALUE = 0.1f;

    /** 王手をかけているコマ 1 つ分の値 */
    private static final float CHECK_VALUE = 0.5f;

    /** ピンされたコマのマスに足す値 (王手の数と混ざらないように CHECK_VALUE の半分) */
    private static final float PIN_VALUE = 0.25f;

    /** 持ちコマの最大枚数 (添字は歩=0 ～ 飛=6) */
    private static final int[] TEGOMA_MAX = {18, 4, 4, 4, 4, 2, 2};

    /** 詰めた入力 (pack()) の大きさ (バイト)。駒の番号 81、持ち駒の枚数 14、王手の数 2、利きの数 81 × 2 */
    public static final int PACKED_BYTES = B_MAX * B_MAX + TEGOMA_TYPE_NUM * 2 + 2 + B_MAX * B_MAX * 2;

    /** 詰めた入力で、ピンされたコマの番号に足す値 (コマの番号は 28 までなので重ならない) */
    public static final int PACKED_PIN = 32;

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

    /** 持ちコマと王手のチャネルに今入っている値 (添字は チャネル - TEGOMA_CHANNEL。値が変わったチャネルだけを書き直す) */
    private final float[] tegomaValue = new float[DANGER_CHANNEL - TEGOMA_CHANNEL];

    /** ピンされたコマの盤面の位置 (玉 1 つに 8 方向まで) */
    private final int[] pinPos = new int[8 * 2];

    /** pinPos のコマのチャネル (CHECK_CHANNEL か CHECK_CHANNEL + 1) */
    private final int[] pinChannel = new int[8 * 2];

    /** pinPos に入っている数 */
    private int pinNum = 0;

    /** result に PIN_VALUE を足した数 (次の updateTable() で戻す) */
    private int pinWritten = 0;

    /** result に PIN_VALUE を足した位置 */
    private final int[] pinIndex = new int[8 * 2];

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
        clearEffect(table);
        //
        // コマがあるマス (AllBitboard を作らずに局面テーブルから直接求める)
        final long occLo = table.occupiedLo();
        final long occHi = table.occupiedHi();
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
            addEffect(koma, pos);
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
                fill(channel, value);
            }
        }
        //
        // 王手とピン
        pinNum = 0;
        fill(CHECK_CHANNEL, countCheck(table, 0) * CHECK_VALUE);
        fill(CHECK_CHANNEL + 1, countCheck(table, 1) * CHECK_VALUE);
        for (int i = 0; i < pinNum; i++) {
            final int index = SQUARE_BASE[pinPos[i]] + pinChannel[i];
            result[index] += PIN_VALUE;
            pinIndex[i] = index;
        }
        pinWritten = pinNum;
    }

    /** 全てのマスに同じ値を入れる (前の局面と同じ値なら何もしない)
     * @param channel チャネルの位置 (持ちコマか王手)
     * @param value 値
     */
    private void fill(int channel, float value) {
        if (tegomaValue[channel - TEGOMA_CHANNEL] == value) {
            return;  // 前と同じ値が入っている
        }
        tegomaValue[channel - TEGOMA_CHANNEL] = value;
        for (int i = channel; i < INPUT_SIZE; i += MAX_CHANNEL) {
            result[i] = value;
        }
    }

    /**
     * 玉に王手をかけているコマを数え、ピンされたコマを pinPos に足す。
     * 効きの数のチャネルは玉を通過させて数えているので使わず、玉から 8 方向と桂馬の位置だけを調べる
     * @param table 局面テーブル
     * @param side 玉の手番 (0:先手, 1:後手)
     * @return 王手をかけているコマの数 (玉が無い場合は 0)
     */
    private int countCheck(Table table, int side) {
        final int king = table.getMyOu(side);
        if ((king < 0) || (B_MAX * B_MAX <= king)) {
            return 0;
        }
        final int enemy = 1 - side;
        int count = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx == 0) && (dy == 0)) {
                    continue;
                }
                final int first = AllBitboard.firstOccupied(table, king, dx, dy);
                if (first < 0) {
                    continue;
                }
                final byte koma = table.getKoma(first);
                if (Table.isSideKoma(koma) == enemy) {
                    if (AllBitboard.mayAttack(koma, enemy, first, king)) {
                        count++;
                    }
                    continue;
                }
                // 自分のコマの向こうに、玉まで走れる相手のコマがあればピン
                final int second = AllBitboard.firstOccupied(table, first, dx, dy);
                if (second < 0) {
                    continue;
                }
                final byte slider = table.getKoma(second);
                if ((Table.isSideKoma(slider) == enemy) && AllBitboard.mayAttack(slider, enemy, second, king)) {
                    pinPos[pinNum] = first;
                    pinChannel[pinNum++] = CHECK_CHANNEL + side;
                }
            }
        }
        // 桂馬 (先手の玉には上から、後手の玉には下から)
        final int x = king % B_MAX;
        final int y = king / B_MAX + ((side == 0) ? -2 : 2);
        if ((0 <= y) && (y < B_MAX)) {
            final byte knight = Table.addSideKoma(TableDefine.pN, enemy);
            if ((0 < x) && (table.getKoma(x - 1 + y * B_MAX) == knight)) {
                count++;
            }
            if ((x < B_MAX - 1) && (table.getKoma(x + 1 + y * B_MAX) == knight)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 学習データに書く、詰めた入力を作る。updateTable() の入力と同じ内容を、float を作らずに直接詰める
     * (getInput() の中身は変わらない)。マスの順は x × 9 + y
     * <ul>
     * <li>駒の番号 (81 個): 0 は駒なし、それ以外は駒のチャネル + 1。ピンされた駒は、さらに PACKED_PIN を足す</li>
     * <li>持ち駒の枚数 (14 個): 持ち駒のチャネルの順 (最大枚数で割る前の枚数)</li>
     * <li>王手をかけている駒の数 (2 個): 先手の玉、後手の玉の順 (0.5 を掛ける前の数)</li>
     * <li>利きの数 (81 × 2 個): マスごとに先手、後手の順 (0.1 を掛ける前の数)</li>
     * </ul>
     * @param paramTable 局面テーブル
     * @param out 書き込む先 (先頭から PACKED_BYTES 個を使う。前の中身は消す)
     */
    public synchronized void pack(Table paramTable, byte[] out) {
        Arrays.fill(out, 0, PACKED_BYTES, (byte) 0);
        final Table table = normalize(paramTable, workVertical, workHorizontal);
        clearEffect(table);
        //
        long lo = table.occupiedLo();
        long hi = table.occupiedHi();
        while ((lo | hi) != 0) {
            final int pos;
            if (lo != 0) {
                pos = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;  // 最下位ビットを落とす
            } else {
                pos = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            final byte koma = table.getKoma(pos);
            final int channel = getKomaChannel(koma);
            if (channel < 0) {
                continue;
            }
            out[SQUARE_BASE[pos] / MAX_CHANNEL] = (byte) (channel - KOMA_CHANNEL + 1);
            addEffect(koma, pos);
        }
        //
        final int hand = B_MAX * B_MAX;
        for (int side = 0; side <= 1; side++) {
            for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
                out[hand + getTegomaChannel(koma, side) - TEGOMA_CHANNEL] = (byte) table.getTegoma(koma, side);
            }
            // 効いているコマの数は、桁ごとに立っているビットのマスに足す
            final int danger = hand + TEGOMA_TYPE_NUM * 2 + 2 + side;
            for (int k = 0; k < COUNT_BITS; k++) {
                packCount(out, danger, countLo[side * COUNT_BITS + k], 0, 1 << k);
                packCount(out, danger, countHi[side * COUNT_BITS + k], 64, 1 << k);
            }
        }
        //
        pinNum = 0;
        out[hand + TEGOMA_TYPE_NUM * 2] = (byte) countCheck(table, 0);
        out[hand + TEGOMA_TYPE_NUM * 2 + 1] = (byte) countCheck(table, 1);
        for (int i = 0; i < pinNum; i++) {
            out[SQUARE_BASE[pinPos[i]] / MAX_CHANNEL] += PACKED_PIN;
        }
    }

    /** 立っているビットのマスの、効いているコマの数に足す
     * @param out 詰めた入力
     * @param danger この手番の、先頭のマスの位置
     * @param bits 足すマス
     * @param first bits の最下位ビットのマスの、盤面の位置
     * @param add 足す数
     */
    private static void packCount(byte[] out, int danger, long bits, int first, int add) {
        for (long b = bits; b != 0; b &= b - 1) {
            out[danger + SQUARE_BASE[first + Long.numberOfTrailingZeros(b)] / MAX_CHANNEL * 2] += (byte) add;
        }
    }

    /** 効いているコマの数を 0 にし、コマが無いマスを調べる (addEffect() の前に呼ぶ)
     * @param table 局面テーブル
     */
    private void clearEffect(Table table) {
        space[0] = ~table.occupiedLo();
        space[1] = ~table.occupiedHi() & 0x1FFFFL;  // 81ビット枠より先をクリアする
        AllBitboard.setBit(space, table.getMyOu(0));  // 玉は効きを通過させる
        AllBitboard.setBit(space, table.getMyOu(1));  // 玉は効きを通過させる
        //
        // 効いているコマの数 (手番ごと、ビットごとの桁) を 0 にする
        Arrays.fill(countLo, 0L);
        Arrays.fill(countHi, 0L);
    }

    /** コマ 1 つの効きを、効いているコマの数に加える
     * @param koma コマ
     * @param pos 盤面の位置
     */
    private void addEffect(byte koma, int pos) {
        final int side = Table.isSideKoma(koma);
        AllBitboard.createKomaBitboardEffect(effect, space, side, koma, pos);
        // 効きのあるマスの数を、マスごとではなく 81 マスまとめて 1 を足す (ビットごとの足し算)
        final int base = side * COUNT_BITS;
        addCount(countLo, base, effect[0]);
        addCount(countHi, base, effect[1] & 0x1FFFFL);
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
        // ピンの分を足したマスを、王手の値だけに戻す
        for (int i = 0; i < pinWritten; i++) {
            result[pinIndex[i]] = tegomaValue[pinIndex[i] % MAX_CHANNEL - TEGOMA_CHANNEL];
        }
        pinWritten = 0;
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
