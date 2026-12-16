package com.github.tand0.shogio.util;


import org.jetbrains.annotations.NotNull;

/** 局面をハフマンで圧縮したkeyを作る。
 * <p>
 * 速くするための工夫 (key の値は高速化の前と同じ。TableKeyTest で確かめている):
 * <ul>
 * <li>ビットを 1 つずつ読み書きするループをやめ、何ビットでも 1 回 (long をまたぐときは 2 回) のシフトで読み書きする</li>
 * <li>駒の種類ごとの switch や if の連鎖をやめ、駒の種類を添字にした表 (符号・長さ・ビット位置) を引く</li>
 * <li>key → 局面では、先の数ビットをまとめて読み、表を 1 回引くだけで駒の種類と符号の長さが分かる</li>
 * <li>駒の枚数は配列で数え、「全部そろったか」は合計の 40 枚と比べるだけにする</li>
 * <li>小さなメソッドは static にして、JIT がインライン展開しやすくする</li>
 * </ul>
 */
public class TableKey implements Comparable<TableKey> {
    /** 主キー値 */
    protected final long[] key = new long[4];

    /** key の長さ (ビット) */
    private static final int KEY_BITS = 256;

    /** 主キー値の取得
     * @return 主キー
     */
    public long[] getKey() {
        return key;
    }

    /** 16 進数の文字 */
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** 主キー値を文字列にする
     * @return 16進数 64 文字の主キー値
     */
    @Override
    public @NotNull String toString() {
        final char[] c = new char[64];
        for (int i = 0; i < 4; i++) {
            final long x = key[i];
            final int base = i << 4;
            for (int j = 0; j < 16; j++) {
                c[base + j] = HEX[(int) (x >>> (60 - (j << 2))) & 0xF];
            }
        }
        return new String(c);
    }

    /** 先手後手どちらが持っているかのチェックビット位置
     * 後手の場合1、先手なら0になる (添字は駒の種類。TableDefine.pB = 6、TableDefine.pR = 7)
     */
    public static final int[] SENTE_BIT_POS = {
            0,             // 空
            0,             // 歩
            18,            // 香
            18 + 4,        // 桂
            18 +(4*2),     // 銀
            18 +(4*3) + 4, // 金
            18 +(4*3),     // 角
            18 +(4*3) + 2, // 飛
    };

    /** 成りかどうかのチェックビット位置
     * 手のコマか、成りの場合は1、成らずなら0になる
     */
    public static final int NARI_BIT_BASE = 18 + (4*4) + 4;

    /** 手番 (1) + 王手 (1) + 王の位置 (13) の後ろから、後手ビットが始まる */
    private static final int SIDE_BIT_START = 1 + 7 + 7;

    /** 後手ビットの位置 (添字は駒の種類。この位置に、その種類の何枚目かを足す) */
    private static final int[] ENEMY_BIT = new int[8];

    /** 成りビットの位置 (添字は駒の種類。この位置に、その種類の何枚目かを足す) */
    private static final int[] NARI_BIT = new int[8];

    /** 盤上の駒の符号 (先頭の 1 は「駒あり」。添字は駒の種類。0 は空きの「0」) */
    private static final long[] BOARD_CODE = {
            0b0,       // 空
            0b10,      // 歩
            0b1100,    // 香
            0b1101,    // 桂
            0b1110,    // 銀
            0b11110,   // 金
            0b111111,  // 角
            0b111110,  // 飛
    };

    /** 盤上の駒の符号の長さ (添字は駒の種類) */
    private static final int[] BOARD_LEN = {1, 2, 4, 4, 4, 5, 6, 6};

    /** 持ち駒の符号 (添字は駒の種類) */
    private static final long[] HAND_CODE = {
            0,         // 使わない
            0b0,       // 歩
            0b100,     // 香
            0b101,     // 桂
            0b110,     // 銀
            0b1110,    // 金
            0b11111,   // 角
            0b11110,   // 飛
    };

    /** 持ち駒の符号の長さ (添字は駒の種類) */
    private static final int[] HAND_LEN = {0, 1, 3, 3, 3, 4, 5, 5};

    /** 持ち駒を書く順番 (歩 香 桂 銀 金 飛 角) */
    private static final byte[] HAND_ORDER = {
            TableDefine.pP, TableDefine.pL, TableDefine.pN, TableDefine.pS,
            TableDefine.pG, TableDefine.pR, TableDefine.pB,
    };

    /** 駒の種類ごとの枚数 (添字は駒の種類。0 は空き) */
    private static final int[] MAX_COUNT = {0, 18, 4, 4, 4, 4, 2, 2, 2};

    /** 玉も含めた駒の合計の枚数 */
    private static final int ALL_COUNT = 40;

    /** 盤上の駒を読むときに、先読みするビット数 */
    private static final int BOARD_PEEK = 6;

    /** 持ち駒を読むときに、先読みするビット数 */
    private static final int HAND_PEEK = 5;

    /** 盤上の駒の読み出し表 (先の 6 ビット → 駒の種類 &lt;&lt; 8 | 符号の長さ) */
    private static final int[] BOARD_DECODE = new int[1 << BOARD_PEEK];

    /** 持ち駒の読み出し表 (先の 5 ビット → 駒の種類 &lt;&lt; 8 | 符号の長さ) */
    private static final int[] HAND_DECODE = new int[1 << HAND_PEEK];

    static {
        for (int k = 1; k < 8; k++) {
            ENEMY_BIT[k] = SIDE_BIT_START + SENTE_BIT_POS[k];
            NARI_BIT[k] = ENEMY_BIT[k] + NARI_BIT_BASE;
        }
        // 符号から表を作る (先頭が符号と一致する値は、すべてその駒)
        for (int k = 0; k < 8; k++) {
            fillDecode(BOARD_DECODE, BOARD_PEEK, BOARD_CODE[k], BOARD_LEN[k], k);
        }
        for (int k = 1; k < 8; k++) {
            fillDecode(HAND_DECODE, HAND_PEEK, HAND_CODE[k], HAND_LEN[k], k);
        }
    }

    /** 読み出し表を埋める
     * @param table 表
     * @param peek 先読みするビット数
     * @param code 符号
     * @param len 符号の長さ
     * @param koma 駒の種類
     */
    private static void fillDecode(int[] table, int peek, long code, int len, int koma) {
        final int rest = peek - len;
        final int start = (int) code << rest;
        for (int i = 0; i < (1 << rest); i++) {
            table[start + i] = (koma << 8) | len;
        }
    }

    /** 局面上の処理
     * 駒 数 Huffman   持成 必要
     * 先  1 ------ -  - -  1 mySide (0=先手,1=後手)
     * 王  2 ------ -  - - 13 pK
     * 空 41 0XXXXX 1  - - 41 pNull
     * 歩 18 10XXXX 2  1 1 72 pP
     * 香  4 1100XX 3  1 1 24 pL
     * 桂  4 1101XX 3  1 1 24 pN
     * 銀  4 1110XX 4  1 1 24 pS
     * 金  4 11110x 5  1 - 20 pG
     * 飛  2 111110 6  1 1 16 pR
     * 角  2 111111 6  1 1 16 pB
     * 合計 251
     * <p>
     * 盤は 1 筋目の上から順に読み、駒が 40 枚そろったら、そこから先の空きは書かない。
     * key は 0 から始まるので、0 のビットは書かずに位置だけ進める
     * @param table 局面テーブル (null の場合は初期局面)
     * @throws UnsupportedOperationException コマの数が上限を超えている場合
     */
    public TableKey(Table table) {
        if (table == null) { // null を渡されたら初期局面にする
            table = new Table(null, 0);
        }
        final int[] count = new int[9]; // 駒の種類ごとの枚数
        int all = 0;                     // 玉も含めた枚数
        //
        // 手番 (1 ビット)
        orBits(key, 0, 1, table.getSide());
        // 王手 (1 ビット、いつも 0。table.isMyOute() は重いので消した)
        // 王の位置 (13 ビット)
        orBits(key, 2, 13, (table.getMyOu(0) * 82L) + table.getMyOu(1));
        // 後手ビットと成りビット (書くのは駒ごと)
        int pos = 2 + 13 + NARI_BIT_BASE + (NARI_BIT_BASE - 4);
        //
        // 盤上の駒 (駒のあるマスだけを、局面のビットボードから順に取り出す)
        // 空きの符号は「0」の 1 ビットなので、空きのマスの数だけ位置を進めれば良い
        long lo = table.occupiedLo(); // 0～63 のマス
        long hi = table.occupiedHi(); // 64～80 のマス
        int next = 0;                 // まだ数えていない最初のマス
        while ((all < ALL_COUNT) && ((lo | hi) != 0)) {
            final int sq;
            if (lo != 0) {
                sq = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;
            } else {
                sq = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            pos += sq - next; // 間の空きのマス
            next = sq + 1;
            final byte koma = table.getKoma(sq);
            final int komaOnly = Table.getKomaOnly(koma);
            if (komaOnly == TableDefine.pK) {
                all = countUp(count, komaOnly, all); // 玉の位置は先に書いてある
                continue;
            }
            orBits(key, pos, BOARD_LEN[komaOnly], BOARD_CODE[komaOnly]);
            pos += BOARD_LEN[komaOnly];
            final int sum = count[komaOnly];
            if (Table.isSideKoma(koma) != 0) {
                setBit(ENEMY_BIT[komaOnly] + sum);
            }
            // 金は成れないので、成りビットは無い
            if ((komaOnly != TableDefine.pG) && Table.isNariKoma(koma)) {
                setBit(NARI_BIT[komaOnly] + sum);
            }
            all = countUp(count, komaOnly, all);
        }
        if (all < ALL_COUNT) {
            // 持ち駒があるときは、盤の最後のマスまでの空きも書く
            pos += TableDefine.B_MAX * TableDefine.B_MAX - next;
        }
        //
        // 持ち駒 (先手、後手の順。種類は 歩 香 桂 銀 金 飛 角 の順)
        for (int side = 0; (side < 2) && (all < ALL_COUNT); side++) {
            for (final byte komaOnly : HAND_ORDER) {
                final int num = table.getTegoma(komaOnly, side);
                for (int i = 0; i < num; i++) {
                    orBits(key, pos, HAND_LEN[komaOnly], HAND_CODE[komaOnly]);
                    pos += HAND_LEN[komaOnly];
                    if (side != 0) {
                        setBit(ENEMY_BIT[komaOnly] + count[komaOnly]);
                    }
                    all = countUp(count, komaOnly, all);
                }
            }
        }
    }

    /** 駒を 1 枚数える
     * @param count 駒の種類ごとの枚数
     * @param komaOnly 駒の種類
     * @param all 玉も含めた枚数
     * @return 数えた後の、玉も含めた枚数
     * @throws UnsupportedOperationException その種類の枚数が上限を超えた場合
     */
    private static int countUp(int[] count, int komaOnly, int all) {
        if (MAX_COUNT[komaOnly] < ++count[komaOnly]) {
            throw new UnsupportedOperationException("NG koma=" + komaOnly + " count=" + count[komaOnly]);
        }
        return all + 1;
    }

    /** コンストラクタ
     * @param key 主キー値 (key1～key4)
     */
    public TableKey(long[] key) {
        this.key[0] = key[0];
        this.key[1] = key[1];
        this.key[2] = key[2];
        this.key[3] = key[3];
    }


    /** 主キー値を先頭から比較する (符号付きの long として比べる)
     * @param target 比較対象
     * @return 小さい場合は負、同じ場合は 0、大きい場合は正
     */
    @Override
    public int compareTo(TableKey target) {
        final long[] a = this.key;
        final long[] b = target.key;
        if (a[0] != b[0]) {
            return Long.compare(a[0], b[0]);
        }
        if (a[1] != b[1]) {
            return Long.compare(a[1], b[1]);
        }
        if (a[2] != b[2]) {
            return Long.compare(a[2], b[2]);
        }
        return Long.compare(a[3], b[3]);
    }

    /** 主キー値が同じか？
     * @param o 比較対象
     * @return true:同じ、 false:同じでない
     */
    @Override
    public boolean equals(Object o) {
        if (o instanceof TableKey target) {
            final long[] a = this.key;
            final long[] b = target.key;
            return (a[0] == b[0]) && (a[1] == b[1]) && (a[2] == b[2]) && (a[3] == b[3]);
        }
        return false;
    }

    /** ハッシュコード (Arrays.hashCode(key) と同じ値)
     * @return ハッシュコード
     */
    @Override
    public int hashCode() {
        int h = 31 + Long.hashCode(key[0]);
        h = (31 * h) + Long.hashCode(key[1]);
        h = (31 * h) + Long.hashCode(key[2]);
        return (31 * h) + Long.hashCode(key[3]);
    }

    /**
     * key値から局面を作る
     * @return 局面テーブル
     * @throws UnsupportedOperationException コマの数が上限を超えている場合
     */
    public Table createTable() {
        final Table table = Table.createNullTable();
        final int[] count = new int[9]; // 駒の種類ごとの枚数
        int all = 0;                     // 玉も含めた枚数
        //
        // 手番を設定する
        table.setSide((int) getBits(key, 0, 1));
        //
        // 王の位置 (王手フラグは飛ばす)
        final long sum = getBits(key, 2, 13);
        final int ou1 = (int) (sum % (9*9 + 1));
        final int ou0 = (int) (sum / (9*9 + 1));
        table.setKoma(TableDefine.pK, ou0);
        table.setKoma(TableDefine.pk, ou1);
        // 後手ビットと成りビットを飛ばす
        int pos = 2 + 13 + NARI_BIT_BASE + (NARI_BIT_BASE - 4);
        //
        // 盤上の駒
        final int squares = TableDefine.B_MAX * TableDefine.B_MAX;
        int sq = 0;
        while ((sq < squares) && (all < ALL_COUNT)) {
            if ((sq == ou0) || (sq == ou1)) {
                all = countUp(count, TableDefine.pK, all); // すでにコマが置かれている
                sq++;
                continue;
            }
            final long bits = peekBits(key, pos, 64);
            if (bits >= 0) {
                // 先頭が 0 = 空き。続く 0 の数だけ、まとめて空きのマスを飛ばす
                // (玉のマスはビットを使わないので、次の玉のマスの手前で止める)
                final int nextOu = Math.min((sq < ou0) ? ou0 : squares, (sq < ou1) ? ou1 : squares);
                final int skip = Math.min(Long.numberOfLeadingZeros(bits), nextOu - sq);
                sq += skip;
                pos += skip;
                continue;
            }
            final int decode = BOARD_DECODE[(int) (bits >>> (64 - BOARD_PEEK))];
            final int komaOnly = decode >>> 8;
            pos += decode & 0xFF;
            final int n = count[komaOnly];
            final int side = (int) getBit(ENEMY_BIT[komaOnly] + n);
            // 金は成れない
            final int nari = (komaOnly == TableDefine.pG) ? 0 : (int) getBit(NARI_BIT[komaOnly] + n);
            all = countUp(count, komaOnly, all);
            final byte koma = Table.addSideKoma(Table.addNariKoma((byte) komaOnly, nari), side);
            table.setKoma(koma, sq);
            sq++;
        }
        //
        // 持ち駒
        final int[][] tegoma = new int[2][8];
        while (all < ALL_COUNT) {
            final int decode = HAND_DECODE[(int) peekBits(key, pos, HAND_PEEK)];
            final int komaOnly = decode >>> 8;
            pos += decode & 0xFF;
            final int side = (int) getBit(ENEMY_BIT[komaOnly] + count[komaOnly]);
            all = countUp(count, komaOnly, all);
            tegoma[side][komaOnly]++;
        }
        for (int side = 0; side < 2; side++) {
            for (int k = TableDefine.pP; k <= TableDefine.pR; k++) {
                if (tegoma[side][k] != 0) {
                    table.setTegoma((byte) k, side, tegoma[side][k]);
                }
            }
        }
        return table;
    }

    /** 手番を取得する。
     * @return 手番 (0:先手, 1:後手)
     */
    public int getSide() {
        // 先頭ビットに手番情報が入っているので取れる
        return (int) (key[0] >>> 63);
    }

    /** 長さ len のビットだけが 1 のマスク
     * @param len 長さ (1～64)
     * @return マスク
     */
    private static long lowMask(int len) {
        return (-1L) >>> (64 - len);
    }

    /** ビット位置の範囲を確かめる
     * @param pos ビット位置
     * @param len 長さ
     * @throws UnsupportedOperationException 256 ビットを超える場合
     */
    private static void checkRange(int pos, int len) {
        if ((pos < 0) || (KEY_BITS < pos + len)) {
            throw new UnsupportedOperationException("bit position over pos=" + pos + " len=" + len);
        }
    }

    /** key に len ビットを OR で書く (書く場所が 0 のときだけ使える。先頭のビットが上位)
     * @param key 主キー値
     * @param pos ビット位置
     * @param len 長さ (1～64)
     * @param data データ (下位 len ビットを使う)
     */
    private static void orBits(long[] key, int pos, int len, long data) {
        checkRange(pos, len);
        final long v = data & lowMask(len);
        final int idx = pos >>> 6;
        final int end = (pos & 63) + len; // key[idx] の先頭から数えた終わりの位置
        if (end <= 64) {
            key[idx] |= v << (64 - end);
        } else {
            final int rest = end - 64; // 次の long に入るビット数
            key[idx] |= v >>> rest;
            key[idx + 1] |= v << (64 - rest);
        }
    }

    /** key から len ビットを読む (先頭のビットが上位)
     * @param key 主キー値
     * @param pos ビット位置
     * @param len 長さ (1～64)
     * @return ビット情報
     */
    private static long getBits(long[] key, int pos, int len) {
        checkRange(pos, len);
        final int idx = pos >>> 6;
        final int end = (pos & 63) + len;
        if (end <= 64) {
            return (key[idx] >>> (64 - end)) & lowMask(len);
        }
        final int rest = end - 64;
        return ((key[idx] << rest) | (key[idx + 1] >>> (64 - rest))) & lowMask(len);
    }

    /** key から len ビットを先読みする (256 ビットを超えたところは 0 として読む)
     * @param key 主キー値
     * @param pos ビット位置
     * @param len 長さ (1～64)
     * @return ビット情報
     */
    private static long peekBits(long[] key, int pos, int len) {
        final int over = pos + len - KEY_BITS;
        if (0 < over) {
            return (over < len) ? (getBits(key, pos, len - over) << over) : 0;
        }
        return getBits(key, pos, len);
    }
    /** ビット設定に1を立てる
     * @param len ビット位置
     * @throws UnsupportedOperationException ビット位置が 256 以上の場合
     */
    protected void setBit(int len) {
        if (KEY_BITS <= len) {
            throw new UnsupportedOperationException("setData Exception(1)!");
        }
        key[len >>> 6] |= (1L << (63 - (len & 63)));
    }
    /**
     * ビット情報を得る
     * @param len ビット位置
     * @return ビット (0 または 1)
     * @throws UnsupportedOperationException ビット位置が 256 以上の場合
     */
    protected long getBit(int len) {
        if (KEY_BITS <= len) {
            throw new UnsupportedOperationException("setData Exception(1)!");
        }
        return (key[len >>> 6] >>> (63 - (len & 63))) & 1L;
    }

}
