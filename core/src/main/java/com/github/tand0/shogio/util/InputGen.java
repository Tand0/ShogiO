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

    /** 効いているコマの数 [手番][盤面の位置] */
    private final int[][] effectCount = new int[2][B_MAX * B_MAX];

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
     * @param key 元となるテーブルキー
     * @return InputGen が生成するテーブルキー
     */
    public TableKey createInputGenKey(TableKey key) {
        Table table = key.createTable();
        this.updateTable(table);
        table = this.get3DToTable();
        return new TableKey(table);
    }

    /** resultに値を設定する
     * @param x 盤面の x 位置
     * @param y 盤面の y 位置
     * @param channel チャネルの位置
     * @param value 値
     */
    public void set(int x, int y, int channel, float value) {
        result[((x * TableDefine.B_MAX) + y) * MAX_CHANNEL + channel] = value;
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
        // 全てをゼロクリアする
        Arrays.fill(result, 0f);
        //
        // 元のテーブルが後手番の場合、上下反転して先手番に替える
        // (作業テーブルを使い回すので、局面テーブルは新しく作らない)
        final Table fv =(0 == paramTable.getSide()) ?
                paramTable : paramTable.flippingVertical(workVertical);
        //
        // 左右反転しても評価値は同じだが、より小さい方を選ぶ
        final Table fh = fv.flippingHorizontal(workHorizontal);
        final Table table = (fv.compareTo(fh) <= 0) ? fv : fh;
        //
        // コマがあるマス (AllBitboard を作らずに局面テーブルから直接求める)
        final long occLo = table.occupiedLo();
        final long occHi = table.occupiedHi();
        space[0] = ~occLo;
        space[1] = ~occHi & 0x1FFFFL;  // 81ビット枠より先をクリアする
        AllBitboard.setBit(space, table.getMyOu(0));  // 玉は効きを通過させる
        AllBitboard.setBit(space, table.getMyOu(1));  // 玉は効きを通過させる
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
            int y = pos / B_MAX;
            int x = pos % B_MAX;
            //
            // 局面上のコマの取得
            byte koma = table.getKoma(pos);
            //
            // コマの種類と手番ごとのチャネルに 1 を入れる (空白は無視する)
            final int channel = getKomaChannel(koma);
            if (channel < 0) {
                continue;
            }
            set(x, y, channel, 1.0f);
            //
            // ここから利きの指定 (効いているコマの数を数える)
            final int side = Table.isSideKoma(koma);
            AllBitboard.createKomaBitboardEffect(effect, space, side, koma, pos);
            final int[] count = effectCount[side];
            long effectLo = effect[0];
            long effectHi = effect[1] & 0x1FFFFL;
            while ((effectLo | effectHi) != 0) {
                if (effectLo != 0) {
                    count[Long.numberOfTrailingZeros(effectLo)]++;
                    effectLo &= effectLo - 1;
                } else {
                    count[64 + Long.numberOfTrailingZeros(effectHi)]++;
                    effectHi &= effectHi - 1;
                }
            }
        }
        // 利きの場所に 効いているコマの数 × DANGER_VALUE を設定する
        for (int side = 0 ; side <= 1 ; side++) {
            final int[] count = effectCount[side];
            for (int pos = 0; pos < B_MAX * B_MAX; pos++) {
                if (count[pos] != 0) {
                    set(pos % B_MAX, pos / B_MAX, DANGER_CHANNEL + side, count[pos] * DANGER_VALUE);
                    count[pos] = 0;  // 次回のためにクリアする
                }
            }
        }
        //
        // 持ちコマ (全てのマスに 持っている枚数 / 最大枚数 を入れる)
        for (int side = 0 ; side <= 1 ; side++) {
            for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
                final int sum = table.getTegoma(koma, side);
                if (sum == 0) {
                    continue;  // 0 のときはゼロクリア済み
                }
                final float value = (float) sum / TEGOMA_MAX[koma - TableDefine.pP];
                final int channel = getTegomaChannel(koma, side);
                for (int i = channel; i < INPUT_SIZE; i += MAX_CHANNEL) {
                    result[i] = value;
                }
            }
        }
    }
    /** レイヤ―をテーブルにもどす
     * @return 局面テーブル (必ず先手番)
     */
    public Table get3DToTable() {
        //
        Table table = new Table(null, 0);
        this.changeTable1(table); // 盤面
        this.changeTable2(table); // 持ち駒
        //
        return table;
    }

    /** テーブル取得／盤面の処理
     * @param table 設定先の局面テーブル
     */
    private void changeTable1(Table table) {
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
    private void changeTable2(Table table) {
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
