package com.github.tand0.shogio.util;

import static com.github.tand0.shogio.util.TableDefine.B_MAX;
import org.jetbrains.annotations.NotNull;

/** 全てのビットテーブル */
public class AllBitboard {

    /** コマ用のビットボード */
    private final static long[][][] komaBitboard = new long[32][][];

    /** 横移動時の端消し用のbitboard */
    private final static long[][] edgeBitboard = new long[9][2];

    /** 盤面のマス数 */
    private static final int SQ = B_MAX * B_MAX;

    /** 盤面の位置から筋 (pos % B_MAX) への変換表 */
    private static final int[] FILE_OF = new int[B_MAX * B_MAX];

    /** 81bit 目より上 (盤外) を消すマスク */
    private static final long HI_MASK = 0x1FFFFL;

    /** 1マス移動(と桂馬)の効きの表 下位64bit。添字は ((koma * 2 + side) * SQ + pos) */
    private static final long[] STEP_LO = new long[32 * 2 * SQ];

    /** 1マス移動(と桂馬)の効きの表 上位17bit。添字は STEP_LO と同じ */
    private static final long[] STEP_HI = new long[32 * 2 * SQ];

    /** 走りの方向のビットマスク。添字は (koma * 2 + side)、ビットは方向 */
    private static final int[] SLIDE_DIRS = new int[32 * 2];

    /** 走りの方向 x (上, 下, 右, 左, 右上, 右下, 左上, 左下) */
    private static final int[] DIR_X = {0, 0, +1, -1, +1, +1, -1, -1};

    /** 走りの方向 y */
    private static final int[] DIR_Y = {-1, +1, 0, 0, -1, +1, -1, +1};

    /** 方向に進むと pos が増えるなら true (最初の障害物が最下位ビットになる) */
    private static final boolean[] DIR_POSITIVE = new boolean[8];

    /** 方向ごとの、pos から盤端までの線 (pos 自身は含まない) 下位64bit。添字は (dir * SQ + pos) */
    private static final long[] RAY_LO = new long[8 * SQ];

    /** 方向ごとの線 上位17bit。添字は RAY_LO と同じ */
    private static final long[] RAY_HI = new long[8 * SQ];

    /** 局面テーブル */
    private Table table;

    /** createKomaBitboardEffect の作業領域 (getEffect でのメモリ確保を避ける) */
    private final long[] workEffect = new long[2];

    /** 全てのコマの効き */
    private final long[][] effectBitboard = new long[2][];

    /** 王手をしたコマの効き */
    private final long[][] effectOuteBitboard = new long[2][];

    /** 王手をしたコマの位置 */
    private final long[][] effectOuteKoma = new long[2][];

    /** コマが無いマスの bitboard (キャッシュ) */
    private long[] spaceBitboard = null;

    /** 王手が掛かっているかのキャッシュ (-1:未計算, 0:掛かっていない, 1:掛かっている) */
    private final byte[] kingAttacked = {-1, -1};

    /** 打ち込み用の情報を作った手番 (-1:未計算)。1 つの手番の分だけ持つ */
    private int dropSide = -1;

    /** 打ち込み用: 持っている手ゴマの種類 (pP から pR の順) */
    private final byte[] dropKinds = new byte[7];

    /** 打ち込み用: 持っている手ゴマの種類の数 */
    private int dropKindNum = 0;

    /** 打ち込み用: 自分のコマのビットボードの作業領域 */
    private final long[] dropWork = new long[2];

    /** 打ち込み用: 成っていない自分の歩がある筋 (bit x が x 筋。二歩のチェック用) */
    private int fuFiles = 0;

    /** 移動用の情報を作った手番 (-1:未計算)。1 つの手番の分だけ持つ */
    private int moveSide = -1;

    /** 移動用: 相手のコマ以外のマス (空白と自分のコマ。iterate で調べるマス) */
    private final long[] notEnemyBoard = new long[2];

    /** 移動用: 空白マス 下位64bit */
    private long moveSpaceLo = 0;

    /** 移動用: 空白マス 上位17bit */
    private long moveSpaceHi = 0;

    /** 移動用: 自分のコマ以外のマス 下位64bit (移動できるマス) */
    private long notOwnLo = 0;

    /** 移動用: 自分のコマ以外のマス 上位17bit */
    private long notOwnHi = 0;

    /** 移動用: createKomaMove の結果を入れる作業領域 (iterateNotBeat 専用) */
    private final long[] moveWork = new long[2];

    /** コンストラクタ
     * @param table 局面テーブル (後から clear() で設定する場合は null)
     */
    public AllBitboard(Table table) {
        clear(table);
    }

    /** クリアする
     * 局面テーブルを差し替えて、キャッシュをすべて消す
     * @param table 局面テーブル
     */
    public void clear(Table table) {
        this.table = table;
        this.effectBitboard[0] = null;
        this.effectBitboard[1] = null;
        this.effectOuteBitboard[0] = null;
        this.effectOuteBitboard[1] = null;
        this.effectOuteKoma[0] = null;
        this.effectOuteKoma[1] = null;
        this.spaceBitboard = null;
        this.kingAttacked[0] = -1;
        this.kingAttacked[1] = -1;
        this.dropSide = -1;
        this.moveSide = -1;
    }

    /** 移動用の情報 (相手のコマ以外のマス、空白マス、自分のコマ以外のマス) を作る (作成済みなら何もしない)
     * [高速化] 指し手ごとに bitboard の配列を作らないように、親局面ごとに 1 回だけ作る。
     * @param t 指す前の局面テーブル (親局面)
     * @param side 手番 (0:先手, 1:後手)
     */
    void prepareMove(Table t, int side) {
        if (moveSide == side) {
            return;
        }
        moveSide = side;
        final long[] work = this.moveWork;
        t.getBitboard(work, 1 - side);  // 相手のコマ
        notEnemyBoard[0] = work[0];
        notEnemyBoard[1] = work[1];
        notBit(notEnemyBoard);
        t.getBitboard(work, side);  // 自分のコマ
        notOwnLo = ~work[0];
        notOwnHi = ~work[1] & HI_MASK;
        moveSpaceLo = ~t.occupiedLo();
        moveSpaceHi = ~t.occupiedHi() & HI_MASK;
    }

    /** 相手のコマ以外のマス (空白と自分のコマ) の bitboard (prepareMove の後に使う。書き換えないこと)
     * @return 相手のコマ以外のマスの bitboard
     */
    long[] getNotEnemyBoard() {
        return notEnemyBoard;
    }

    /** コマが移動できるマス (効きから自分のコマのマスを除いたもの) を求める (prepareMove の後に使う)
     * createKomaBitboard と同じ結果だが、配列を作らずに作業領域に入れて返す。
     * 返した配列は次の呼び出しで上書きされる (iterateNotBeat 専用)
     * @param side 手番 (0:先手, 1:後手)
     * @param koma コマ
     * @param pos コマの位置 (x + y * B_MAX)
     * @return 移動できるマスの bitboard (作業領域)
     */
    long[] createKomaMove(int side, byte koma, int pos) {
        final long[] out = this.moveWork;
        komaEffect(out, moveSpaceLo, moveSpaceHi, side, koma, pos);
        out[0] &= notOwnLo;
        out[1] &= notOwnHi;
        return out;
    }

    /** 打ち込み用の情報 (持っている手ゴマの種類と、二歩になる筋) を作る (作成済みなら何もしない)
     * [高速化] 空白のマスごとに調べると同じ計算を何度もするので、親局面ごとに 1 回だけ作る。
     * @param t 打ち込む前の局面テーブル (親局面)
     * @param side 手番 (0:先手, 1:後手)
     */
    void prepareDrop(Table t, int side) {
        if (dropSide == side) {
            return;
        }
        dropSide = side;
        dropKindNum = 0;
        byte koma = TableDefine.pNull;
        while ((koma = t.iterateTegoma(koma, side)) < TableDefine.pK) {
            dropKinds[dropKindNum++] = koma;
        }
        fuFiles = 0;
        final byte fu = Table.addSideKoma(TableDefine.pP, side);
        // 自分のコマがあるマスだけを調べる (81 マス全部を見ない)
        final long[] own = this.dropWork;
        t.getBitboard(own, side);
        long lo = own[0];
        long hi = own[1] & HI_MASK;
        while ((lo | hi) != 0) {
            final int pos;
            if (lo != 0) {
                pos = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;
            } else {
                pos = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            if (t.getKoma(pos) == fu) {
                fuFiles |= 1 << FILE_OF[pos];
            }
        }
    }

    /** 持っている手ゴマの種類の数 (prepareDrop の後に使う)
     * @return 種類の数
     */
    int getDropKindNum() {
        return dropKindNum;
    }

    /** 持っている手ゴマの種類 (prepareDrop の後に使う)
     * @param i 番号 (0 から getDropKindNum() - 1。pP から pR の順)
     * @return コマ (手番の情報なし)
     */
    byte getDropKind(int i) {
        return dropKinds[i];
    }

    /** x 筋に成っていない自分の歩があるか (prepareDrop の後に使う)
     * @param x 筋 (盤面の x 位置)
     * @return 歩があれば true (歩を打つと二歩)
     */
    boolean hasFuFile(int x) {
        return ((fuFiles >>> x) & 1) != 0;
    }

    /** side の玉に王手が掛かっているか。
     * TableTestHelper.checkSelfMate(table, side, this) (テスト用の、全ての効きを作る判定) と同じ結果だが、相手の全ての効きは作らない。
     * @param side 玉の手番 (0:先手, 1:後手)
     * @return 王手が掛かっていれば true
     */
    public boolean isKingAttacked(int side) {
        if (kingAttacked[side] < 0) {
            final int ou = table.getMyOu(side);
            final long[] effect = effectBitboard[1 - side];
            final boolean attacked = (effect != null)
                    ? (getBit(effect, ou) != 0) // 既に効きがあればそれを使う
                    : isAttacked(table, ou, 1 - side);
            kingAttacked[side] = (byte) (attacked ? 1 : 0);
        }
        return kingAttacked[side] == 1;
    }


    /**
     * 効きの bitboard
     * 合わせて、王手をしたコマの効きと位置も作る
     * @param side 手番 (0:先手, 1:後手)
     * @return side のコマの効きの bitboard
     */
    public long[] getEffect(int side) {
        if (effectBitboard[side] != null) return effectBitboard[side];
        final long[] usedBoard = new long[2];
        table.getBitboard(usedBoard, side);
        final long[] space = getSpaceBitboard();
        final int enemyOu = table.getMyOu(1 - side);
        //
        // 相手の王は効きを通過させる (空白扱い) 。王手のチェック用に王の bit も作る
        long spaceLo = space[0];
        long spaceHi = space[1];
        long kingLo = 0;
        long kingHi = 0;
        if ((0 <= enemyOu) && (enemyOu < SQ)) {
            if (enemyOu < 64) {
                kingLo = 1L << enemyOu;
            } else {
                kingHi = 1L << (enemyOu - 64);
            }
            spaceLo |= kingLo;
            spaceHi |= kingHi;
        }
        //
        final long[] attackBitboard = new long[2];  // 王手用のbitboard
        final long[] attackKoma = new long[2];  // 王手をしているコマ
        final long[] w = this.workEffect;
        long effectLo = 0;
        long effectHi = 0;
        long usedLo = usedBoard[0];
        long usedHi = usedBoard[1] & HI_MASK;
        while ((usedLo | usedHi) != 0) {
            final int pos;
            if (usedLo != 0) {
                pos = Long.numberOfTrailingZeros(usedLo);
                usedLo &= usedLo - 1;  // 最下位ビットを落とす
            } else {
                pos = 64 + Long.numberOfTrailingZeros(usedHi);
                usedHi &= usedHi - 1;
            }
            final byte koma = table.getKoma(pos);
            komaEffect(w, spaceLo, spaceHi, side, koma, pos);
            effectLo |= w[0];
            effectHi |= w[1];
            if (((w[0] & kingLo) | (w[1] & kingHi)) != 0) {
                //
                // 王手が掛かった！
                // 王手をしたコマのbitを立てる
                setBit(attackKoma, pos);
                //
                // 王手をしたコマの効きを設定する
                // 走れるコマ (香・飛・角・竜・馬) かどうかは走りの方向の表で分かる
                if (SLIDE_DIRS[((koma & 0x1F) << 1) | side] == 0) {
                    // 飛ばないコマの時の王手をしたコマの効きを設定する
                    setBit(attackBitboard, pos);
                } else {
                    // 飛びコマのとき(戻っていく)の王手をしたコマの効きを設定する
                    int x = pos % B_MAX;
                    int y = pos / B_MAX;
                    for (int ddx = x, ddy = y,
                         dx = Integer.signum((enemyOu % B_MAX) - x),
                         dy = Integer.signum((enemyOu / B_MAX) - y);
                         (ddy * B_MAX + ddx) != enemyOu;
                         ddx += dx, ddy += dy) {
                        setBit(attackBitboard, ddy * B_MAX + ddx);
                    }
                }
            }
        }
        effectOuteBitboard[side] = attackBitboard;
        effectOuteKoma[side] = attackKoma;
        effectBitboard[side] = new long[]{effectLo, effectHi};
        return effectBitboard[side];
    }

    /**
     * 王手の効きを乗せる
     * @param side 王手をしている側の手番 (0:先手, 1:後手)
     * @return 王手をしたコマの効きの bitboard (王手を防げるマス)
     */
    public long[] getEffectOute(int side) {
        if (effectOuteBitboard[side] == null) {
            getEffect(side);  // 生成する
        }
        return effectOuteBitboard[side];
    }

    /**
     * 王手が掛かっているコマの数の取得
     * @param side 王手をしている側の手番 (0:先手, 1:後手)
     * @return 王手をしているコマの数
     */
    public long getEffectNum(int side) {
        if (effectOuteKoma[side] == null) {
            getEffect(side);  // 生成する
        }
        return Long.bitCount(effectOuteKoma[side][0])
                + Long.bitCount(effectOuteKoma[side][1]);
    }

    /** 81bit bitboard のビットを取得する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param bb bitboard
     * @param pos ビットを取得する位置(130を超えるとバグになる例を修正済版)
     * @return ビット値 (0 または 1。盤外の場合は 0)
     */
    protected static long getBit(long[] bb, int pos) {
        int mask  = 0x3F & ~((pos & ~80) >> 31); // ((pos < 0) || (81 <= pos))
        return 1L & mask & (bb[1 & (pos >>> 6)] >>> (mask & pos));
    }

    /** 81bit bitboard のビットを立てる。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param bb bitboard
     * @param pos ビットを立てる位置
     */
    protected static void setBit(long[] bb, int pos) {
        int mask = 1 & ~((pos & ~80) >> 31); // ((pos < 0) || (81 <= pos))
        bb[1 & (pos >>> 6)] |= ((long)mask) << (pos & 63);
    }

    /** 81bit bitboard のビットを落とす。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param bb bitboard
     * @param pos ビットを落とす位置
     */
    protected static void clearBit(long[] bb, int pos) {
        int mask = ~((pos & ~80) >> 31);
        bb[1 & (pos >>> 6)] &= ~(1L << (pos & 63 & mask));
    }
    /** 81bit bitboard を copy する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param to 更新先
     * @param from 更新元
     */
    protected static void cpBit(long[] to, long[] from) {
        to[0] = from[0];
        to[1] = from[1];
    }
    /** 81bit bitboard を and する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param to 更新先
     * @param from 更新元
     */
    protected static void andBit(long[] to, long[] from) {
        to[0] &= from[0];
        to[1] &= from[1];
    }
    /** 81bit bitboard を not and する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param to 更新先
     * @param from 更新元
     */
    protected static void notAndBit(long[] to, long[] from) {
        to[0] &= ~from[0];
        to[1] &= ~from[1];
        to[1] &= 0x1FFFF;  // 81ビット枠より先をクリアする
    }
    /** 81bit bitboard を or する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param to 更新先
     * @param from 更新元
     */
    protected static void orBit(long[] to, long[] from) {
        to[0] |= from[0];
        to[1] |= from[1];
    }
    /** 81bit bitboard を bit 反転する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param to 更新先
     */
    protected static void notBit(long[] to) {
        to[0] = ~to[0];
        to[1] = ~to[1];
        to[1] &= 0x1FFFF;  // 81ビット枠より先をクリアする
    }
    /** 81bit bitboard を xor する。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param to 更新先
     * @param from 更新元
     */
    protected static void xorBit(long[] to, long[] from) {
        to[0] ^= from[0];
        to[1] ^= from[1];
        to[1] &= 0x1FFFF;  // 81ビット枠より先をクリアする
    }
    /** bit シフトする。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param bb bitboard
     * @param len シフトする長さ。0ならなにもしない。正なら左シフト、負なら右シフト
     */
    protected static void shiftBit(long[] bb, int len) {
        //
        long hi = bb[1];
        long lo = bb[0];
        //
        // マスク生成（条件を -1 or 0 に変換）
        long rs64 = ((len + 64 -1) >> 31);   // len <= -64
        long rs   = (len >> 31) & ~rs64;     // len < 0 && len > -64
        long ls64 = ~((len - 64) >> 31);     // len >= 64
        long ls   = (~(len >> 31)) & ~ls64;  // 0 <= len < 64
        //
        bb[0] = ((hi >>> (-len - 64)) & rs64) // 右シフト 64bit 超え
            | (((hi << (64 + len)) | (lo >>> -len)) & rs)  // 右シフト
            | ((lo << len) & ls);  // 左シフト
        bb[1] = (hi >>> -len) & rs  // 右シフト
            | ((hi << len) | (lo >>> (64 - len))) & ls  // 左シフト
            | (lo << (len - 64)) & ls64;  // 左シフト 64bit 超え
        //
        // 17bit マスク（盤外をゼロに）
        bb[1] &= 0x1FFFF;  // 81ビット枠より先をクリアする
    }

    /** pos より後ろで、次にビットが立っている位置を探す。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param b bitboard
     * @param pos 現在の位置 (-1 の場合は最初から探す)
     * @return 次にビットが立っている位置 (無い場合は B_MAX * B_MAX 以上)
     */
    public static int getBitBoardNext(long[] b, int pos) {
        pos++; // 次をチェックするために +1 加算する(-1始まりだと0からチェック開始)
        // pos < 64 → maskLo = -1、pos >= 64 → maskLo = 0
        int maskLo = (pos - 64) >> 31;
        // lo = ntz(b[0] >>> pos)
        int lo = Long.numberOfTrailingZeros(b[0] >>> pos);
        // lo < 64 → maskHit = -1、lo >= 64 → maskHit = 0
        int maskHit = (lo - 64) >> 31;
        // pos<64 && lo<64 のときだけ pos+lo を採用
        int resLo = (pos + lo) & maskLo & maskHit;
        int hi0 = Long.numberOfTrailingZeros(b[1]);
        // pos<64 && lo>=64 のときだけ 64 + ntz(b[1]) を採用
        int resHi0 = (64 + hi0) & maskLo & ~maskHit;
        int hi1 = Long.numberOfTrailingZeros(b[1] >>> (pos - 64));
        // pos>=64 のときだけ pos + ntz(b[1] >>> (pos-64)) を採用
        int resHi1 = (pos + hi1) & ~maskLo;
        return Math.min(B_MAX * B_MAX, resLo | resHi0 | resHi1);
    }

    /** 敵陣のマスクをする。
     * JITコンパイラでインライン化されるのを期待してstaticを付けた。
     * @param bitboard マスク先 (敵陣以外のビットを落とす)
     * @param side 手番 (0:先手, 1:後手)
     */
    public static void setEnemyAreaMask(long[] bitboard, int side) {
        // side == 0 → mask0 = -1、side == 1 → mask0 = 0
        int mask0 = (side - 1) >> 31;
        int mask1 = ~mask0;
        long m0_lo = 0b111111111111111111111111111L;  // 先手用マスク（0〜26）
        long m1_lo = (0b111111111L << (B_MAX * 6));
        long m1_hi = 0b11111111111111111L;   // 後手用マスク（54〜80）
        long maskLo = (m0_lo & mask0) | (m1_lo & mask1);  // side に応じてマスクを選択
        long maskHi = m1_hi & mask1;
        bitboard[0] &= maskLo;  // 適用
        bitboard[1] &= maskHi;
    }

    /** 盤面上のスペースのbitboardを生成する
     * @return コマが無いマスの bitboard
     */
    public long[] getSpaceBitboard() {
        if (spaceBitboard != null) return spaceBitboard;
        //
        this.spaceBitboard = new long[2];
        table.occupiedBoard(this.spaceBitboard);
        AllBitboard.notBit(this.spaceBitboard);  // 先後反転
        return this.spaceBitboard;
    }
    /** koma 用の bitboardを返す
     * 効きから味方のコマがあるマスを除いた、移動できるマスを返す
     * @param space コマが無いマスの bitboard
     * @param side 手番 (0:先手, 1:後手)
     * @param koma コマ
     * @param x コマの x 位置
     * @param y コマの y 位置
     * @return 移動できるマスの bitboard
     */
    public long[] createKomaBitboard(
            long[] space, int side, byte koma, int x, int y) {
        long[] result = createKomaBitboardEffect(space, side, koma, x, y);
        //
        long[] work = new long[2];
        table.getBitboard(work, side);
        AllBitboard.notBit(work);
        AllBitboard.andBit(result, work);
        //
        return result;
    }
    /** koma 用の bitboard の効きを返す
     * @param space コマが無いマスの bitboard
     * @param side 手番 (0:先手, 1:後手)
     * @param koma コマ
     * @param x コマの x 位置
     * @param y コマの y 位置
     * @return コマの効きの bitboard
     */
    public long[] createKomaBitboardEffect(
            long[] space, int side, byte koma, int x, int y) {
        final long[] result = new long[2];
        createKomaBitboardEffect(result, space, side, koma, y * B_MAX + x);
        return result;
    }

    /** koma 用の bitboard の効きを求める (結果の配列を使い回す版)
     * @param out 結果の格納先 (上書きする)
     * @param space コマが無いマスの bitboard
     * @param side 手番 (0:先手, 1:後手)
     * @param koma コマ
     * @param pos コマの盤面の位置 (x + y * B_MAX)
     */
    public static void createKomaBitboardEffect(
            long[] out, long[] space, int side, byte koma, int pos) {
        komaEffect(out, space[0], space[1], side, koma, pos);
    }

    /** 向き (dx, dy) から方向の番号への変換表。添字は (dy + 1) * 3 + (dx + 1)、方向でない (0, 0) は -1 */
    private static final int[] DIR_OF = {6, 0, 4, 3, -1, 2, 7, 1, 5};

    /** from から (dx, dy) の向きに進んで、最初にコマがあるマスを求める (from 自身は含まない)。
     * 1 マスずつ進むループの代わりに、走りの線の表とビット演算で求める
     * @param table 局面テーブル
     * @param from 進み始めるマスの盤面の位置 (0～80)
     * @param dx x の向き (-1, 0, +1)
     * @param dy y の向き (-1, 0, +1)
     * @return 最初にコマがあるマスの盤面の位置 (無い場合は -1)
     */
    static int firstOccupied(Table table, int from, int dx, int dy) {
        final int dir = DIR_OF[((dy + 1) * 3) + (dx + 1)];
        final long blockLo = RAY_LO[dir * SQ + from] & table.occupiedLo();
        final long blockHi = RAY_HI[dir * SQ + from] & table.occupiedHi();
        if ((blockLo | blockHi) == 0) {
            return -1;
        }
        if (DIR_POSITIVE[dir]) {
            return (blockLo != 0)
                    ? Long.numberOfTrailingZeros(blockLo)
                    : 64 + Long.numberOfTrailingZeros(blockHi);
        }
        return (blockHi != 0)
                ? 127 - Long.numberOfLeadingZeros(blockHi)
                : 63 - Long.numberOfLeadingZeros(blockLo);
    }

    /** 方向の逆向き (上⇔下、右⇔左、右上⇔左下、右下⇔左上)。添字と値は DIR_X / DIR_Y の方向 */
    private static final int[] OPPOSITE_DIR = {1, 0, 3, 2, 7, 6, 5, 4};

    /** from にある bySide のコマが、間のコマを見なければ sq に効くか (王手になるかの前判定に使う)。
     * false なら、どんな局面でもそのコマは sq に効かない
     * @param koma コマ (手番の情報付きでも良い)
     * @param bySide コマの手番 (0:先手, 1:後手)
     * @param from コマの盤面の位置
     * @param sq 調べるマスの盤面の位置
     * @return 効く可能性があれば true
     */
    public static boolean mayAttack(byte koma, int bySide, int from, int sq) {
        final int ks = ((koma & 0x1F) << 1) | bySide;
        final int idx = ks * SQ + from;
        final long targetLo = (sq < 64) ? (1L << sq) : 0L;
        final long targetHi = (sq < 64) ? 0L : (1L << (sq - 64));
        if (((STEP_LO[idx] & targetLo) | (STEP_HI[idx] & targetHi)) != 0) {
            return true;  // 1 マスの効き (桂馬を含む)
        }
        int dirs = SLIDE_DIRS[ks];
        while (dirs != 0) {
            final int dir = Integer.numberOfTrailingZeros(dirs);
            dirs &= dirs - 1;
            if (((RAY_LO[dir * SQ + from] & targetLo) | (RAY_HI[dir * SQ + from] & targetHi)) != 0) {
                return true;  // 走りの線の上にある
            }
        }
        return false;
    }

    /** a と b が縦・横・斜めのどれかの同じ線の上にあるか (開き王手の前判定に使う)
     * @param a 盤面の位置
     * @param b 盤面の位置
     * @return 同じ線の上にあれば true (a と b が同じマスなら false)
     */
    public static boolean onLine(int a, int b) {
        final long targetLo = (b < 64) ? (1L << b) : 0L;
        final long targetHi = (b < 64) ? 0L : (1L << (b - 64));
        for (int dir = 0; dir < 8; dir++) {
            if (((RAY_LO[dir * SQ + a] & targetLo) | (RAY_HI[dir * SQ + a] & targetHi)) != 0) {
                return true;
            }
        }
        return false;
    }

    /** sq に bySide のコマの効きがあるか。
     * getEffect(bySide) を全部作らずに、sq から 8 方向の最初のコマと桂馬の位置だけを調べる。
     * 全ての効きを作って調べた場合 (テストの TableTestHelper.checkSelfMate) で sq が玉の位置の場合と同じ結果になる。
     * [高速化] コマの効きを全部作らずに、表引きだけで判定する。
     * 8 方向の最初のコマは、sq に向かう方向に走れる (SLIDE_DIRS) か、
     * 1 マスの効き (STEP 表) に sq が入っていれば効いている。
     * @param table 局面テーブル
     * @param sq 調べるマスの盤面の位置 (x + y * B_MAX)
     * @param bySide 効きを持つ側の手番 (0:先手, 1:後手)
     * @return 効きがあれば true
     */
    public static boolean isAttacked(Table table, int sq, int bySide) {
        if ((sq < 0) || (SQ <= sq)) {
            return false;
        }
        final long occLo = table.occupiedLo();
        final long occHi = table.occupiedHi();
        final long targetLo = (sq < 64) ? (1L << sq) : 0L;
        final long targetHi = (sq < 64) ? 0L : (1L << (sq - 64));
        //
        // 8 方向の最初のコマ (隣接するコマも含む)
        for (int dir = 0; dir < 8; dir++) {
            final long blockLo = RAY_LO[dir * SQ + sq] & occLo;
            final long blockHi = RAY_HI[dir * SQ + sq] & occHi;
            if ((blockLo | blockHi) == 0) {
                continue;
            }
            final int b;
            if (DIR_POSITIVE[dir]) {
                b = (blockLo != 0)
                        ? Long.numberOfTrailingZeros(blockLo)
                        : 64 + Long.numberOfTrailingZeros(blockHi);
            } else {
                b = (blockHi != 0)
                        ? 127 - Long.numberOfLeadingZeros(blockHi)
                        : 63 - Long.numberOfLeadingZeros(blockLo);
            }
            final byte koma = table.getKoma(b);
            if (Table.isSideKoma(koma) != bySide) {
                continue;  // 自分のコマで遮られている
            }
            final int ks = ((koma & 0x1F) << 1) | bySide;
            if ((SLIDE_DIRS[ks] & (1 << OPPOSITE_DIR[dir])) != 0) {
                return true;  // sq に向かって走れる (飛・竜・角・馬、向きの合う香)
            }
            final int idx = ks * SQ + b;
            if (((STEP_LO[idx] & targetLo) | (STEP_HI[idx] & targetHi)) != 0) {
                return true;  // 1 マスの効きが sq に届く (隣接している場合だけ)
            }
        }
        //
        // 桂馬: 相手側の桂馬が sq から跳べる位置に、bySide の成っていない桂馬がいれば効いている
        final int idx = ((TableDefine.pN << 1) | (1 - bySide)) * SQ + sq;
        long nLo = STEP_LO[idx] & occLo;
        long nHi = STEP_HI[idx] & occHi;
        final byte keima = Table.addSideKoma(TableDefine.pN, bySide);
        while ((nLo | nHi) != 0) {
            final int pos;
            if (nLo != 0) {
                pos = Long.numberOfTrailingZeros(nLo);
                nLo &= nLo - 1;
            } else {
                pos = 64 + Long.numberOfTrailingZeros(nHi);
                nHi &= nHi - 1;
            }
            if (table.getKoma(pos) == keima) {
                return true;
            }
        }
        return false;
    }

    /** koma の効きを表引きで求める。
     * 1マス移動(と桂馬)は STEP 表、走りは RAY 表と最初の障害物から求める。
     * @param out 結果の格納先 (上書きする)
     * @param spaceLo 空白マスの下位64bit
     * @param spaceHi 空白マスの上位17bit
     * @param side 手番 (0:先手, 1:後手)
     * @param koma コマ (手番の情報付きでも良い)
     * @param pos コマの盤面の位置 (x + y * B_MAX)
     */
    private static void komaEffect(
            long[] out, long spaceLo, long spaceHi, int side, byte koma, int pos) {
        final int ks = ((koma & 0x1F) << 1) | side;
        final int idx = ks * SQ + pos;
        long lo = STEP_LO[idx];
        long hi = STEP_HI[idx];
        int dirs = SLIDE_DIRS[ks];
        while (dirs != 0) {
            final int dir = Integer.numberOfTrailingZeros(dirs);
            dirs &= dirs - 1;
            final int r = dir * SQ + pos;
            long rayLo = RAY_LO[r];
            long rayHi = RAY_HI[r];
            final long blockLo = rayLo & ~spaceLo;
            final long blockHi = rayHi & ~spaceHi;
            if ((blockLo | blockHi) != 0) {
                // 最初の障害物 (敵か味方のコマ) から先の線を消す。障害物自身は残る
                final int b;
                if (DIR_POSITIVE[dir]) {
                    b = (blockLo != 0)
                            ? Long.numberOfTrailingZeros(blockLo)
                            : 64 + Long.numberOfTrailingZeros(blockHi);
                } else {
                    b = (blockHi != 0)
                            ? 127 - Long.numberOfLeadingZeros(blockHi)
                            : 63 - Long.numberOfLeadingZeros(blockLo);
                }
                rayLo ^= RAY_LO[dir * SQ + b];
                rayHi ^= RAY_HI[dir * SQ + b];
            }
            lo |= rayLo;
            hi |= rayHi;
        }
        out[0] = lo;
        out[1] = hi;
    }

    /* ビットボードを生成する */
    static {
        for (int pos = 0; pos < SQ; pos++) {
            FILE_OF[pos] = pos % B_MAX;
        }
        komaBitboard[TableDefine.pP] = createKomaBitboard(TableDefine.pP);
        komaBitboard[TableDefine.pL] = null; // 香車はジャンプで確認する
        komaBitboard[TableDefine.pN] = createKomaBitboard(TableDefine.pN);
        komaBitboard[TableDefine.pS] = createKomaBitboard(TableDefine.pS);
        komaBitboard[TableDefine.pG] = createKomaBitboard(TableDefine.pG);
        komaBitboard[TableDefine.pK] = createKomaBitboard(TableDefine.pK);
        komaBitboard[TableDefine.pB] = null; // 角はジャンプで確認する
        komaBitboard[TableDefine.pR] = null; // 飛はジャンプで確認する
        //
        komaBitboard[Table.addNariKoma(TableDefine.pP)] = komaBitboard[TableDefine.pG]; // 金と同じ
        komaBitboard[Table.addNariKoma(TableDefine.pL)] = komaBitboard[TableDefine.pG]; // 金と同じ
        komaBitboard[Table.addNariKoma(TableDefine.pN)] = komaBitboard[TableDefine.pG]; // 金と同じ
        komaBitboard[Table.addNariKoma(TableDefine.pS)] = komaBitboard[TableDefine.pG]; // 金と同じ
        komaBitboard[Table.addNariKoma(TableDefine.pB)] = createKomaBitboard(TableDefine.pR); // 一つ横縦を見る
        komaBitboard[Table.addNariKoma(TableDefine.pR)] = createKomaBitboard(TableDefine.pB); // 一つ斜めを見る
        //
        long[] boardX = new long[2];
        boardX[0] = -1L;
        boardX[1] = 0x1FFFF;
        //
        // エッジボードを生成する
        for (int i = 3 ; 0 <= i ; i--) { // 右シフト
            cpBit(edgeBitboard[i], boardX);
            for (int y = 0 ; y <= B_MAX ; y++) {
                clearBit(edgeBitboard[i], y * B_MAX + 3 - i);
            }
            andBit(boardX, edgeBitboard[i]);
        }
        edgeBitboard[4][0] = -1L;
        edgeBitboard[4][1] = -1L;
        boardX[0] = -1;
        boardX[1] = 0x1FFFF;
        for (int i = 5 ; i < B_MAX ; i++) { // 左シフト
            cpBit(edgeBitboard[i], boardX);
            for (int y = 0 ; y <= B_MAX ; y++) {
                clearBit(edgeBitboard[i], y * B_MAX - i + 4);
            }
            andBit(boardX, edgeBitboard[i]);
        }
        //
        // 1マス移動(と桂馬)の効きの表を作る (中央の形を端でマスクして目的の位置へずらす)
        final long[] work = new long[2];
        for (int koma = 0; koma < 32; koma++) {
            if (komaBitboard[koma] == null) {
                continue; // 香車・角・飛車は走りだけ
            }
            for (int side = 0; side < 2; side++) {
                for (int pos = 0; pos < SQ; pos++) {
                    cpBit(work, komaBitboard[koma][side]);
                    andBit(work, edgeBitboard[pos % B_MAX]);  // 端をマスクする
                    shiftBit(work, pos - (4 * B_MAX + 4)); // 中央から左右ビットずらす
                    final int index = ((koma << 1) | side) * SQ + pos;  // (駒, 手番, 位置) の表の位置
                    STEP_LO[index] = work[0];
                    STEP_HI[index] = work[1];
                }
            }
        }
        //
        // 走りの線の表を作る
        for (int dir = 0; dir < 8; dir++) {
            DIR_POSITIVE[dir] = (DIR_Y[dir] * B_MAX + DIR_X[dir]) > 0;
            for (int pos = 0; pos < SQ; pos++) {
                work[0] = 0;
                work[1] = 0;
                for (int x = pos % B_MAX + DIR_X[dir], y = pos / B_MAX + DIR_Y[dir];
                     (0 <= x) && (x < B_MAX) && (0 <= y) && (y < B_MAX);
                     x += DIR_X[dir], y += DIR_Y[dir]) {
                    setBit(work, y * B_MAX + x);
                }
                RAY_LO[dir * SQ + pos] = work[0];
                RAY_HI[dir * SQ + pos] = work[1];
            }
        }
        //
        // 走りの方向 (上=0, 下=1, 右=2, 左=3, 斜め=4～7)
        final int up = 1;
        final int down = 1 << 1;
        final int rook = 0b1111;
        final int bishop = 0b1111_0000;
        SLIDE_DIRS[(TableDefine.pL << 1)] = up;  // 先手の香車は上
        SLIDE_DIRS[(TableDefine.pL << 1) | 1] = down;  // 後手の香車は下
        for (int side = 0; side < 2; side++) {
            SLIDE_DIRS[(TableDefine.pR << 1) | side] = rook;
            SLIDE_DIRS[(Table.addNariKoma(TableDefine.pR) << 1) | side] = rook;
            SLIDE_DIRS[(TableDefine.pB << 1) | side] = bishop;
            SLIDE_DIRS[(Table.addNariKoma(TableDefine.pB) << 1) | side] = bishop;
        }
    }

    /**
     * コマのビットボードの生成
     * 盤面の中央にコマを置いたときの効きを、先手用と後手用に作る
     * @param koma コマ
     * @return コマの効きの bitboard ([0]:先手, [1]:後手)。移動先情報が無い場合は null
     */
    private static long[][] createKomaBitboard(byte koma) {
        long[][] target = new long[2][2];
        MoveKoma komaMove = MoveKoma.moverKomaMap.get(((int)koma));
        if (komaMove == null) {
            return null;
        }
        final int basePos = 4*B_MAX + 4;
        for (XYFlag xy : komaMove.getXYFlag()) {
            setBit(target[0], basePos + (xy.y(0) * B_MAX) + xy.x());
            setBit(target[1], basePos + (xy.y(1) * B_MAX) + xy.x());
        }
        return target;
    }

    /** デバッグ用
     * @return 局面テーブルと、作成済みの bitboard の文字列表現
     */
    @Override
    @NotNull
    public String toString() {
        return table.toString()
                + toString("effectBitboard[0]=", this.effectBitboard[0])
                + toString("effectOuteKoma[0]=", this.effectOuteKoma[0])
                + toString("effectOuteBit [0]=", this.effectOuteBitboard[0])
                + toString("effectBitboard[1]=", this.effectBitboard[1])
                + toString("effectOuteKoma[1]=", this.effectOuteKoma[1])
                + toString("effectOuteBit [1]=", this.effectOuteBitboard[1]);
    }

    /** toStringの一部を作成する
     * @param key 先頭に付ける見出し
     * @param value bitboard
     * @return 見出しと 2 進数表記の bitboard (value が null の場合は空文字列)
     */
    public String toString(String key, long[] value) {
        if (value == null) return "";
        return key
                + String.format("%17s",
                Long.toBinaryString(value[1])).replace(' ', '0')
                + String.format("%64s\n",
                Long.toBinaryString(value[0])).replace(' ', '0');
    }
}
