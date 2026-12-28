package com.github.tand0.shogio.util;

import static com.github.tand0.shogio.util.TableDefine.*;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.jvm.functions.Function1;

/**
 * 局面情報検索
 * <pre>
 * vanmen
 * +-------------------------------+-------------------------------+-------------------------------+-------------------------------+
 * +---------------+---------------+---------------+---------------+---------------+---------------+---------------+---------------+
 * +-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+-------+
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *0| 15koma| 14koma| 13koma| 12koma| 11koma| 10koma| 09koma| 08koma| 07koma| 06koma| 05koma| 04koma| 03koma| 02koma| 01koma| 00koma|
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *1| 31koma| 30koma| 29koma| 28koma| 27koma| 26koma| 25koma| 24koma| 23koma| 22koma| 21koma| 20koma| 19koma| 18koma| 17koma| 16koma|
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *2| 47koma| 46koma| 45koma| 44koma| 43koma| 42koma| 41koma| 40koma| 39koma| 38koma| 37koma| 36koma| 35koma| 34koma| 33koma| 32koma|
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *3| 63koma| 62koma| 61koma| 60koma| 59koma| 58koma| 57koma| 56koma| 55koma| 54koma| 53koma| 52koma| 51koma| 50koma| 49koma| 48koma|
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *4| 79koma| 78koma| 77koma| 76koma| 75koma| 74koma| 73koma| 72koma| 71koma| 70koma| 69koma| 68koma| 67koma| 66koma| 65koma| 64koma|
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *5|                       |- r -|- b -|- g -|- s -|- n -|- l -| --- p --- |- R -|- B -|- G -|- S -|- N -|- L -| --- P --- | 80koma|
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *6| sen  bit board 63--0                                                                                                          |
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *7|t|-|     senOu     |    goteOu     |                   |-| gote bit board 80--64           |-| sen  bit board 80--64           |
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *8| gote bit board 63--0                                                                                                          |
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *
 * t       : 手番 (0:先手, 1:後手)
 * senOu   : 先手の王の位置 (x + y * 9)。goteOu は後手の王の位置
 * p～r    : 後手の持ちコマの数。P～R は先手の持ちコマの数 (p と P は 5 bit。上の 1 bit は使わない)
 * bit board : コマがあるマス (bit の番号は x + y * 9)。80--64 の上の 1 bit (-) は使わない
 * -、空白 : 使わない
 *
 * koma (盤面には 4 bit で置く。先手後手は bit board で分ける)
 * +-+-+-+-+ 0=pNull
 * | koma  | 1=p , 2=l , 3=n , 4=s , 5=g , 6=b , 7=r ,8=k,
 * |       | 9=p+,10=l+,11=n+,12=s+,13=g+,14=b+,15=r+
 * +-+-+-+-+
 * (getKoma() などが返す byte では、後手のコマは 0x20 の bit を立てる)
 *
 * te
 * +-------------------------------+-------------------------------+
 * +---------------+---------------+---------------+---------------+
 * +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 * |   | ---koma-- | ---newX-- | ---newY-- | ---oldX-- | ---oldY-- |
 * +---+-----------+-----------+-----------+-----------+-----------+
 * if oldX = 9 (BEAT) then from tegoma.
 *
 *
 *
 * </pre>
 */
public class Table implements Comparable<Table> {

    /** 局面情報 */
    private final long[] vanmen;

    /** 先手の持ちコマのビット (vanmen[5] の 4～27 ビット。getTegoma() の位置) */
    private static final long TEGOMA_BITS_BLACK = 0xFFFFFFL << 4;

    /** 先手と後手の持ちコマのビットの差 */
    private static final int TEGOMA_SIDE_SHIFT = 24;

    /** 後手の持ちコマのビット (vanmen[5] の 28～51 ビット) */
    private static final long TEGOMA_BITS_WHITE = TEGOMA_BITS_BLACK << TEGOMA_SIDE_SHIFT;

    /** 先手と後手の持ちコマのビット */
    private static final long TEGOMA_BITS = TEGOMA_BITS_BLACK | TEGOMA_BITS_WHITE;

    /** 初期化しないテーブルを特別に作る
      * @return 局面データがすべて 0 の局面テーブル
     */
    public static Table createNullTable() {
        return new Table();
    }

    /** コンストラクタ(局面データで復元)
     * 渡された配列はコピーせずにそのまま使う
     * @param undo 局面データ
     */
    public Table(long[] undo) {
        this.vanmen = undo;
        hashValid = false;
    }

    /** 次の手番(中身が空なのでコピーしないといけない)
     */
    private Table() {
        this.vanmen = new long[B_MAX];
        hashValid = false;
    }
    /** 次の手番
     * 一手前の局面テーブルに指し手を適用した局面テーブルを作る。
     * old が null の場合は平手の初期局面を作る。
     * te が WIN / LOS の場合は一手前の局面テーブルをそのままコピーする。
     * @param old 一手前の局面テーブル (null の場合は初期局面)
     * @param te 指し手
     */
    public Table(Table old, int te) {
        this();
        if (old == null) {
            this.setSide(0);// 次が先手なので後手にしておく
            //
            // 後手
            setKoma(pl, 0);
            setKoma(pn,2 - 1);
            setKoma(ps,3 - 1);
            setKoma(pg,4 - 1);
            setKoma(pk,5 - 1);
            setKoma(pg,6 - 1);
            setKoma(ps,7 - 1);
            setKoma(pn,8 - 1);
            setKoma(pl,9 - 1);
            //
            setKoma(pb,2 - 1 + B_MAX);
            setKoma(pr,8 - 1 + B_MAX);
            //;
            setKoma(pp, (3 - 1) * B_MAX);
            setKoma(pp,2 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,3 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,4 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,5 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,6 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,7 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,8 - 1 + (3 - 1) * B_MAX);
            setKoma(pp,9 - 1 + (3 - 1) * B_MAX);
            //
            //
            // 先手
            setKoma(pL, (9 - 1) * B_MAX);
            setKoma(pN,2 - 1 + (9 - 1) * B_MAX);
            setKoma(pS,3 - 1 + (9 - 1) * B_MAX);
            setKoma(pG,4 - 1 + (9 - 1) * B_MAX);
            setKoma(pK,5 - 1 + (9 - 1) * B_MAX);
            setKoma(pG,6 - 1 + (9 - 1) * B_MAX);
            setKoma(pS,7 - 1 + (9 - 1) * B_MAX);
            setKoma(pN,8 - 1 + (9 - 1) * B_MAX);
            setKoma(pL,9 - 1 + (9 - 1) * B_MAX);
            //
            setKoma(pB,8 - 1 + (8 - 1) * B_MAX);
            setKoma(pR,2 - 1 + (8 - 1) * B_MAX);
            //
            setKoma(pP, (7 - 1) * B_MAX);
            setKoma(pP,2 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,3 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,4 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,5 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,6 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,7 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,8 - 1 + (7 - 1) * B_MAX);
            setKoma(pP,9 - 1 + (7 - 1) * B_MAX);
        } else {
            System.arraycopy(old.vanmen, 0, vanmen, 0, vanmen.length);
            if ((te != TableDefine.WIN) && (te != TableDefine.LOS)) {
                // 既に決着ついていたらここの更新はしない
                int oldY = (int) (te & 0x1FL);
                int oldX = (int) ((te >> 6) & 0x1FL);
                int newY = (int) ((te >> (6 * 2)) & 0x1FL);
                int newX = (int) ((te >> (6 * 3)) & 0x1FL);
                byte koma = (byte) ((te >> (6 * 4)) & 0x3FL);
                this.moveKoma(koma, oldX, oldY, newX, newY);
            }
        }
    }

    /**
     * sfen形式の文字列を Table に変える
     * sfen lnsgk1snl/1r4gb1/p1ppppppp/9/1p5P1/2P6/PP1PPPP1P/1B5R1/LNSGKGSNL b - 7
     * 形式が不正な場合は局面データがすべて 0 の局面テーブルになる。
     * @param sfn  sfen形式の文字列
     */
    public Table(String sfn) {
        this();
        String[] split = sfn.split(" ");
        if ((split.length < 4) || (!split[0].equals("sfen"))) {
            return; // 不明なので初期局面を入れる
        }
        // 開始：全てのコマを後手番の持ちコマに含める
        this.clearForCSAProtocol();
        //
        if (split[2].equalsIgnoreCase("b")) {
            this.setSide(0); // 先手
        } else {
            this.setSide(1); // 後手
        }
        String target = split[1]; // 局面
        int pos = 0;
        for (int y = 0 ; y < TableDefine.B_MAX ; y++) {
            byte nariFlag = 0;
            for (int x = TableDefine.B_MAX - 1 ; 0 <= x ; x--) {
                if (target.length() <= pos) {
                    break;
                }
                char at = target.charAt(pos);
                pos++;
                if (('0' <= at) && (at <= '9')) {
                    int z = (at - '0');
                    x = x +1 - z; // 補正
                    continue;
                } else if ('/' == at) {
                    x = x +1; // 補正
                    continue;
                } else if ('+' == at) {
                    nariFlag = 1;
                    x = x +1; // 補正
                    continue;
                }
                byte koma = addNariKoma(TableDefine.getUsiKomaToKoma(at), nariFlag);
                nariFlag = 0;
                // コマを配置する
                this.setKoma(koma, x + y * B_MAX);
                //  後手の持ちコマを１つ減らす
                if (getKomaOnly(koma) != pK ) {
                    this.setTegoma(koma, 1, Math.max(0, this.getTegoma(koma, 1) - 1));
                }
            }
        }
        target = split[3]; // 持ちコマ
        if (!(target.equals("-") || target.equals("none"))) {
            for (pos = 0 ; pos < target.length(); pos++) {
                char at = target.charAt(pos);
                int sum = 1;
                if (('0' <= at) && (at <= '9')) {
                    sum = at - '0';
                    pos++;
                    if (pos < target.length()) {
                        //
                        // 2桁目の数字が続くパターン
                        at = target.charAt(pos);
                        if (('0' <= at) && (at <= '9')) {
                            sum = (sum*10) + (at - '0');
                            pos++;
                        }
                    }
                }
                if (target.length() <= pos) {
                    continue; // 最後が数字だった
                }
                at = target.charAt(pos);
                byte koma = TableDefine.getUsiKomaToKoma(at);
                if ((koma == TableDefine.pNull) || (isSideKoma(koma) != 0)) {
                    continue;
                }
                // 先手の持ちコマを増やす
                this.setTegoma(koma, 0, Math.min(18, this.getTegoma(koma, 0) + sum));
                // 後手の持ちコマを１つ減らす
                this.setTegoma(koma, 1, Math.max(0, this.getTegoma(koma, 1) - sum));
            }
        }
        // 王がいない場合は生やす
        this.endForCSAProtocol();
    }

    /** 局面データのコピーを作る
     * @return 局面データのコピー
     */
    public long[] createUndo() {
        final long[] undo = new long[B_MAX];
        System.arraycopy(this.vanmen, 0, undo, 0, this.vanmen.length);
        return undo;
    }

    /** 局面データをすべて 0 にする (createNullTable() と同じ状態にする) */
    private void clearAll() {
        hashValid = false; // 中身が変わるのでハッシュ値をクリア
        // Arrays.fill の呼び出しをやめ、9 個をそのまま 0 にする
        final long[] v = this.vanmen;
        v[0] = 0L; v[1] = 0L; v[2] = 0L; v[3] = 0L; v[4] = 0L;
        v[5] = 0L; v[6] = 0L; v[7] = 0L; v[8] = 0L;
    }

    /** 局面データを復元する(配列の中身をコピーする)
     * @param undo 局面データ
     */
    public void setUndo(long[] undo) {
        hashValid = false; // 中身が変わるのでハッシュ値をクリア
        System.arraycopy(undo, 0, this.vanmen, 0, this.vanmen.length);
    }

    /** 持ち駒を除いた盤面は同じか？
     * 先手後手も同一チェックする
     * @param anObject 比較対象
     * @return true:同じ、 false:同じでない
     */
    public boolean equalsTableOnly(Object anObject) {
        return (anObject instanceof Table table)
                && (((this.vanmen[0] ^ table.vanmen[0])) == 0)
                && (((this.vanmen[1] ^ table.vanmen[1])) == 0)
                && (((this.vanmen[2] ^ table.vanmen[2])) == 0)
                && (((this.vanmen[3] ^ table.vanmen[3])) == 0)
                && (((this.vanmen[4] ^ table.vanmen[4])) == 0)
                && (((this.vanmen[5] ^ table.vanmen[5]) & 0x000000000000000FL) == 0)
                && (((this.vanmen[6] ^ table.vanmen[6])) == 0)
                && (((this.vanmen[7] ^ table.vanmen[7]) & 0x8000000FFFFFFFFFL) == 0)
                && (((this.vanmen[8] ^ table.vanmen[8])) == 0);
    }

    /** 片方の側の盤上の駒の並びを取り出す (持ち駒と、もう片方の側の駒は入れない)
     * @param side 取り出す側 (0:先手, 1:後手)
     * @return 盤の位置 (x + y * B_MAX) ごとの駒 (手番の情報を付けたもの)。その側の駒が無い位置は pNull
     */
    public byte[] getSideBoard(int side) {
        final byte[] board = new byte[B_MAX * B_MAX];
        for (int pos = 0; pos < board.length; pos++) {
            final byte koma = getKoma(pos);
            if ((koma != pNull) && (isSideKoma(koma) == side)) {
                board[pos] = koma;
            }
        }
        return board;
    }

    /** 局面テーブルを比較する
     * ハッシュコードで比較し、同じ場合は局面データで比較する
     * @param x 比較対象の局面テーブル
     * @return 小さい場合は負、同じ場合は 0、大きい場合は正
     */
    @Override
    public int compareTo(@NotNull Table x) {
        if (x == this) {
            return 0;
        }
        int hashA = this.hashCode();
        int hashX = x.hashCode();
        return (hashA != hashX) ?
                Integer.compare(hashA, hashX): // hashで差異がある (引き算はオーバーフローするので使わない)
                Arrays.compare(this.vanmen, x.vanmen);  // hashで差異がない
    }

    /** クローンを取得する
     * 局面データが同じなので、計算済みのハッシュ値も引き継ぐ (HashMap に入れるときの再計算を省く)
     * @return 局面データをコピーした局面テーブル
     */
    @SuppressWarnings("CloneDoesntCallSuperClone")
    @Override
    public @NotNull Table clone() {
        Table table = new Table(createUndo());
        table.hashData = this.hashData;
        table.hashValid = this.hashValid;
        return table;
    }

    /** 同じ局面か？(評価値と指し手は無視する)
     * @param x 比較対象
     * @return true:同じ、 false:同じでない
     */
    @Override
    public boolean equals(Object x) {
        return (x == this)
                || ((x instanceof Table table)
                && (this.hashCode() == table.hashCode()) // まずここで引っかかって落ちるはず
                && sameVanmen(this.vanmen, table.vanmen));
    }

    /** 局面データが同じか (Arrays.equals と同じ結果。ループを展開した)
     * @param a 局面データ
     * @param b 局面データ
     * @return true:同じ
     */
    private static boolean sameVanmen(long[] a, long[] b) {
        return (a[0] == b[0]) && (a[1] == b[1]) && (a[2] == b[2]) && (a[3] == b[3])
                && (a[4] == b[4]) && (a[5] == b[5]) && (a[6] == b[6]) && (a[7] == b[7])
                && (a[8] == b[8]);
    }

    /** ハッシュデータ本体 */
    private int hashData;

    /** true: hashData が有効 (Integer のボクシングを避けるためフラグで管理する) */
    private boolean hashValid;

    /**ハッシュコード
     * @return ハッシュコード
     */
    @Override
    public int hashCode() {
        if (!hashValid) {
            // Arrays.hashCode(vanmen) と同じ値 (ループを展開した)
            final long[] v = vanmen;
            int h = 31 + Long.hashCode(v[0]);
            h = (31 * h) + Long.hashCode(v[1]);
            h = (31 * h) + Long.hashCode(v[2]);
            h = (31 * h) + Long.hashCode(v[3]);
            h = (31 * h) + Long.hashCode(v[4]);
            h = (31 * h) + Long.hashCode(v[5]);
            h = (31 * h) + Long.hashCode(v[6]);
            h = (31 * h) + Long.hashCode(v[7]);
            hashData = (31 * h) + Long.hashCode(v[8]);
            hashValid = true;
        }
        return hashData;
    }

    /**
     * 手番を設定する
     *
     * @param side 手番 (0:先手, 1:後手)
     */
    public void setSide(int side) {
        hashValid = false; // ハッシュ値をクリア
        vanmen[7] = (vanmen[7] & (~0x8000000000000000L)) | ( ((long)side) << 63);
    }

    /**
     * 手番を取得する
     *
     * @return 手番 (0:先手, 1:後手)
     */
    public int getSide() {
        return (vanmen[7] & 0x8000000000000000L) == 0 ? 0 : 1;
    }

    /** x,yの位置にコマを移動する
     * 取ったコマは手ゴマに加え、最後に手番を入れ替える
     *
     * @param koma コマ
     * @param oldX 移動前の x 位置 (手ゴマから打つ場合は BEAT)
     * @param oldY 移動前の y 位置 (手ゴマから打つ場合は BEAT)
     * @param newX 移動先の x 位置
     * @param newY 移動先の y 位置
     */
    public void moveKoma(byte koma, int oldX, int oldY, int newX, int newY) {
        int side = this.getSide();
        int newPos = (newY * B_MAX) + newX;
        if (oldX == BEAT) {
            // 打った
            int now = getTegoma(koma, side) ;
            this.setTegoma(koma, side, Math.max(0, now - 1));
        } else {
            // 単なる移動だ
            this.setKoma(pNull, oldX + oldY * B_MAX);
            byte newKomaOnly = getKomaOnly(getKoma(newPos)); // 成っていたらいたら戻す
            if (newKomaOnly != pNull) {
                int now = getTegoma(newKomaOnly, side);
                this.setTegoma(newKomaOnly, side, now + 1);
            }
        }
        koma = addSideKoma(koma, side);
        this.setKoma(koma, newPos);
        this.setSide(1 - side);
    }

    /** 成り状態とどちらが持っているか？の両方を削除してコマだけ取り出す
     *
     * @param koma 成りとどちらの持ちコマかのフラグを持ったコマ
     * @return 純粋なコマ種別のみ
     */
    public static byte getKomaOnly(byte koma) {
        byte type = (byte) (koma & 0xF);
        return pK < type ? (byte) (type - pK) : type;
    }

    /**
     * コマに成り属性があるかチェックする
     * @param koma コマ
     * @return true:成っている、 false:成っていない
     */
    public static boolean isNariKoma(byte koma) {
        return pK < (koma & 0x1F);
    }

    /**
     * コマの先手／後手をチェックする
     * @param koma コマ
     * @return 手番 (0:先手, 1:後手)
     */
    public static int isSideKoma(byte koma) {
        return (koma / 0x20) & 0x1;
    }

    /**
     * コマに先手と後手情報を追加する
     * @param koma コマ
     * @param side 手番 (0:先手, 1:後手)
     * @return 手番の情報を付けたコマ
     */
    public static byte addSideKoma(byte koma, int side) {
        return (byte) (side == 0? getKomaNari(koma) : (0x20 | koma));
    }

    /**
     * コマから先手／後手のみ削除し、成り情報を残したコマを得る
     * @param koma コマ
     * @return 手番の情報を削除したコマ
     */
    public static byte getKomaNari(byte koma) {
        return (byte) (koma & 0x1F);
    }

    /**
     * コマに成り属性を付け加える。または消す
     * @param koma コマ
     * @param flag 0:成り属性を消す。1: 成り属性を付ける
     * @return 成り属性を付けた、または消したコマ
     */
    public static byte addNariKoma(byte koma, int flag) {
        if (flag == 0) {
            // フラグが落ちていたら、成りを消す処理が必要です！
            int side = isSideKoma(koma);
            koma = isNariKoma(koma) ? (byte) (getKomaOnly(koma) - pK) : koma;
            return addSideKoma(koma, side);
        }
        return addNariKoma(koma);
    }

    /**
     * コマに成り属性を付け加える
     * @param koma コマ
     * @return 成ったコマ
     */
    public static byte addNariKoma(byte koma) {
        int side = isSideKoma(koma);
        return addSideKoma((byte) (getKomaOnly(koma) + pK), side);
    }

    /** x,yの位置にコマを配置する
     * ビットボードと王の位置も合わせて更新する
     *
     * @param koma コマ
     * @param pos 盤面の位置 (x + y * B_MAX)
     */
    public void setKoma(byte koma, int pos) {
        hashValid = false; // ハッシュ値をクリア
        //
        int side = (koma >>> 5) & 1;
        long newKoma = koma & 0x1F;
        //
        // コマ種別の配置
        int shift = (4 * (pos & 0xF));
        vanmen[pos >> 4] = (vanmen[pos >> 4] & ~(0b1111L << shift))
                | (newKoma << shift);
        //
        // bitboard 更新
        long b = (koma != 0 && side == 0) ? 1L : 0L;
        long w = (koma != 0 && side == 1) ? 1L : 0L;
        //
        if (pos < 64) {
            vanmen[6] = (vanmen[6] & ~(1L << pos)) | (b << pos);
            vanmen[8] = (vanmen[8] & ~(1L << pos)) | (w << pos);
        } else {
            int p = pos - 64;
            vanmen[7] = (vanmen[7] & ~(1L << p)) | (b << p);
            vanmen[7] = (vanmen[7] & ~(1L << (p + 18))) | (w << (p + 18));
        }
        // 王の位置更新
        if (newKoma == TableDefine.pK) {
            int mv = (side == 0) ? 54 : 46;
            vanmen[7] = (vanmen[7] & ~(0xFFL << mv)) | ((long)pos << mv);
        }
    }

    /** x,yの位置にあるコマを確認する
     *
     * @param pos 盤面の位置 (x + y * B_MAX)
     * @return 手番の情報を付けたコマ (コマがない場合は pNull)
     */
    public byte getKoma(int pos) {
        //
        // 位置の4bitを取り出す（乗算削減）
        final int idx = pos >> 4;          // pos / 16
        final int sh  = (pos & 15) << 2;   // (pos % 16) * 4
        //
        int raw = (int)((vanmen[idx] >>> sh) & 0xF);
        int mask;
        //
        // 敵味方判定 bitを立てる
        mask = (pos - 64) >> 31;      // pos < 64 → -1、pos >= 64 → 0
        final int idx8 = (int)((vanmen[8] >>> pos) & 1L);
        final int idx7 = (int)((vanmen[7] >>> (pos - 64 + 18)) & 1L);
        final long sideBit = (idx8 & mask) | (idx7 & ~mask);
        //
        return (byte)(raw | (sideBit << 5));
    }


    /** コマを CSA文字に変換
     *
     * @param koma コマ
     * @return CSA文字
     */
    public static String getKomaToString(byte koma) {
        koma = getKomaNari(koma);  // 先後フラグだけ消す (成り情報は残す)
        return switch (koma) {
            case pP -> "FU";  // 歩
            case pL -> "KY";  // 香
            case pN -> "KE";  // 桂
            case pS -> "GI";  // 銀
            case pG -> "KI";  // 金
            case pB -> "KA";  // 角
            case pR -> "HI";  // 飛
            case pK -> "OU";  // 玉
            case (pK + pP) -> "TO";  // と
            case (pK + pL) -> "NY";  // 香成
            case (pK + pN) -> "NK";  // 桂成
            case (pK + pS) -> "NG";  // 銀成
            case (pK + pB) -> "UM";  // 馬
            case (pK + pR)  -> "RY";// 竜
            case pNull -> "* ";  // 空白
            default -> "? ";  // 不明
        };
    }

    /** コマを 漢字に変換
     *
     * @param koma コマ
     * @return 漢字の文字列
     */
    public static String getKomaToKanji(byte koma) {
        koma = getKomaNari(koma);
        return switch (koma) {
            case pP -> "歩";// 歩
            case pL -> "香";// 香
            case pN -> "桂";// 桂
            case pS -> "銀";// 銀
            case pG -> "金";// 金
            case pB -> "角";// 角
            case pR -> "飛";// 飛
            case pK -> "王";// 玉
            case (pK + pP) -> "と";// と
            case (pK + pL) -> "成香";// 成香
            case (pK + pN) -> "成桂";// 成桂
            case (pK + pS) -> "成銀";// 成銀
            case (pK + pB) -> "馬";// 馬
            case (pK + pR) -> "竜";// 竜
            case pNull -> "＊";  // 空白
            default -> "? ";  // 不明
        };
    }

    /** CSA文字をコマに変換。
     * 速度高速化のためにcharで渡します
     * @param ch1 CSA文字。１文字目
     * @param ch2 CSA文字。２文字目
     * @return コマ
     */
    public static byte changeStringToKoma(char ch1, char ch2) {
        return switch (ch1) {
            case 'F' -> pP;  // 歩
            case 'K' -> switch (ch2) {
                case 'Y' -> pL;  // 香
                case 'E' -> pN;  // 桂
                case 'I' -> pG;  // 銀
                case 'A' -> pB;  // 角
                default -> pNull;
            };
            case 'G' -> pS;  // 銀
            case 'H' -> pR;  // 飛
            case 'O' -> pK;  // 玉
            case 'T' -> Table.addNariKoma(pP);// と
            case 'N' -> switch (ch2) {
                case 'Y' -> Table.addNariKoma(pL);  // 香成
                case 'K' -> Table.addNariKoma(pN);  // 桂成
                case 'G' -> Table.addNariKoma(pS);  // 銀成
                default -> pNull;
            };
            case 'U' -> Table.addNariKoma(pB);// 馬
            case 'R' -> Table.addNariKoma(pR);// 竜
            default -> pNull;
        };
    }


    /** 指し手を CSA 形式の文字列に変換する (例: +7776FU)
     *
     * @param te 指し手
     * @return CSA 形式の文字列 (LOS / WIN の場合は STRING_LOS / STRING_WIN)
     */
    public static String changeTeIntToString(int te) {
        if (te == TableDefine.LOS) { // 次に指す手がない
            return STRING_LOS;
        } else if (te == TableDefine.WIN) { // 入玉勝ち
            return STRING_WIN; // 引き分けの宣言 (%HIKIWAKE) は getDeclaration() で決める
        }
        StringBuilder buff = new StringBuilder();
        byte koma = Table.changeTeToKoma(te);
        int oldY = Table.changeTeToOldY(te);
        int oldX = Table.changeTeToOldX(te);
        int newY = Table.changeTeToNewY(te);
        int newX = Table.changeTeToNewX(te);
        buff.append((isSideKoma(koma) == 0) ? '+' : '-');
        if (oldY == BEAT) { // 打った
            buff.append('0');
            buff.append('0');
        } else {
            buff.append((char) ('1' + oldX));
            buff.append((char) ('1' + oldY));
        }
        buff.append((char) ('1' + newX));
        buff.append((char) ('1' + newY));
        buff.append(Table.getKomaToString(koma));
        return buff.toString();
    }

    /** 指し手を漢字の文字列に変換する (例: 先手▲７六歩＿)。
     * 指し手だけでは、成った手か、成っている駒を動かした手かが分からないので、駒はどちらも「成桂」のように書く。
     * 指す前の局面があるときは {@link #changeTeIntToKangiString(Table, int)} を使う
     *
     * @param te 指し手
     * @return 漢字の文字列 (LOS / WIN の場合は STRING_LOS / STRING_WIN)
     */
    public static String changeTeIntToKangiString(int te) {
        return changeTeIntToKangiString(null, te);
    }

    /** 指し手を漢字の文字列に変換する。
     * 成った手は「桂成」「角成」、成っている駒を動かした手は「成桂」「馬」と書き分ける
     *
     * @param oldTable 指す前の局面 (分からない場合は null)
     * @param te 指し手
     * @return 漢字の文字列 (LOS / WIN の場合は STRING_LOS / STRING_WIN)
     */
    public static String changeTeIntToKangiString(Table oldTable, int te) {
        if (te == TableDefine.LOS) { // 次に指す手がない
            return STRING_LOS;
        } else if (te == TableDefine.WIN) { // 入玉勝ち
            return STRING_WIN;
        }
        int index;
        StringBuilder buff = new StringBuilder();
        byte koma = changeTeToKoma(te);
        buff.append((isSideKoma(koma) == 0) ? "先手▲" : "後手△");
        int oldY = changeTeToOldY(te);
        int newY = changeTeToNewY(te);
        int newX = changeTeToNewX(te);
        final String[] newXString = {"１","２","３","４","５","６","７","８","９","Ⅹ"};
        index = Math.min(newX, newXString.length - 1);
        buff.append(newXString[index]);
        final String[] newYString = {"一","二","三","四","五","六","七","八","九","Ⅹ"};
        index = Math.min(newY, newYString.length - 1);
        buff.append(newYString[index]);
        final byte oldKoma = ((oldTable == null) || (oldY == BEAT))
                ? koma : oldTable.getKoma(changeTeToOldX(te) + oldY * B_MAX);
        if (isNariKoma(koma) && (oldKoma != pNull) && !isNariKoma(oldKoma)) {
            buff.append(Table.getKomaToKanji(oldKoma)).append("成"); // 成った手
        } else {
            buff.append(Table.getKomaToKanji(koma));
        }
        if (oldY == BEAT) { // 打った
            buff.append("打");
        } else {
            buff.append("＿");
        }
        return buff.toString();
    }
    /** CSA 形式の文字列を指し手に変換する
     *
     * @param csaTe CSA 形式の指し手の文字列 (例: +7776FU)
     * @return 指し手 (7文字未満の場合は 0)
     */
    public static int changeTeStringToInt(String csaTe) {
        if (csaTe.length() < 7) {
            return 0;
        }
        int side = csaTe.charAt(0) == '+' ? 0 : 1;
        char komaCh1 = csaTe.charAt(5);
        char komaCh2 = csaTe.charAt(6);
        int oldX = csaTe.charAt(1);
        int oldY = csaTe.charAt(2);
        if (oldY == '0') {
            oldX = BEAT;
            oldY = BEAT;
        } else {
            oldX = oldX - '1';
            oldY = oldY - '1';
        }
        int newX = csaTe.charAt(3) - '1';
        int newY = csaTe.charAt(4) - '1';
        byte koma = Table.changeStringToKoma(komaCh1, komaCh2);
        byte nextKoma = addSideKoma(koma, side);
        return changeTeToInt(nextKoma, oldX, oldY, newX, newY);
    }
    /** CSA の指し手の消費時間 (,T12) */
    private static final Pattern TE_TIME = Pattern.compile(",T(\\d+)");

    /** CSA 形式の文字列から消費時間を取り出す。
     * 入力を -3333FU,T12 としたとき、12秒になる。
     * @param csaTe CSA 形式の指し手の文字列 (例: +7776FU)
     * @return 経過時間 (秒)。取り出せない場合は 0
     */
    public static int changeTeStringToTime(String csaTe) {
        Matcher matcher = TE_TIME.matcher(csaTe);
        if (! matcher.find()) {
            return 0;
        }
        String timeString = matcher.group(1);
        if (timeString == null) {
            return 0;
        }
        int time;
        try {
            time = Integer.parseInt(timeString);
        } catch(NumberFormatException e) {
            time = 0;
        }
        return time;
    }

    /** コマと移動元・移動先から指し手を作る
     *
     * @param koma コマ
     * @param oldX 移動前の x 位置 (手ゴマから打つ場合は BEAT)
     * @param oldY 移動前の y 位置 (手ゴマから打つ場合は BEAT)
     * @param newX 移動先の x 位置
     * @param newY 移動先の y 位置
     * @return 指し手
     */
    public static int changeTeToInt(byte koma, int oldX, int oldY, int newX, int newY) {
        return oldY | (oldX << 6) | (newY << (6 * 2)) | (newX << (6 * 3)) | (koma << (6 * 4));
    }

    /**
     * 指し手から oldY を取得する
     * @param te 指し手
     * @return 移動前の y 位置 (手ゴマから打つ場合は BEAT)
     */
    public static int changeTeToOldY(int te) {
        return te & 0x1F;
    }

    /**
     * 指し手から oldX を取得する
     * @param te 指し手
     * @return 移動前の x 位置 (手ゴマから打つ場合は BEAT)
     */
    public static int changeTeToOldX(int te) {
        return (te >>> 6) & 0x1F;
    }

    /**
     * 指し手から newY を取得する
     * @param te 指し手
     * @return 移動先の y 位置
     */
    public static int changeTeToNewY(int te) {
        return (te >>> (6 * 2)) & 0x1F;
    }

    /**
     * 指し手から newX を取得する
     * @param te 指し手
     * @return 移動先の x 位置
     */
    public static int changeTeToNewX(int te) {
        return (te >>> (6 * 3)) & 0x1F;
    }

    /**
     * 指し手からコマを取得する
     * @param te 指し手
     * @return 手番の情報を付けたコマ
     */
    public static byte changeTeToKoma(int te) {
        return (byte) ((te >>> (6 * 4)) & 0x3F);
    }

    /** 手コマの合計を数える
     * @param side 手番 (0:先手, 1:後手)
     * @return 手コマの数
     */
    public int getTegomaNum(int side) {
        return getTegoma(pP, side)
                + getTegoma(pL, side)
                + getTegoma(pN, side)
                + getTegoma(pS, side)
                + getTegoma(pG, side)
                + getTegoma(pB, side)
                + getTegoma(pR, side);
    }

    /** 手ゴマの数を取得する
     *
     * @param koma コマ
     * @param side 手番 (0:先手, 1:後手)
     * @return 手ゴマの数
     */
    public int getTegoma(byte koma, int side) {
        koma = getKomaOnly(koma);
        if (koma == pK) {
            return 0;
        }
        long mask = (koma == pP) ? 0x1FL: 0x7L;
        int pos = ((koma-pP) * 3) + ((koma == pP) ? 0: 3) + (side*24) + 4;
        return (int) ((vanmen[5] >>> pos) & mask);
    }

    /** 手ゴマをセットする
     *
     * @param koma コマ
     * @param side 手番 (0:先手, 1:後手)
     * @param now 手ゴマの数
     */
    public void setTegoma(byte koma, int side, int now) {
        hashValid = false; // ハッシュ値をクリア
        koma = getKomaOnly(koma);
        if (koma == pK) {
            return;
        }
        long mask = (koma == pP) ? 0x1FL: 0x7L;
        int pos = ((koma-pP) * 3) + ((koma == pP) ? 0: 3) + (side*24) + 4;
        vanmen[5] = (vanmen[5] & ~(mask << pos)) | ((now & mask) << pos);
    }

    /** 次に持っている手ゴマの種類を取得する
     * koma より後ろの種類で、手ゴマが 1 枚以上あるものを返す
     *
     * @param koma 現在のコマ (pNullの時は最初から探す)
     * @param side 手番 (0:先手, 1:後手)
     * @return 次の手ゴマのコマ (もう無い場合は pK)
     */
    public byte iterateTegoma(byte koma, int side) {
        koma++;
        int pos = ((koma-pP) * 3) + ((koma == pP) ? 0: 3) ;
        int x = Long.numberOfTrailingZeros(vanmen[5] >>> (pos + (side*24) + 4)) + pos;
        //
        int y = (~((23 - x) >> 31) & (x / 3)) + (((23 - x) >>> 31) << 3);
        return (byte) Math.max(1, y);
    }

    /** 先手と後手のコマがあるマスのbitboardの取得
     * @param bitboard 先手と後手のコマがあるマスのbitboard
     */
    public void occupiedBoard(long[] bitboard) {
        bitboard[0] = occupiedLo();
        bitboard[1] = occupiedHi();
    }


    /** 先手と後手のコマがあるマス 下位64bit (配列を作らない版)
     * @return コマがあるマスの bit
     */
    long occupiedLo() {
        return vanmen[6] | vanmen[8];
    }

    /** 先手と後手のコマがあるマス 上位17bit (配列を作らない版)
     * @return コマがあるマスの bit
     */
    long occupiedHi() {
        return (vanmen[7] | (vanmen[7] >>> 18)) & 0x1FFFFL;
    }


    /** bitboard を取得する
     * @param bitboard ビットボード
     * @param side 手番 (0:先手, 1:後手)
     */
    public void getBitboard(long[] bitboard, int side) {
        if (side == 0) {
            this.getBitboardBlack(bitboard);
        } else {
            this.getBitboardWhite(bitboard);
        }
    }

    /** 先手のビットボードを取得する
     * @param board ビットボード
     */
    public void getBitboardBlack(long[] board) {
        board[0] = vanmen[6];
        board[1] = vanmen[7] & 0x3FFFFL;
    }

    /** 後手のビットボードを取得する
     * @param board 後手のビットボード
     */
    public void getBitboardWhite(long[] board) {
        board[0] = vanmen[8];
        board[1] = (vanmen[7] >>> 18) & 0x3FFFFL;
    }
    /**
     *  先手の王の位置の取得
     * @return 先手の王の盤面の位置 (x + y * B_MAX)
     */
    public int getSenteOu() {
        return (int) ((vanmen[7] >>> 54) & 0b11111111L);
    }
    /**
     * 後手の王の位置の取得
     * @return 後手の王の盤面の位置 (x + y * B_MAX)
     */
    public int getGoteOu() {
        return (int) ((vanmen[7] >>> 46) & 0b11111111L);
    }

    /**
     *  自分の王の位置の取得
     * @param side 手番 (0:先手, 0以外:後手)
     * @return 自分の王の盤面の位置 (x + y * B_MAX)
     */
    public int getMyOu(int side) {
        return ((side == 0) ? getSenteOu() : getGoteOu());
    }

    /** デバッグ用
     * CSA 形式に近い表記で盤面、手ゴマ、手番を出力する
     * @return 局面テーブルの文字列表現
     */
    @Override
    public @NotNull String toString() {
        StringBuilder buffer = new StringBuilder();
        int side = this.getSide();
        for (int y = 0; y < vanmen.length; y++) {
            buffer.append('P');
            buffer.append((y+1));
            for (int x = vanmen.length - 1; 0 <= x; x--) {
                byte koma = getKoma(x + y * B_MAX);
                if (koma == pNull) {
                    buffer.append(' ');
                } else if (isSideKoma(koma) == 0) {
                    buffer.append('+');
                } else {
                    buffer.append('-');
                }
                buffer.append(getKomaToString(koma));
            }
            buffer.append(String.format(" 0x%016x", vanmen[y]));
            buffer.append("\n");
        }
        for (int tegomaSide = 0; tegomaSide < 2; tegomaSide++) {
            buffer.append((tegomaSide == 0) ? "P+" : "P-");
            byte koma = pNull;
            while ((koma = this.iterateTegoma(koma, tegomaSide)) < pK) {
                int num = getTegoma(koma, tegomaSide);
                buffer.repeat("00" + getKomaToString(koma), Math.max(0, num));
            }
            buffer.append("\n");
        }
        buffer.append(side == 0 ? "+" : "-").append("\n");
        return buffer.toString();
    }

    /** createChild で作る合法手のリストの初期サイズ */
    private static final int CHILD_CAPACITY = 128;

    /** 合法手のリストの取得
     * @return 合法手のリスト
     */
    public List<AbstractTable> createChild() {
        return this.createChild((table) ->
                // TODO: table をそのまま渡した方がメモリ節約できそうだなぁ……
                //       でもそうするとコードの修正量がすごい量になりそうだなぁ……
            new AbstractTable(table.clone()) // cloneを使って変更されないようにコピーを取る
        );
    }

    /** 合法手のリストの取得。
     * 全部の手を 1 回でまとめて作る。手の順番は iterate() を繰り返したときと同じ
     * (TableTest.createChildSameAsIterateTest で確かめている)。
     * 勝ちの局面 (相手の玉を取れる、入玉宣言できる) では、元の局面を 1 つだけ返す。負けの局面では空のリストを返す
     * @param creator 合法手を指した後の局面テーブルから要素を作る関数 (null を返すと追加しない)
     * @param <T> リストの要素の型
     * @return 合法手のリスト
     */
    public  <T extends AbstractTable> List<T> createChild(Function1<Table, T> creator) {
        return createChild(creator, false);
    }

    /** 合法手のリストの取得 (createChild(creator) と同じ。onlyCheck が true なら、相手の玉に王手を掛け得ない手を省く)。
     * [高速化] 詰みの探索の攻め方の局面では王手しか使わないので、王手にならない手は creator を呼ばずに捨てる。
     * 省くのは「動かしたコマ (打ったコマ) が間のコマを見なくても相手の玉に効かず、
     * 動かす前のマスが相手の玉と同じ線の上にもない (開き王手にならない)」手だけなので、
     * 王手になる手は必ず creator に渡す。王手かどうかの最終的な判定は creator ですること。
     * 王手を掛けられているとき (王手を受ける手) と、勝ちの局面では省かない
     * @param creator 合法手を指した後の局面テーブルから要素を作る関数 (null を返すと追加しない)
     * @param onlyCheck true なら王手を掛け得ない手を省く
     * @param <T> リストの要素の型
     * @return 合法手のリスト
     */
    public  <T extends AbstractTable> List<T> createChild(Function1<Table, T> creator, boolean onlyCheck) {
        return createChild(creator, onlyCheck, true);
    }

    /** 入玉宣言できる局面でも、宣言せずに指し続けるときの合法手のリストの取得
     * (createChild() は、入玉宣言できる局面では指し手を返さない)
     * @return 合法手のリスト
     */
    public List<AbstractTable> createChildWithoutDeclare() {
        return createChild(table -> new AbstractTable(table.clone()), false, false);
    }

    /** 合法手のリストの取得
     * @param creator 合法手を指した後の局面テーブルから要素を作る関数 (null を返すと追加しない)
     * @param onlyCheck true なら王手を掛け得ない手を省く
     * @param declare true なら入玉宣言できる局面を勝ち負けの決まった局面として扱う
     * @param <T> リストの要素の型
     * @return 合法手のリスト
     */
    private <T extends AbstractTable> List<T> createChild(
            Function1<Table, T> creator, boolean onlyCheck, boolean declare) {
        // [高速化] 合法手は数十～百数十手あるので、最初から大きめに取って配列の作り直しを避ける
        final List<T> list = new ArrayList<>(CHILD_CAPACITY);
        final long[] undo = this.createUndo(); // cloneを作って戻せるようにする
        final AllBitboard all = new AllBitboard(this);
        final Table target = this.clone(); // 壊れても良いように元情報からcloneを作る
        final int side = target.getSide();
        //
        // [高速化] 合法手を 1 手ずつ作る iterate() を何度も呼ぶのをやめて、全部の手を 1 回でまとめて作る。
        // 手の順番と結果は iterate() を繰り返したときと同じ (TableTest.regressionTest で確かめている)。
        // iterate() は 1 手ごとに、前の手の続きを探し直す準備 (局面を戻す、王手の確認、移動先の計算など) を
        // していたので、それが無くなる
        if (all.isKingAttacked(1 - side)) {
            target.emitChild(list, creator, undo); // すでに詰ましている (勝ち: 元の局面を 1 つだけ返す)
            return list;
        }
        final int ans = declare ? target.isKingWin(side, all) : 0;
        if (0 < ans) {
            target.emitChild(list, creator, undo); // 入玉で勝った
            return list;
        }
        if (ans < 0) {
            return list; // 負けた
        }
        if (all.isKingAttacked(side)) {
            target.generateOute(side, undo, all, list, creator); // 王手を掛けられている
        } else {
            // 王手だけを作るときは、相手の玉の位置を渡す (玉が無ければ省かない)
            final int checkKing = onlyCheck ? target.getMyOu(1 - side) : -1;
            target.generateNormal(side, undo, all, list, creator, checkKing);
        }
        return list;
    }

    /** 今の局面 (指した後の局面) を子局面として追加して、元の局面に戻す
     * @param list 子局面のリスト
     * @param creator 子局面を作る関数 (null を返したら追加しない)
     * @param undo 元の局面データ
     * @param <T> 子局面の型
     */
    private <T extends AbstractTable> void emitChild(
            List<T> list, Function1<Table, T> creator, long[] undo) {
        final T createResult = creator.invoke(this);
        if (createResult != null) {  // 不要でなければ追加する (null をリストに入れない)
            list.add(createResult);
        }
        this.setUndo(undo); // 指した後の局面になっているので戻す
    }

    /** 王手を掛けられていないときの合法手を、全部まとめて作る (iterate() の王手でないときと同じ順番)。
     * 相手のコマ以外のマスを小さい順に見て、空白なら打つ手、自分のコマなら動かす手を作る
     * @param side 手番 (0:先手, 1:後手)
     * @param undo 元の局面データ
     * @param all 元の局面のビットボード
     * @param list 子局面のリスト
     * @param creator 子局面を作る関数
     * @param checkKing 王手だけを作るときの相手の玉の位置 (-1 なら省かない)
     * @param <T> 子局面の型
     */
    private <T extends AbstractTable> void generateNormal(
            int side, long[] undo, AllBitboard all, List<T> list, Function1<Table, T> creator, int checkKing) {
        all.prepareMove(this, side);
        final long[] board = all.getNotEnemyBoard();
        int pos = -1;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            if (this.getKoma(pos) == TableDefine.pNull) {
                generateDrops(side, pos, undo, all, list, creator, checkKing);
            } else {
                generateMoves(side, pos, undo, all, list, creator, checkKing);
            }
        }
    }

    /** 空白のマスに打つ手を全部作る (iterateBeat() を繰り返したときと同じ順番)
     * @param side 手番 (0:先手, 1:後手)
     * @param pos 打つマスの盤面の位置
     * @param undo 元の局面データ
     * @param all 元の局面のビットボード
     * @param list 子局面のリスト
     * @param creator 子局面を作る関数
     * @param checkKing 王手だけを作るときの相手の玉の位置 (-1 なら省かない)
     * @param <T> 子局面の型
     */
    private <T extends AbstractTable> void generateDrops(
            int side, int pos, long[] undo, AllBitboard all, List<T> list, Function1<Table, T> creator,
            int checkKing) {
        final int oldX = pos % B_MAX;
        final int oldY = pos / B_MAX;
        // 打ち歩詰めの判定には相手の玉の位置を使う (打ち込みで玉の位置は変わらない)
        final int enemyOu = this.getMyOu(1 - side);
        final boolean fuHead = (enemyOu % B_MAX == oldX)
                && (enemyOu / B_MAX == oldY + ((side == 0) ? -1 : +1)); // 相手の玉の頭
        all.prepareDrop(this, side);
        final int kindNum = all.getDropKindNum();
        for (int i = 0; i < kindNum; i++) {
            final byte komaOnly = all.getDropKind(i);
            if (Checklist.CHECKLIST[komaOnly].getUchiKinshi(side, oldY)) {
                continue; // 置いてはいけないところに置いていないかチェック
            }
            if ((komaOnly == pP) && all.hasFuFile(oldX)) {
                continue;  // 2歩なので次へ
            }
            if ((0 <= checkKing) && !AllBitboard.mayAttack(komaOnly, side, pos, checkKing)) {
                continue;  // 王手だけを作るとき、打ったコマが相手の玉に効かない
            }
            // 打ち込みで新たに自分の玉に王手が掛かることはないので、自王手のチェックは不要
            final byte nextKoma = addSideKoma(komaOnly, side);  // 先手後手フラグを立てる
            this.moveKoma(nextKoma, BEAT, BEAT, oldX, oldY);
            if ((komaOnly == pP) && fuHead) {
                // checkFuMate は応手が自殺手だったときに undo の局面へ戻すので、「歩を打った後」の局面を渡す
                final long[] afterDrop = this.createUndo();
                final AllBitboard all2 = new AllBitboard(this); // 移動したのでbitboardを更新する
                final boolean fuMate = this.checkFuMate(afterDrop, all2);  // 打ち歩詰めチェック
                this.setUndo(undo); // checkFuMate は局面を動かすので戻す
                if (fuMate) {
                    continue; // 打ち歩詰めなので次の持ちコマへ
                }
                this.moveKoma(nextKoma, BEAT, BEAT, oldX, oldY); // 打ち直す
            }
            emitChild(list, creator, undo);
        }
    }

    /** 王手を掛けられていないときに、自分のコマを動かす手を全部作る (iterateNotBeat() を繰り返したときと同じ順番)。
     * 移動先を小さい順に見て、まず「成らず」(成るしかない場合は「成り」)、成れる場合は続けて「成り」を作る
     * @param side 手番 (0:先手, 1:後手)
     * @param pos 動かすコマの盤面の位置
     * @param undo 元の局面データ
     * @param all 元の局面のビットボード
     * @param list 子局面のリスト
     * @param creator 子局面を作る関数
     * @param checkKing 王手だけを作るときの相手の玉の位置 (-1 なら省かない)
     * @param <T> 子局面の型
     */
    private <T extends AbstractTable> void generateMoves(
            int side, int pos, long[] undo, AllBitboard all, List<T> list, Function1<Table, T> creator,
            int checkKing) {
        final int oldX = pos % B_MAX;
        final int oldY = pos / B_MAX;
        final byte baseComa = this.getKoma(pos);
        // 王手だけを作るとき、動かす前のマスが相手の玉と同じ線の上にあれば開き王手になり得るので省かない
        final boolean mayDiscover = (checkKing < 0) || AllBitboard.onLine(pos, checkKing);
        final Checklist low = Checklist.CHECKLIST[getKomaOnly(baseComa)];
        final boolean upgrade = !low.narenai();  // 成れるコマである
        final boolean isKing = getKomaOnly(baseComa) == pK;
        // 移動できるマス (作業領域は次の呼び出しで上書きされるので、値を取り出しておく)
        all.prepareMove(this, side);
        final long[] move = all.createKomaMove(side, baseComa, pos);
        long lo = move[0];
        long hi = move[1];
        while ((lo | hi) != 0) {
            final int to;
            if (lo != 0) {
                to = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;
            } else {
                to = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            final int newX = to % B_MAX;
            final int newY = to / B_MAX;
            final boolean tekijin = low.isTekijin(side, oldY) || low.isTekijin(side, newY);
            // 移動先が決まったので強制成りが必要か見る
            byte nextKoma = (upgrade // 成れないなら考慮不要
                    && (low.getForcedNari(side, newY) // 強制なりなら確定
                    || ((!low.narazuOK()) && tekijin))) // 成らずOKでなくて敵陣に出たり入ったりした
                    ? addNariKoma(baseComa) : baseComa;
            nextKoma = addSideKoma(nextKoma, side);  // 先手後手フラグを立てる
            this.moveKoma(nextKoma, oldX, oldY, newX, newY); // 新しい局面を作る
            // 王手されていない局面で玉以外を動かした場合は、空いたマスを通る直線上の飛び駒だけを見れば良い。
            // 玉を動かした場合は、移動先の玉のマスへの効きだけを調べる
            final boolean selfMate = isKing
                    ? AllBitboard.isAttacked(this, this.getMyOu(side), 1 - side)
                    : this.isDiscoveredCheck(side, oldX, oldY);
            if (selfMate) {
                this.setUndo(undo); // 戻す
                continue; // 空き王手ならばやりなおし
            }
            if (mayDiscover || AllBitboard.mayAttack(nextKoma, side, to, checkKing)) {
                emitChild(list, creator, undo);
            } else {
                this.setUndo(undo); // 王手だけを作るとき、王手にならないので戻す
            }
            // 「成らず」を作った後で、敵陣に出入りするなら同じ移動の「成り」も作る
            // (同じマス同士の移動なので、空き王手のチェックは済んでいる)
            if (upgrade && (nextKoma == baseComa) && (!isNariKoma(baseComa)) && tekijin) {
                final byte nari = addSideKoma(addNariKoma(baseComa), side);
                if (mayDiscover || AllBitboard.mayAttack(nari, side, to, checkKing)) {
                    this.moveKoma(nari, oldX, oldY, newX, newY);
                    emitChild(list, creator, undo);
                }
            }
        }
    }

    /** 王手を掛けられているときの合法手を、全部まとめて作る (iterateOute() を繰り返したときと同じ順番)。
     * まず玉が逃げる手、次に (両王手でなければ) 合い駒を打つ手と、王手を防ぐようにコマを動かす手を作る
     * @param side 手番 (0:先手, 1:後手)
     * @param undo 元の局面データ
     * @param all 元の局面のビットボード
     * @param list 子局面のリスト
     * @param creator 子局面を作る関数
     * @param <T> 子局面の型
     */
    private <T extends AbstractTable> void generateOute(
            int side, long[] undo, AllBitboard all, List<T> list, Function1<Table, T> creator) {
        final int ou = this.getMyOu(side);
        final int ouX = ou % B_MAX;
        final int ouY = ou / B_MAX;
        final long[] space = all.getSpaceBitboard();
        //
        // 玉が逃げる手 (相手の効きの無いマス)
        final long[] kingBitboard = all.createKomaBitboard(space, side, pK, ouX, ouY);
        AllBitboard.notAndBit(kingBitboard, all.getEffect(1 - side)); // 敵の効きを排除
        final byte kingKoma = addSideKoma(pK, side);  // 先手後手フラグを立てる
        int to = -1;
        while ((to = AllBitboard.getBitBoardNext(kingBitboard, to)) < B_MAX * B_MAX) {
            this.moveKoma(kingKoma, ouX, ouY, to % B_MAX, to / B_MAX);
            emitChild(list, creator, undo);
        }
        if (2 <= all.getEffectNum(1 - side)) {
            return; // 両王手のときは玉が逃げるしかない
        }
        //
        // 王手を防げるマス (合い駒を打つ空白のマスと、自分のコマ)
        final long[] oute = all.getEffectOute(1 - side);
        final long[] targetBoard = new long[2];
        final long[] myBoard = new long[2];
        this.getBitboard(myBoard, side); // 自分のコマ
        AllBitboard.cpBit(targetBoard, oute);  // 敵の王の効き
        AllBitboard.andBit(targetBoard, space); // 敵の効きがあって、打ち込みまだは移動できる場所
        AllBitboard.orBit(targetBoard, myBoard); // 自分のコマを乗せる
        AllBitboard.clearBit(targetBoard, ou);  // 王はすでにチェック済なので確認しない
        int oldPos = -1;
        while ((oldPos = AllBitboard.getBitBoardNext(targetBoard, oldPos)) < B_MAX * B_MAX) {
            if (AllBitboard.getBit(myBoard, oldPos) == 0L) {
                generateDrops(side, oldPos, undo, all, list, creator, -1); // 合い駒を打つ (省かない)
                continue;
            }
            final int oldX = oldPos % B_MAX;
            final int oldY = oldPos / B_MAX;
            final byte baseKoma = this.getKoma(oldPos);  // 移動前のコマ
            final Checklist low = Checklist.CHECKLIST[getKomaOnly(baseKoma)];
            final boolean upgrade = (!low.narenai()) && (!isNariKoma(baseKoma)); // まだ成れるコマ
            // 王手を妨げられるマスでマスク
            final long[] newEffect = all.createKomaBitboard(space, side, baseKoma, oldX, oldY);
            AllBitboard.andBit(newEffect, oute);
            int newPos = -1;
            while ((newPos = AllBitboard.getBitBoardNext(newEffect, newPos)) < B_MAX * B_MAX) {
                final int toX = newPos % B_MAX;
                final int toY = newPos / B_MAX;
                final boolean tekijin = low.isTekijin(side, oldY) || low.isTekijin(side, toY);
                // 行き所のない駒は強制成り。成らずが選べない駒(歩・角・飛)も敵陣に出入りしたら成る
                final byte nextKoma = (upgrade
                        && (low.getForcedNari(side, toY) || ((!low.narazuOK()) && tekijin)))
                        ? addSideKoma(addNariKoma(baseKoma), side)
                        : baseKoma;
                this.moveKoma(nextKoma, oldX, oldY, toX, toY);
                // [高速化] 全ての効きを作らず、玉のマスへの効きだけを調べる
                if (AllBitboard.isAttacked(this, this.getMyOu(side), 1 - side)) {
                    // 動かしたら王手が掛かった (空き王手)。どこに動かしても同じなので、このコマはここで終わり
                    this.setUndo(undo);
                    break;
                }
                emitChild(list, creator, undo);
                // 「成らず」を作った後で、敵陣に出入りするなら同じ移動の「成り」も作る
                if (upgrade && (nextKoma == baseKoma) && tekijin) {
                    this.moveKoma(addSideKoma(addNariKoma(baseKoma), side), oldX, oldY, toX, toY);
                    emitChild(list, creator, undo);
                }
            }
        }
    }

    /** 次の手を生成する
     * 呼び出し後、この局面テーブルは生成した指し手を指した後の局面になる
     *
     * @param te 現在の指し手 (LOS / WIN の場合は最初から探す)
     * @param undo 元に戻すための局面データ
     * @param all 局面テーブルのビットボード
     * @return 次の指し手 (もう無い場合は LOS、勝ちの場合は WIN)
     */
    public int iterate(final int te, long[] undo, AllBitboard all) {
        //
        this.setUndo(undo);  // 上書きする
        //
        // 自分の王の位置を特定する
        final int side = this.getSide();
        //
        byte koma;
        int newX;
        int newY;
        int oldX;
        int oldY;
        if ((te == LOS) || (te == WIN)) {
            if (all.isKingAttacked(1 - side)) {
                return WIN;  // すでに詰ましている
            }
            int ans = this.isKingWin(side, all);
            if (0 < ans) {
                return WIN;  // 勝った
            }
            if (ans < 0) {
                return LOS; // 負けた
            }
            koma = pNull;
            oldX = 0;
            oldY = 0;
            newX = -1;
            newY = -1;
        } else {
            koma = Table.changeTeToKoma(te);
            oldX = Table.changeTeToOldX(te);
            oldY = Table.changeTeToOldY(te);
            newX = Table.changeTeToNewX(te);
            newY = Table.changeTeToNewY(te);
            if (oldX == BEAT) {
                oldX = newX;
                oldY = newY;
                newX = BEAT;
                newY = BEAT;
            }
        }
        int result = LOS;
        if (all.isKingAttacked(side)) {
            // 王手用の処理
            return iterateOute(koma, side, oldX, oldY, newX, newY, undo, all);
        }
        // 王手でない時の処理
        // [高速化] 相手のコマ以外のマス (空白と自分のコマ) は親局面ごとに 1 回だけ求める
        // (ここでは setUndo で親局面に戻してあるので、この局面テーブルは親局面)
        all.prepareMove(this, side);
        final long[] board = all.getNotEnemyBoard();
        int pos =  (oldY * B_MAX) + oldX -1;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            oldX = pos % B_MAX;
            oldY = pos / B_MAX;
            byte tableKoma = this.getKoma(pos);
            if (tableKoma == TableDefine.pNull) {
                result = iterateBeat(koma, side, oldX, oldY, undo, all);
            } else {
                result = iterateNotBeat(koma, side, oldX, oldY, newX, newY, undo, all);
            }
            if (result != LOS) {
                break;
            }
            koma = pNull;  // 該当マスに合法手がなったのでやりなおし
        }
        if (B_MAX * B_MAX <= pos) {
            return LOS; // 最後まで検索したのでおわり
        }
        return result;
    }

    /**
     * 王手の時のループ処理
     * @param koma コマ (不明の場合は pNull)
     * @param side 手番 (0:先手, 1:後手)
     * @param oldX 移動前の x 位置
     * @param oldY 移動前の y 位置
     * @param newX 移動先の x 位置 (不明の場合は -1)
     * @param newY 移動先の y 位置 (不明の場合は -1)
     * @param undo 元に戻すための局面データ
     * @param all 局面テーブルのビットボード
     * @return 次の指し手 (無い場合は LOS)
     */
    public int iterateOute(
            byte koma, int side, int oldX, int oldY, int newX, int newY,
                           long[] undo, AllBitboard all) {
        //
        int pos = this.getMyOu(this.getSide());
        if (koma == pNull) {
            int myOuX = pos % B_MAX;
            int myOuY = pos / B_MAX;
            koma = pK; // 先行して王手処理をする
            oldX = myOuX;
            oldY = myOuY;
        }
        if ((koma == pK) || (koma == pk)) {
            int result = iterateOuteResolve(koma, side, oldX, oldY, newX, newY, all);
            if (result != LOS) {
                return result;
            }
            koma = pNull;
            oldX = -1;
            newX = -1; // 玉が逃げた先のマスを残すと、王手を防ぐ手をそのマスより後ろからしか探さなくなるので消す
        }
        if (2 <= all.getEffectNum(1 - side)) {
            return LOS; // 両王手のときは以降は不要
        }
        //
        // 移動元をチェック
        long[] space = all.getSpaceBitboard();
        long[] targetBoard = new long[2];
        long[] myBoard = new long[2];
        this.getBitboard(myBoard, side); // 自分のコマ
        AllBitboard.cpBit(targetBoard, all.getEffectOute(1- side));  // 敵の王の効き
        AllBitboard.andBit(targetBoard, space); // 敵の効きがあって、打ち込みまだは移動できる場所
        AllBitboard.orBit(targetBoard, myBoard); // 自分のコマを乗せる
        AllBitboard.clearBit(targetBoard, pos);  // 王はすでにチェック済なので確認しない
        //
        // 自分のボードから拾った自分のコマがいける筋をチェックする
        int oldPos = (oldX == -1) ? -1 : oldY *B_MAX + oldX;
        int newPos = (newX == -1) ? -1 : newY *B_MAX + newX;
        int result = LOS;
        //
        // newPosが決まっていなければ次のマスへするためにここを動かす。
        // 決まっている場合はここのマスを動かしたらダメなので外すことにした
        while ((oldPos = (((oldPos == -1) || (newPos == -1))
                ? AllBitboard.getBitBoardNext(targetBoard, oldPos)
                : oldPos)) < B_MAX * B_MAX) {
            // 空白チェック
            oldX = oldPos % B_MAX; // 移動元のコマの位置
            oldY = oldPos / B_MAX;
            if (AllBitboard.getBit(myBoard,oldPos) == 0L) {
                // 手持ちのコマの空白への打ち込み
                result = this.iterateBeat(koma, side, oldX, oldY, undo, all);
            } else {
                // 自コマの移動チェック
                final byte baseKoma = this.getKoma(oldPos);  // 移動前のコマ
                Checklist low = Checklist.CHECKLIST[getKomaOnly(baseKoma)];
                boolean upgrade = (!low.narenai()) && (!isNariKoma(baseKoma)); // まだ成れるコマ
                //
                // 前回「成らず」を返していたら、同じ移動の「成り」を返す
                // (同じマス同士の移動なので、空き王手のチェックは前回で済んでいる)
                if (upgrade
                        && (newPos != -1)        // 再開時である
                        && (koma == baseKoma)    // 前回は成らずだった
                        && (low.isTekijin(side, oldY) || low.isTekijin(side, newPos / B_MAX))) {
                    byte nariKoma = addSideKoma(addNariKoma(baseKoma), side);
                    this.moveKoma(nariKoma, oldX, oldY, newPos % B_MAX, newPos / B_MAX);
                    return Table.changeTeToInt(
                            nariKoma, oldX, oldY, newPos % B_MAX, newPos / B_MAX);
                }
                //
                // 王手を妨げられるマスでマスク
                long[] newEffect = all.createKomaBitboard(space, side, baseKoma, oldX, oldY);
                AllBitboard.andBit(newEffect, all.getEffectOute(1- side));
                //
                newPos = AllBitboard.getBitBoardNext(newEffect, newPos);
                if (newPos < B_MAX * B_MAX) {
                    int toY = newPos / B_MAX;
                    //
                    // 行き所のない駒は強制成り。成らずが選べない駒(歩・角・飛)も
                    // 敵陣に出入りしたら成る (iterateNotBeat と同じ判定)
                    byte nextKoma = (upgrade
                            && (low.getForcedNari(side, toY)
                                || ((!low.narazuOK())
                                    && (low.isTekijin(side, oldY) || low.isTekijin(side, toY)))))
                            ? addSideKoma(addNariKoma(baseKoma), side)
                            : baseKoma;
                    //
                    // 移動する
                    this.moveKoma(nextKoma, oldX, oldY, newPos % B_MAX, newPos / B_MAX);
                    // [高速化] 全ての効きを作らず、玉のマスへの効きだけを調べる
                    if (AllBitboard.isAttacked(this, this.getMyOu(side), 1 - side)) {
                        // 移動したら、そのコマの移動によって王手が掛かった(空き王手になった？)
                        this.setUndo(undo); // hitしたら元に戻す
                        // 次のマスへ――
                        // 移動したら王手掛かったのであれば、どこに移動しても空き王手変わらないので、
                        // AllBitboard.getBitBoardNext(newEffect, newPos)を使った次の移動は見無くて良い
                    } else {
                        // ヒットしたのでこれで終了――
                        // 結果を返す
                        result = Table.changeTeToInt(
                                nextKoma, oldX, oldY, newPos % B_MAX, newPos / B_MAX);
                    }
                }
            }
            if (result != LOS) {
                break;
            }
            koma = pNull; // クリアしておく
            newPos = -1; // クリアしておく
        }
        return result;
    }

    /**
     * 王が移動できるかチェックする
     * 移動できる場合は、この局面テーブルの王を移動する
     * @param koma 王のコマ
     * @param side 手番 (0:先手, 1:後手)
     * @param oldX 王の移動前の x 位置
     * @param oldY 王の移動前の y 位置
     * @param newX 王の移動先の x 位置 (不明の場合は -1)
     * @param newY 王の移動先の y 位置 (不明の場合は -1)
     * @param all 局面テーブルのビットボード
     * @return 王の指し手 (移動できない場合は LOS)
     */
    public int iterateOuteResolve(
            byte koma, int side, int oldX,int oldY,int newX, int newY, AllBitboard all) {
        //
        // 王が移動できるマスクを作る
        long[] space = all.getSpaceBitboard();
        long[] kingBitboard = all.createKomaBitboard(space,this.getSide(),koma,oldX, oldY);
        AllBitboard.notAndBit(kingBitboard, all.getEffect(1 - this.getSide())); // 敵の効きを排除
        //
        // ここより前は検索不要
        int i = (newX == -1) ? -1: (newY * B_MAX + newX);
        i = AllBitboard.getBitBoardNext(kingBitboard, i);
        if (i < B_MAX * B_MAX) {
            // 実際に移動する
            byte nextKoma = addSideKoma(koma, side);  // 先手後手フラグを立てる
            this.moveKoma(nextKoma, oldX, oldY, i % B_MAX, i/B_MAX); // 移動して
            return Table.changeTeToInt(
                    nextKoma, oldX, oldY, i % B_MAX, i/B_MAX);
        }
        return LOS;
    }

    /**
     * 該当マスへの手ゴマの打ち込みに合法手があるか？
     * 合法手がある場合は、この局面テーブルに打ち込む
     * @param koma コマ (不明の場合は pNull)
     * @param side 手番 (0:先手, 1:後手)
     * @param oldX 打ち込む x 位置
     * @param oldY 打ち込む y 位置
     * @param undo 元に戻すための局面データ
     * @param all 局面テーブルのビットボード (打ち込み用の情報のキャッシュに使う)
     * @return 次の指し手 (無い場合は LOS)
     */
    public int iterateBeat(
            byte koma, int side, int oldX, int oldY,
            long[] undo, AllBitboard all) {
        // 打つ
        // 打ち歩詰めの判定には相手の玉の位置を使う (打ち込みで玉の位置は変わらない)
        int enemyOuX = this.getMyOu(1 - side) % B_MAX;
        int enemyOuY = this.getMyOu(1 - side) / B_MAX;
        // [高速化] 持っている手ゴマの種類と二歩になる筋は、親局面ごとに 1 回だけ求める
        // (ここではまだ打っていないので、この局面テーブルは親局面のまま)
        all.prepareDrop(this, side);
        final int kindNum = all.getDropKindNum();
        final byte lastKoma = getKomaOnly(koma); // 前回打ったコマ (最初は pNull)
        for (int i = 0; i < kindNum; i++) {
            final byte komaOnly = all.getDropKind(i);
            if (komaOnly <= lastKoma) {
                continue; // 前回までに返したコマは飛ばす
            }
            if (Checklist.CHECKLIST[komaOnly].getUchiKinshi(side, oldY)) {
                continue; // 置いてはいけないところに置いていないかチェック
            }
            if ((komaOnly == pP) && all.hasFuFile(oldX)) {
                continue;  // 2歩なので次へ
            }
            //
            //
            //
            // 既に王手のチェックはしている場合で王手の場合、
            // 　⇒打ち込んでいることで回避できるので自王手チェック(空き王手チェック)は不要
            // 既に王手のチェックはしている場合で王手出ない場合、
            //  ⇒新たに打ち込むことで王手になることはないので自王手チェック(空き王手チェック)は不要
            //
            // コマ移動自体は歩以外の場合でもしないといけない
            byte nextKoma = addSideKoma(komaOnly, side);  // 先手後手フラグを立てる
            this.moveKoma(nextKoma, BEAT, BEAT, oldX, oldY);
            if ((komaOnly == pP)
                    && (enemyOuX == oldX)
                    && (enemyOuY == oldY + ((side == 0) ? -1 : +1))) { // 相手の玉の頭に打った
                // checkFuMate は応手が自殺手だったときに undo の局面へ戻すので、
                // 打つ前ではなく「歩を打った後」の局面を渡す
                // (打つ前の局面を渡すと手番が戻り、後手の駒が先手の駒として動かされて誤判定する)
                long[] afterDrop = this.createUndo();
                AllBitboard all2 = new AllBitboard(this); // 移動したのでbitboardを更新する
                boolean fuMate = this.checkFuMate(afterDrop, all2);  // 打ち歩詰めチェック
                this.setUndo(undo); // checkFuMate は局面を動かす (詰みでない場合は打つ前に戻す) ので戻す
                if (fuMate) {
                    continue; // 打ち歩詰めなので次の持ちコマへ
                }
                this.moveKoma(nextKoma, BEAT, BEAT, oldX, oldY); // 打ち直す
            }
            return Table.changeTeToInt(nextKoma, BEAT, BEAT, oldX, oldY);
        }
        return LOS;  // もう打てるコマがないので次へ
    }

    /**
     * 該当マスからの移動に合法手があるか？
     * 合法手がある場合は、この局面テーブルのコマを移動する
     * @param koma コマ (不明の場合は pNull)
     * @param side 手番 (0:先手, 1:後手)
     * @param oldX 移動前の x 位置
     * @param oldY 移動前の y 位置
     * @param newX 移動先の x 位置 (不明の場合は -1)
     * @param newY 移動先の y 位置 (不明の場合は -1)
     * @param undo 元に戻すための局面データ
     * @param all 局面テーブルのビットボード
     * @return 次の指し手 (無い場合は LOS)
     */
    public int iterateNotBeat(
            byte koma, int side, int oldX, int oldY, int newX, int newY,
            long[] undo, AllBitboard all) {
        final byte baseComa = this.getKoma(oldX + oldY*B_MAX);
        if (koma == pNull) {
            koma = baseComa; // 自分のコマなので打てるか確認する
            newX = -1;
            newY = -1;
        }
        Checklist low = Checklist.CHECKLIST[getKomaOnly(koma)];
        boolean upgrade = !low.narenai();  // 成れるコマである
        //
        // 成れるかをチェックする
        if (upgrade // なれるコマである
                && (newX != -1)  // 最初でない
                && (koma == baseComa)  // 移動前と移動後が同じ
                && (!isNariKoma(baseComa)) // 移動前が成っていない
                && (low.isTekijin(side,oldY) // 敵陣から出た
                || low.isTekijin(side, newY))) { // 敵陣に入った
            byte nextKoma = addSideKoma(addNariKoma(koma), side);  // 先手後手フラグを立てる
            this.moveKoma(nextKoma, oldX, oldY, newX, newY);
            return Table.changeTeToInt(nextKoma, oldX, oldY, newX, newY);
        }
        koma = baseComa; // 移動前のコマに戻す
        //
        //
        // [高速化] 移動できるマスは、配列を作らずに AllBitboard の作業領域に入れてもらう
        // (ここではまだ動かしていないので、この局面テーブルは親局面のまま)
        all.prepareMove(this, side);
        final long[] komaBitboard = all.createKomaMove(side, koma, oldX + oldY * B_MAX);
        int pos = (newX == -1)? -1 : newY * B_MAX + newX;
        //
        // 次の手を指す
        int te = LOS;
        while ((pos = AllBitboard.getBitBoardNext(komaBitboard, pos)) < B_MAX * B_MAX) {
            newX = pos % B_MAX;
            newY = pos / B_MAX;
            //
            // newX,newYが確定したので強制成りが必要か見る
            byte nextKoma =
                    upgrade // 成れないなら考慮不要
                            && (low.getForcedNari(side, newY) // 強制なりなら確定
                            || ((!low.narazuOK()) // 成らずOKでなくて敵陣に出たり入ったりした
                            && (low.isTekijin(side, oldY)
                            || low.isTekijin(side, newY))))
                            ?  addNariKoma(koma) : koma;
            nextKoma = addSideKoma(nextKoma, side);  // 先手後手フラグを立てる
            moveKoma(nextKoma, oldX, oldY, newX, newY); // 新しい局面を作る
            //
            // [高速化] 王手されていない局面で玉以外を動かした場合は、
            // 空いたマス(oldX,oldY)を通る直線上の飛び駒だけを見れば良い。
            // 玉を動かした場合は、移動先の玉のマスへの効きだけを調べる。
            boolean selfMate = (getKomaOnly(baseComa) == pK)
                    ? AllBitboard.isAttacked(this, this.getMyOu(side), 1 - side)
                    : this.isDiscoveredCheck(side, oldX, oldY);
            if (selfMate) {
                this.setUndo(undo); // 戻す
                continue; // 空き王手ならばやりなおし
            }
            te = changeTeToInt(nextKoma, oldX, oldY, newX, newY);  // 手を追加する
            break;
        }
        return te;  // もう打てるコマがないので次へ
    }

    /**
     * 入玉勝ちチェック (24 点法)。
     * 31 点以上なら勝ち、24 ～ 30 点なら引き分けで、引き分けは後手の勝ちとして扱う
     * @param side 手番 (0:先手, 1:後手)
     * @param all 局面テーブルのビットボード
     * @return -1:手番側の負け (先手の引き分け)、0:宣言できない、1:手番側の勝ち (31 点以上、または後手の引き分け)
     */
    public int isKingWin(int side, AllBitboard all) {
        final int point = this.getDeclarationPoint(side, all);
        if (point < TableDefine.DECLARE_DRAW_POINT) {
            return 0;
        }
        return ((side != 0) || (TableDefine.DECLARE_WIN_POINT <= point)) ? 1 : -1;
    }

    /** 手番側が宣言できるなら、将棋サーバに送る宣言の文字列を返す (24 点法)
     * @return 31 点以上は STRING_WIN (%KACHI)、24 ～ 30 点は STRING_DRAW (%HIKIWAKE)、宣言できない場合は null
     */
    public String getDeclaration() {
        final int point = this.getDeclarationPoint(this.getSide(), new AllBitboard(this));
        if (TableDefine.DECLARE_WIN_POINT <= point) {
            return STRING_WIN;
        }
        return (TableDefine.DECLARE_DRAW_POINT <= point) ? STRING_DRAW : null;
    }

    /** 入玉宣言の点数を数える
     * @param side 手番 (0:先手, 1:後手)
     * @param all 局面テーブルのビットボード
     * @return 点数。点数以外の条件 (玉が敵陣にいる、王手されていない、敵陣に玉以外のコマが 10 枚以上) を満たさない場合は 0
     */
    private int getDeclarationPoint(int side, AllBitboard all) {
        //
        // 入玉チェック
        int myOuY = this.getMyOu(side) / B_MAX;
        if (!((side == 0 && myOuY <= 2) || (side != 0 && myOuY >= 6))) {
            return 0; // 王が敵陣にいない
        }
        if (all.isKingAttacked(side)) {
            return 0;// 王手を掛けられている
        }
        //
        // 局面上の敵陣のコマを数える
        long[] board = new long[2];
        this.getBitboard(board, side);  // 自サイドのコマ
        AllBitboard.setEnemyAreaMask(board, side);  // 自サイドのコマで敵陣にあるものだけ抽出
        if ((Long.bitCount(board[0]) + Long.bitCount(board[1])) < 10) {  // 数の計測
            return 0; // 王を除く自コマが10枚より少ない
        }
        int pos = -1;
        int value = 0;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            byte koma = this.getKoma(pos);
            byte komaOnly = Table.getKomaOnly(koma);
            if ((komaOnly == TableDefine.pB)
                    || (komaOnly == TableDefine.pR)){
                value += 5; // 大コマは５点
            } else if (komaOnly != TableDefine.pK) { // 王は除く
                value += 1; // 小コマは１点
            }
        }
        // 手持ちの小コマの数を数える
        value += this.getTegoma(TableDefine.pP, side);
        value += this.getTegoma(TableDefine.pL, side);
        value += this.getTegoma(TableDefine.pN, side);
        value += this.getTegoma(TableDefine.pS, side);
        value += this.getTegoma(TableDefine.pG, side);
        //
        // 手持ちの大コマの数を数える
        value += this.getTegoma(TableDefine.pB, side) * 5;
        value += this.getTegoma(TableDefine.pR, side) * 5;
        //
        return value;
    }

    /**
     * 打ち歩詰めチェック(王が動かなかったら前に歩があるので王手確定)
     * @param undo 元に戻すための局面データ (歩を打った後の局面。この局面テーブルと同じ内容であること)
     * @param all 局面テーブルのビットボード
     * @return true:打ち歩詰め, false:打ち歩詰めではない
     */
    public boolean checkFuMate(long[] undo, AllBitboard all) {
        int result = iterateOute(
                pNull, this.getSide(), -1, -1, -1, -1,
                undo, all);
        if (result != LOS) {
            this.setUndo(undo);  // 詰みでないなら移動しているので戻す
            return false;  // 歩詰み
        }
        return true;
    }

    /**
     * 空き王手(開き王手)のチェック。
     * 「移動前に side の玉に王手が掛かっていない」かつ「玉以外のコマが (oldX,oldY) から移動した」
     * 局面でのみ使えます。このとき玉に新たに利きが通るのは、
     * 玉と (oldX,oldY) を結ぶ直線上にいる相手の飛び駒(香・飛・竜・角・馬)だけです。
     * @param side 玉の手番 (0:先手, 1:後手)
     * @param oldX 空いたマスの x 位置
     * @param oldY 空いたマスの y 位置
     * @return 空き王手ならtrue
     */
    public boolean isDiscoveredCheck(int side, int oldX, int oldY) {
        int ou = this.getMyOu(side);
        int ouX = ou % B_MAX;
        int ouY = ou / B_MAX;
        int dx = oldX - ouX;
        int dy = oldY - ouY;
        if ((dx == 0) && (dy == 0)) {
            return false;
        }
        if ((dx != 0) && (dy != 0) && (Math.abs(dx) != Math.abs(dy))) {
            return false; // 直線上に無いので空き王手にはならない
        }
        int sx = Integer.signum(dx);
        int sy = Integer.signum(dy);
        if ((0 <= ou) && (ou < B_MAX * B_MAX)) {
            // 玉から (sx, sy) の向きで最初のコマを、1 マスずつ進まずにビット演算で求める
            final int b = AllBitboard.firstOccupied(this, ou, sx, sy);
            return (0 <= b) && isDiscoveredChecker(this.getKoma(b), side, sx, sy);
        }
        // 玉が盤上にいない場合 (テスト用の局面など) は前と同じく 1 マスずつ進む
        int x = ouX + sx;
        int y = ouY + sy;
        while ((0 <= x) && (x < B_MAX) && (0 <= y) && (y < B_MAX)) {
            byte koma = this.getKoma(x + y * B_MAX);
            if (koma != pNull) {
                return isDiscoveredChecker(koma, side, sx, sy);
            }
            x += sx;
            y += sy;
        }
        return false;
    }

    /** 玉から見て最初のコマが、玉に効いている相手の走りゴマか
     * @param koma 玉から見て最初のコマ
     * @param side 玉の手番 (0:先手, 1:後手)
     * @param sx 玉からの x の向き
     * @param sy 玉からの y の向き
     * @return 玉に効いていれば true
     */
    private static boolean isDiscoveredChecker(byte koma, int side, int sx, int sy) {
        if (isSideKoma(koma) == side) {
            return false; // 自分のコマで遮られている
        }
        int type = koma & 0xF; // 成り情報付きのコマ種別
        byte komaOnly = getKomaOnly(koma);
        if ((sx == 0) || (sy == 0)) {
            // 縦横: 飛・竜、または玉に向かって進む香(成香は除く)
            if (komaOnly == pR) {
                return true;
            }
            // 先手の香は y が減る方向に利く。後手の香は y が増える方向に利く。
            return (type == pL) && (sx == 0) && (sy == ((side == 0) ? -1 : 1));
        }
        // 斜め: 角・馬
        return komaOnly == pB;
    }

    /** 局面を初期化する
     * 初期局面を局面上のデータをクリアして先手番なら後手の持ちコマ、
     * 後手番なら先手の持ちコマにする
     */
    public void clearForCSAProtocol() {
        long[] board = new long[2];
        this.occupiedBoard(board);  // 先手と後手のコピー
        int pos = -1;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            // 局面から消す
            this.setKoma(TableDefine.pNull, pos);
        }
        // 後手にコマを寄せる
        this.setTegoma(TableDefine.pP, 0, 0);
        this.setTegoma(TableDefine.pL, 0, 0);
        this.setTegoma(TableDefine.pN, 0, 0);
        this.setTegoma(TableDefine.pS, 0, 0);
        this.setTegoma(TableDefine.pG, 0, 0);
        this.setTegoma(TableDefine.pB, 0, 0);
        this.setTegoma(TableDefine.pR, 0, 0);
        //
        this.setTegoma(TableDefine.pP, 1, 18);
        this.setTegoma(TableDefine.pL, 1, 4);
        this.setTegoma(TableDefine.pN, 1, 4);
        this.setTegoma(TableDefine.pS, 1, 4);
        this.setTegoma(TableDefine.pG, 1, 4);
        this.setTegoma(TableDefine.pB, 1, 2);
        this.setTegoma(TableDefine.pR, 1, 2);
    }

    /** CSA 状態にする（最後に先手後手が局面に乗っていなかったら適当に乗せる） */
    public void endForCSAProtocol() {
        //
        // 先手後手の王がいるかどうか探す
        boolean senteOu = false;
        boolean goteOu = false;
        long[] board = new long[2];
        this.occupiedBoard(board); // 先手と後手のコピー
        int pos = -1;
        while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
            byte ou = this.getKoma(pos);
            if (ou == TableDefine.pK) {
                senteOu = true;
            } else if (ou == TableDefine.pk) {
                goteOu = true;
            }
        }
        //
        AllBitboard.notBit(board); // ボードを反転させる
        pos = -1;
        if (! senteOu) {
            // 局面上に空があったらそこに置いておく
            pos = AllBitboard.getBitBoardNext(board, pos);
            this.setKoma(TableDefine.pK, pos);
        }
        // 局面上に空があったらそこに置いておく(逆から置くのでbitboardが使えない)
        for (int y = TableDefine.B_MAX - 1; 0 <= y; y--) {
            if (goteOu) {
                break;
            }
            for (int x = TableDefine.B_MAX - 1; 0 <= x; x--) {
                if (goteOu) {
                    break;
                }
                pos = x + y*B_MAX;
                byte koma = this.getKoma(pos);
                if (koma == TableDefine.pNull) {
                    goteOu = true;
                    this.setKoma(TableDefine.pk, pos);
                }
            }
        }
    }
    /**
     * USI形式の手をintの手に変換する。パターンとしては以下がある
     * <ul>
     *   <li>4e5c  : 手の移動</li>
     *   <li>4e5c+ : 手の移動と成り</li>
     *   <li>P*5d : コマを打つ</li>
     * </ul>
     * @param sfn  USI形式の指し手の文字列
     * @return 指し手 (4文字未満の場合は 0)
     */
    public int changeUsiTeToInt(String sfn) {
        Table only = this.clone();
        if (sfn.length() < 4) {
            return 0; // わからん
        }
        // 手番を反転する
        only.setSide(1 - only.getSide());
        //
        int newX = Math.clamp(((byte) sfn.charAt(2)) - '1', 0, TableDefine.B_MAX - 1);
        int newY = Math.clamp(((byte) sfn.charAt(3)) - 'a', 0, TableDefine.B_MAX - 1);
        int oldX;
        int oldY;
        byte koma = TableDefine.getUsiKomaToKoma(sfn.charAt(0));
        if (koma == TableDefine.pNull) {
            oldX = Math.clamp(((byte) sfn.charAt(0)) - '1', 0, TableDefine.B_MAX - 1);
            oldY = Math.clamp(((byte) sfn.charAt(1)) - 'a', 0, TableDefine.B_MAX - 1);
            //
            koma = only.getKoma(oldX + oldY*B_MAX);
            if ((5 <= sfn.length()) && (sfn.charAt(4) == '+')) {
                // 成りがある
                koma = Table.addNariKoma(koma);
            }
        } else {
            // 打つ
            oldX = BEAT;
            oldY = BEAT;
        }
        return changeTeToInt(koma, oldX, oldY, newX, newY);
    }

    /** 局面を左右反転させる
     *
     * @return 左右反転した局面テーブル
     */
    public Table flippingHorizontal() {
        return flippingHorizontal(Table.createNullTable());
    }

    /** 局面を左右反転させる (結果を書き込む局面テーブルを使い回す版)
     *
     * @param newTable 結果を書き込む局面テーブル (この局面テーブル自身は渡せない)
     * @return 左右反転した局面テーブル (newTable そのもの)
     */
    public Table flippingHorizontal(Table newTable) {
        newTable.clearAll();
        //
        newTable.setSide(this.getSide());
        //
        // 先手と後手のコマがあるマスを順に処理する
        long lo = this.occupiedLo();
        long hi = this.occupiedHi();
        while ((lo | hi) != 0) {
            final int pos;
            if (lo != 0) {
                pos = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;  // 最下位ビットを落とす
            } else {
                pos = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            int flipX = B_MAX - (pos % B_MAX) - 1;
            byte koma = this.getKoma(pos);
            newTable.setKoma(koma, flipX + (pos / B_MAX) * B_MAX);
        }
        //
        // 持ちコマはそのまま (先手と後手の持ちコマのビットをまとめてコピーする)
        newTable.vanmen[5] |= this.vanmen[5] & TEGOMA_BITS;
        //
        return newTable;
    }
    /** 局面を上下反転させる
     * 先手と後手のコマ、手ゴマ、手番も入れ替える
     *
     * @return 上下反転した局面テーブル
     */
    public Table flippingVertical() {
        return flippingVertical(Table.createNullTable());
    }

    /** 局面を上下反転させる (結果を書き込む局面テーブルを使い回す版)
     * 先手と後手のコマ、手ゴマ、手番も入れ替える
     *
     * @param newTable 結果を書き込む局面テーブル (この局面テーブル自身は渡せない)
     * @return 上下反転した局面テーブル (newTable そのもの)
     */
    public Table flippingVertical(Table newTable) {
        newTable.clearAll();
        //
        // 上下なので手番も反転
        newTable.setSide(1 - this.getSide());
        //
        // 先手と後手のコマがあるマスを順に処理する
        long lo = this.occupiedLo();
        long hi = this.occupiedHi();
        while ((lo | hi) != 0) {
            final int pos;
            if (lo != 0) {
                pos = Long.numberOfTrailingZeros(lo);
                lo &= lo - 1;  // 最下位ビットを落とす
            } else {
                pos = 64 + Long.numberOfTrailingZeros(hi);
                hi &= hi - 1;
            }
            int flipY = B_MAX - (pos / B_MAX) - 1;
            byte koma = this.getKoma(pos);
            if (koma != 0) {
                koma = addSideKoma(koma,1 - isSideKoma(koma)); // xor で反転
            }
            newTable.setKoma(koma, (pos % B_MAX) + flipY*B_MAX);
        }
        //
        // 先手と後手の持ちコマを入れ替える (それぞれ 24 ビットをまとめてずらす)
        final long tegoma = this.vanmen[5];
        newTable.vanmen[5] |= ((tegoma & TEGOMA_BITS_BLACK) << TEGOMA_SIDE_SHIFT)
                | ((tegoma & TEGOMA_BITS_WHITE) >>> TEGOMA_SIDE_SHIFT);
        //
        return newTable;
    }

    /** 次の局面から指し手を得る
     *
     * @param newTable 移動後の局面テーブル
     * @return 指し手 (変化がない場合は WIN)
     */
    public int getNewTe(Table newTable) {
        // 変化がないときWINにする
        if (this.equals(newTable)) {
            return TableDefine.WIN;
        }
        //
        // 変化点があるところを抽出する
        long[] board = new long[2];
        this.getBitboard(board, this.getSide());  // 現在のbit
        long[] work = new long[2];
        newTable.getBitboard(work, this.getSide());
        AllBitboard.xorBit(board, work); // 反転
        this.getBitboard(work, this.getSide());
        AllBitboard.andBit(board, work); // 移動元の差分を残す
        //
        int pos = AllBitboard.getBitBoardNext(board, -1); // 空白を探す
        int oldY;
        int oldX;
        if (B_MAX * B_MAX <= pos) {  // 移動元がないので打ち込みです
            oldY = BEAT;
            oldX = BEAT;
        } else {
            oldY = pos / B_MAX;
            oldX = pos % B_MAX;
        }
        //
        this.getBitboard(board, this.getSide());  // 現在のbit
        newTable.getBitboard(work, this.getSide());
        AllBitboard.xorBit(board, work); // 反転
        AllBitboard.andBit(board, work); // 移動先の差分を残す
        pos = AllBitboard.getBitBoardNext(board, -1); // 空白を探す
        byte koma = newTable.getKoma(pos);
        int newY = pos / B_MAX;
        int newX = pos % B_MAX;
        return Table.changeTeToInt(koma, oldX, oldY, newX, newY);
    }

    /** 表示用: 次に指す手がない (LOS) 場合の文字列 */
    public final static String LOS_STRING = "-------";
    /** 表示用: 局面に変化がない (WIN) 場合の文字列 */
    public final static String WIN_STRING = "=======";

    /**
     * 表示用の手を取得する
     * @param oldTable 移動前の局面テーブル
     * @return 表示用の手 (漢字の文字列/CSA 形式の文字列)
     */
    public String display(Table oldTable) {
        int te = oldTable.getNewTe(this);
        if (te == TableDefine.LOS) { // 次に指す手がない
            return LOS_STRING; // 定跡エンジンだと指し手がでないのでバーにする
        } else if (te == TableDefine.WIN) { // 次に指す手がない
            return WIN_STRING; // 定跡エンジンだと指し手がでないのでバーにする
        }
        return Table.changeTeIntToKangiString(oldTable, te)
                + "/" + Table.changeTeIntToString(te);
    }

}
