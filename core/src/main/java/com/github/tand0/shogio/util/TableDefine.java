package com.github.tand0.shogio.util;

import com.github.tand0.shogio.engin.EnginePnDnImpl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** テーブル定義 */
public interface TableDefine {

    /** 投了の文字列 */
    String STRING_LOS = "%TORYO";

    /** 勝った場合の文字列 */
    String STRING_WIN = "%KACHI";

    /** 引き分けの文字列 */
    String STRING_DRAW = "%HIKIWAKE";

    /** 入玉宣言で勝ち (%KACHI) になる点数 (24 点法。先手も後手も同じ) */
    int DECLARE_WIN_POINT = 31;

    /** 入玉宣言で引き分け (%HIKIWAKE) になる点数 (24 点法。先手も後手も同じ) */
    int DECLARE_DRAW_POINT = 24;

    /** 学習対象から外す終わり方 (時間切れと反則)。
     * 盤面からは勝敗が分からず、終わり方の行だけで勝敗を決めるのは当てにならないので、学習には使わない
     */
    List<String> STRING_NOT_LEARN = List.of("%TIME_UP", "%+ILLEGAL_ACTION", "%-ILLEGAL_ACTION");

    /** CSA形式ファイル */
    String EXTENSION_CSA = "csa";

    /** 定跡ファイル */
    String EXTENSION_DB = "db";

    /** 空白 */
    byte pNull = 0;
    /** 歩 */
    byte pP = 1; // 歩
    /** 香 */
    byte pL = 2; // 香
    /** 桂馬 */
    byte pN = 3; // 桂
    /** 銀 */
    byte pS = 4; // 銀
    /** 金 */
    byte pG = 5; // 金
    /** 角 */
    byte pB = 6; // 角
    /** 飛車 */
    byte pR = 7; // 飛
    /** 王 */
    byte pK = 8; // 玉
    //

    /** 後手 歩 */
    byte pp = Table.addSideKoma(pP, 1); // 歩

    /** 後手 香車 */
    byte pl = Table.addSideKoma(pL, 1); // 香

    /** 後手 桂馬 */
    byte pn = Table.addSideKoma(pN, 1); // 桂

    /** 後手 銀 */
    byte ps = Table.addSideKoma(pS, 1); // 銀

    /** 後手 角 */
    byte pb = Table.addSideKoma(pB, 1); // 角

    /** 後手 飛車 */
    byte pr = Table.addSideKoma(pR, 1); // 飛

    /** 後手 金 */
    byte pg = Table.addSideKoma(pG, 1); // 金

    /** 後手 玉 */
    byte pk = Table.addSideKoma(pK, 1); // 玉

    /** 升の最大値 */
    int B_MAX = 9;

    /** moveで持ちコマを打った時の oldXY 値 */
    int BEAT = 9;

    /**
     * 勝ったとき。１一空白はteとして置けないので、
     * この値を勝った時のキーとして使う。
     * 主にすでに詰ませている状態の te として使う。
     */
    int WIN = Table.changeTeStringToInt("+0000* ");

    /**
     * 負けたとき、0を負けた時のキーとして使う。
     * 主に合法手が０の時のte として使う。
     */
     int LOS = 0;

    /** 1勝重み */
    long ONE_WIN = 10L;

    /** 1負最小重み */
    long ONE_LOS = 1L;

    /** 棋譜でデータを作るとき、詰みを何手先まで読むか？ */
    int MAX_MATE = 5;

    /**
     * USIの文字をkomaに変換する
     * @param at USIの文字 (大文字は先手、小文字は後手)
     * @return 手番の情報を付けたコマ (分からない場合は pNull)
     */
    static byte getUsiKomaToKoma(char at) {
        return switch (at) {
            // 先手
            case 'P' -> pP;
            case 'L' -> pL;// 香
            case 'N' -> pN;// 桂
            case 'S' -> pS;// 銀
            case 'G' -> pG;// 金
            case 'B' -> pB;// 角
            case 'R' -> pR;// 飛
            case 'K' -> pK;// 玉
            //
            // 後手
            case 'p' -> pp;
            case 'l' -> pl;// 香
            case 'n' -> pn;// 桂
            case 's' -> ps;// 銀
            case 'g' -> pg;// 金
            case 'b' -> pb;// 角
            case 'r' -> pr;// 飛
            case 'k' -> pk;// 玉
            //
            // 分からん
            default -> pNull;
        };
    }

    /** 指定されたデータの出力
     * 拡張子が csa なら棋譜、db なら定跡として読み込む
     *
     * @param file ファイル名
     * @param stream ファイルの入力ストリーム
     * @param eval 読み込んだ手テーブルの追加先
     * @param learn true:学習用にデータを読み込む場合 (時間切れ・反則 (STRING_NOT_LEARN) で終わった棋譜は読み込まない。
     *              勝敗が分からない棋譜は引き分けとして読み込む)、
     *              false:データをとにかく吸出したいとき (アプリで棋譜を開く場合)
     * @param rate 0:レート関係なし、1以上:先手と後手の両方のレートがこの値以下の棋譜は読み込まない
     * @return true:棋譜情報である。 false:定跡情報かそれ以外である
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    static boolean runFile(
            String file, InputStream stream, List<DatabaseTable> eval, boolean learn, int rate)
            throws IOException {
        String extension = getExtension(file);
        //
        if (extension.equals(EXTENSION_CSA)) {
            // ファイル１個分の処理
            TableDefine.runFileCsaStream(eval, learn, stream, rate);
            return true;
        } else if (extension.equals(EXTENSION_DB)) {
            // ファイル１個分の処理
            TableDefine.runFileDbStream(stream, eval);
            return false;
        }
        //
        return false;
    }

    /** 拡張子の取得
     * @param fileName ファイル名
     * @return 拡張子 (拡張子が無い場合は空文字列、ファイル名が null の場合は null)
     */
    static String getExtension(String fileName) {
        if (fileName == null) {
            return null;
        }

        // 最後のドットの位置を取得
        int lastDotPosition = fileName.lastIndexOf(".");
        // ドットが存在し、かつそれが文字列の先頭や末尾でない場合
        if (lastDotPosition != -1 && lastDotPosition < fileName.length() - 1) {
            return fileName.substring(lastDotPosition + 1);
        }
        return ""; // 拡張子がない場合
    }

    /**
     * CSA 形式の局面の 1 行 (P で始まる行) を読み、局面テーブルに反映する
     * (P1～P9: 盤面、P+: 先手の持ち駒、P-: 後手の持ち駒 (残りは後手の持ち駒になる)、PI: 平手)
     * @param nowTable 反映先の局面テーブル (Table.createNullTable() から始める)
     * @param str P で始まる行
     */
    static void readCsaPositionLine(Table nowTable, String str) {
        if (str.length() < 2) {
            return;
        }
        char ch2 = str.charAt(1);
        switch (ch2) {
        case '+':  // P+ 先手の持ち駒
            for (int i = 2; i < str.length() ; i++) {
                char ch3 = str.charAt(i);
                if (ch3 == ' ') {
                    break;
                }
                if (ch3 == '0') {
                    continue;
                }
                i++;
                char ch4 = str.charAt(i);
                byte koma = Table.changeStringToKoma(ch3, ch4);
                // 先手のコマを増やす
                nowTable.setTegoma(
                        koma, 0,
                        nowTable.getTegoma(koma, 0) + 1);
                // 後手のコマを減らす
                nowTable.setTegoma(
                        koma, 1,
                        Math.max(0, nowTable.getTegoma(koma, 1) - 1));
            }
            break;
        case '-':  // P- 後手の持ち駒はチェックしない
            break;
        case 'I':  // PI 平手の初期局面 (駒落ちの指定は読まない)
            nowTable.setUndo(new Table(null, 0).createUndo());
            break;
        default:  // P1～P9
            if (ch2 == '1') {  // P1
                nowTable.clearForCSAProtocol(); // 局面上のものを消す
            }
            str = str + "        "; // エラー防止用に後ろにスペースを付けた
            int y = Math.clamp(ch2 - '1', 0, 8);  // 0～8に変わる
            for (int x = 0;
                 ((x * 3 + 2) < str.length()) && (x < TableDefine.B_MAX);
                 x++) {
                //System.out.println(koma + " x=" + x + " x=" + (x*3+2));
                int side = str.charAt(x * 3 + 2) == '+' ? 0 : 1;
                char char1 = str.charAt(x * 3 + 3);
                char char2 = str.charAt(x * 3 + 4);
                byte koma = Table.changeStringToKoma(char1, char2);
                if (koma == TableDefine.pNull) {
                    continue;
                }
                koma = Table.addSideKoma(koma, side);  // コマに先手後手情報を追加
                nowTable.setKoma(koma, (8 - x) + y * B_MAX);
                if ((koma == TableDefine.pK) || (koma == TableDefine.pk)) {
                    continue;  // 王は持ち駒にはない
                }
                // 後手から１枚取って置く
                nowTable.setTegoma(
                        koma, 1,
                        Math.max(0, nowTable.getTegoma(koma, 1) - 1));
            }
            break;
        }
    }

    /**
     * ファイルストリーム全体の処理 (CSA 形式の棋譜)
     * @param eval 読み込んだ手テーブルの追加先
     * @param learn true:学習用にデータを読み込む場合 (時間切れ・反則 (STRING_NOT_LEARN) で終わった棋譜は読み込まない。
     *              勝敗が分からない棋譜は引き分けとして読み込む)、
     *              false:データをとにかく吸出したいとき (アプリで棋譜を開く場合)
     * @param is ファイルの入力ストリーム
     * @param rate 0:レート関係なし、1以上:先手と後手の両方のレートがこの値以下の棋譜は読み込まない
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    static void runFileCsaStream(
            List<DatabaseTable> eval, boolean learn, InputStream is, int rate)
            throws IOException {
        int sameSum = 0;
        ArrayDeque<Table> nextList = new ArrayDeque<>();
        // 棋譜の終わり方 (%TORYO など。無い場合は null)
        String endCommand = null;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String str;
            float blackRate = 0.0f;
            float whiteRate = 0.0f;
            // 最初の局面
            Table nowTable = Table.createNullTable();
            while ((str = br.readLine()) != null) {
                if (str.isEmpty()) {
                    continue;
                }
                boolean bleakFlag = false;
                char ch = str.charAt(0);
                switch (ch) {
                    case 'V':
                    case '$':
                    case 'T':
                    case 'N':
                    case '\u0000':
                        break; // 使わないメッセージ群
                    case '%':
                        // %TIME_UP
                        // %SENNICHITE
                        // %TORYO
                        // %KACHI
                        // %HIKIWAKE
                        endCommand = str.trim();
                        bleakFlag = true;
                        break;
                    case '\'':
                        if (str.startsWith("'black_rate:")) {
                            blackRate = getRate(str);
                        } else if (str.startsWith("'white_rate:")) {
                            whiteRate = getRate(str);
                        }
                        // 他はコメントになります
                        break;
                    case '+':
                    case '-':
                        int te = Table.changeTeStringToInt(str);
                        if (te == 0) {
                            // CSAで初期の表で最後に先手後手を示したパターン
                            if (ch == '+') {
                                nowTable.setSide(0);  //先手
                            } else {
                                nowTable.setSide(1);  //後手
                            }
                            nowTable.endForCSAProtocol();
                            nextList.addLast(nowTable.clone());
                        } else {
                            // 定跡を打たれたパターン
                            nowTable = new Table(nowTable, te);
                            nextList.addLast(nowTable.clone());  // 打った手を保存
                        }
                        break;
                    case 'P':
                        readCsaPositionLine(nowTable, str);
                        break;
                    default:
                        bleakFlag = true;
                        System.out.println("unkown=(" + str + ")");
                        break;
                }
                if (bleakFlag) {
                    break;
                }
            }
            // レートフィルタ
            if ((rate != 0) && (blackRate <= rate) && (whiteRate <= rate)) {
                // rate が指定されている場合で、
                // かつ、先後両方ともが rate が指定値以下の時は ignore する
                return;
            }
            // 時間切れや反則で終わった棋譜は学習しない (アプリで棋譜を開く場合 (learn = false) は読み込む)
            if (learn && (endCommand != null) && STRING_NOT_LEARN.contains(endCommand)) {
                return;
            }
        }
        //
        // 勝敗判定：
        int winLos = -1; // -1:引き分け、0先手勝ち、1:後手勝ち
        // 入玉と勝ち負けチェック
        Table last = nextList.getLast();
        int side = last.getSide();
        int te = LOS;
        final long[] memento = last.createUndo(); // cloneを作って戻せるようにする
        AllBitboard all = new AllBitboard(last);
        te = last.iterate(te, memento, all);
        last.setUndo(memento); // 元に戻す
        // side は最後の局面の手番。iterate() は手番側から見た結果を返す
        if (te == LOS) {
            winLos = 1 - side;  // 手番側が詰んでいる (合法手が無い) ので、相手の勝ち
        } else if (te == WIN) {
            winLos = side;      // 手番側が玉を取れる、または入玉宣言できるので、手番側の勝ち
        } else if ((endCommand != null) && endCommand.startsWith(STRING_LOS)) {
            winLos = 1 - side;  // 手番側が投了した (%TORYO) ので、相手の勝ち
        } else if ((endCommand != null) && endCommand.startsWith(STRING_WIN)) {
            winLos = side;      // 手番側が入玉宣言した (%KACHI) ので、手番側の勝ち
        } else if ((endCommand != null) && endCommand.startsWith(STRING_DRAW)) {
            winLos = 1;         // 引き分けを宣言した (%HIKIWAKE)。引き分けは後手の勝ちとして扱う
        } else {
            if ((!learn) && (rate != 0)) {
                // 学習モードでない、かつ、rateも0でない
                // 学習せず skip
                return;
            }
        }
        long winRemain = (winLos == -1) ? ONE_LOS : (winLos == 0) ? ONE_WIN : ONE_LOS;
        long losRemain = (winLos == -1) ? ONE_LOS : (winLos == 0) ? ONE_LOS : ONE_WIN;
        //
        // 詰みチェックをして、詰んでいる場合は消していく
        // 後ろの局面から順に作るので、先頭に足していく (ArrayList の先頭に足すと毎回ずらすので、ArrayDeque に溜めてから移す)
        final ArrayDeque<DatabaseTable> front = new ArrayDeque<>();
        eval.clear();
        Table pre = null;
        long winMate = (winLos == -1) ? ONE_LOS : (winLos == 0) ? 1 : 0;
        long losMate = (winLos == -1) ? ONE_LOS : (winLos == 0) ? 0 : 1;
        // 引き分けのときは詰みを読みに行かなくて良い。
        // 投了 (%TORYO) や入玉宣言 (%KACHI) で終わった対局も読まない
        // (最後の局面が詰んでいるとは限らず、打ち切りの無い詰み探索がとても長くかかるため)。
        // 詰みを読むのは、盤面で勝敗が決まった (詰んでいる、玉を取れる、入玉宣言できる) 対局だけ
        final boolean endedByBoard = (te == LOS) || (te == WIN);
        boolean notMate = (winLos == -1) || !endedByBoard;
        int max = 0;

        EnginePnDnImpl EMI = new EnginePnDnImpl() {
            /** 探索を終了するべきか？
             * @return 常に false (最後まで探索する)
             */
            @Override
            public boolean isEnd() {
                return false;
            }
        };
        for (Iterator<Table> it = nextList.descendingIterator();
             it.hasNext(); max++) {
            Table now = it.next();
            if (notMate) {
                front.addFirst(new DatabaseTable(now, winRemain, losRemain));
            } else if (pre == null) {  // 1手前は詰みにならないはず
                PnDnTable target = EMI.createNow(now);
                if (target != null) {
                    // 詰み手順がある
                    front.addFirst(new DatabaseTable(now, winMate, losMate));
                } else {
                    pre = now;
                }
            } else {  // 2手前は詰みになるパターンがある
                // MAX_MATE手目まではチェックするがそれ以上はみない
                //   ＜ 時間掛かりすぎるので。じっくり削除したいが…
                PnDnTable target = (MAX_MATE <= max) ? null : EMI.createNow(now);
                if (target != null) {
                    front.addFirst(new DatabaseTable(pre, winMate, losMate));
                    front.addFirst(new DatabaseTable(now, winMate, losMate));
                    pre = null;
                } else {
                    // 詰みがない
                    front.addFirst(new DatabaseTable(pre, winRemain, losRemain));
                    pre = null;
                    front.addFirst(new DatabaseTable(now, winRemain, losRemain));
                    notMate = true;
                }
            }
        }
        //
        // 残処理
        if (pre != null) {
            front.addFirst(new DatabaseTable(pre, winRemain, losRemain));
        }
        eval.addAll(front);
        //
        if (winLos == -1) {
            return; // 引き分けの場合、以降のチェックはしない
        }
        //
        // 盤面が同じ局面がある場合、以降の勝率を下げる
        // 詰み手順の局面 (勝ち確定の (1, 0) / (0, 1)) は対象外。
        // ※ 以前は win == 1 || los == 1 で詰みの局面を見分けていたが、ONE_LOS = 1 になってからは
        //    通常の局面 ((ONE_WIN, ONE_LOS) / (ONE_LOS, ONE_WIN)) もこれに当たり、
        //    最初の局面で必ず抜けてしまって、この処理が一度も動いていなかった。
        //    詰みの局面は片方が 0 なので、0 かどうかで見分ける
        DatabaseTable x;
        int i = 0;
        for ( ; i < eval.size(); i++) {
            x = eval.get(i);
            if ((x.win == 0) || (x.los == 0)) {
                break;  // ここから先は詰み手順
            }
            for (int j = i + 1; j < eval.size(); j++) {
                DatabaseTable y = eval.get(j);
                if ((y.win == 0) || (y.los == 0)) {
                    break;  // ここから先は詰み手順
                }
                if (x.table.equalsTableOnly(y.table)) {
                    //
                    // まずはコマの増減をチェックする
                    for (byte koma = TableDefine.pR; TableDefine.pP <= koma; koma--) {
                        // 大ゴマから増減チェックする
                        int target = y.table.getTegoma(koma, 0)
                                - x.table.getTegoma(koma, 0);
                        if (target != 0) {
                            if (sameSum == 0) {
                                sameSum = target;
                            } else if (((sameSum < 0) && (0 < target))
                                    || ((0 < sameSum) && (target < 0))) {
                                sameSum = 0;
                                break;
                            }
                        }
                    }
                }
                if (sameSum != 0) {
                    break;  // hitしたのでブレークする
                }
            }
            if (sameSum != 0) {
                break;  // hitしたのでブレークする
            }
        }
        if (sameSum == 0) {
            return;  // 同じ盤面でかつ、一方敵にコマが減っているものがなかった
        }
        // hit した場合ここにくる
        //
        // 状況：
        //   sameSum が正のとき、先手のコマが増えた。⇒先手有利
        //   sameSum が負のとき、先手のコマが減った。⇒先手不利
        //
        // やりたいこと:
        // 同一局面で先手勝ち(y.win==ONE_WIN)のとき、先手より有利(0<sameSum)なら、同一局面以前のwin値を下げる
        // 同一局面で先手勝ち(y.win==ONE_WIN)のとき、先手より不利(sameSum<0)なら、同一局面以降のwin値を下げる
        // 同一局面で後手勝ち(y.los==ONE_WIN)のとき、先手より有利(0<sameSum)なら、同一局面以降のlos値を下げる
        // 同一局面で後手勝ち(y.los==ONE_WIN)のとき、先手より不利(sameSum<0)なら、同一局面以前のlos値を下げる
        //
        // isAfter: true なら i より後 (i+1～) を、false なら i 以前 (～i) を下げる。
        // ※ 以前は (winLos == 0) ? 0 < sameSum : 0 > sameSum で、上のコメントと前後が逆になっていた
        boolean isAfter = (winLos == 0) ? sameSum < 0 : 0 < sameSum;
        List<DatabaseTable> evalOld = new ArrayList<>(eval);
        eval.clear();
        for (int j = 0; j < evalOld.size() ; j++) {
            DatabaseTable y = evalOld.get(j);
            if ((y.win == 0) || (y.los == 0)) {
                eval.add(y);  // 詰み手順の局面はそのまま
            } else if ((i + 1 <= j) ^ isAfter) {
                eval.add(y);
            } else {
                long winLong = y.win;
                winLong = 1 < winLong ? winLong - ONE_LOS : winLong;
                long losLong = y.los;
                losLong = 1 < losLong ? losLong - ONE_LOS : losLong;
                eval.add(new DatabaseTable(y.table, winLong, losLong));
            }
        }
    }


    /**
     * レートの文字列を数値に変更する
     * @param str レートの文字列 (例: 'black_rate:名前:3780.0)
     * @return 数値化されたレート (':' が無い場合は 0.0f)
     * @throws NumberFormatException 最後の ':' より後ろが数値でない場合
     */
    static float getRate(String str) {
        // 'black_rate:Kristallweizen-Core2Duo-P7450+81dc9bdb52d04dc20036dbd8313ed055:3780.0
        // 'white_rate:gikou2_1c+4849c06b4665cfdb26a86eaa9439dd53:3300.0
        int index = str.lastIndexOf(':');
        float result = 0.0f;
        if (0 <= index) {
            str = str.substring(index + 1);
            result = Float.parseFloat(str);
        }
        return result;
    }

    /**
     * ファイル一つ分の処理 (sfen 形式の定跡)。
     * @param is ファイルの入力ストリーム
     * @param eval 読み込んだ手テーブルの追加先
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    static void runFileDbStream(InputStream is, List<DatabaseTable> eval) throws IOException {
        //
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            Table table = new Table(null, 0);
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue; // 空文
                }
                char ch = line.charAt(0);
                if ((ch == '#') || (ch == '\uFEFF')) {
                    continue; // コメント
                }
                if (line.contains("sfen")) {
                    table = new Table(line);
                    try {
                        //
                        new TableKey(table); // キーにできるか？
                        //
                    } catch (UnsupportedOperationException e) {
                        return; // 異常終了
                    }
                    //
                    // 定跡は勝ち負けありの５割とする
                    eval.add(new DatabaseTable(table,1000L,1000L));
                    //
                } else {
                    // 指し手チェック
                    runFileDbStream(table, line, eval);
                }
            }
        }
    }

    /**
     * 指し手チェック
     * USI 形式の指し手を順に指して、各局面を追加する
     * @param table 指し始める局面テーブル
     * @param line 空白区切りの USI 形式の指し手
     * @param eval 読み込んだ手テーブルの追加先
     */
    static void runFileDbStream(
            Table table, String line, List<DatabaseTable> eval) {
        for (String word : line.split("\\s+")) {
            if ((word.length() < 4) || word.equals("none")) {
                return; // 終了
            }
            // 手が指される
            int te = table.changeUsiTeToInt(word);
            if (te != 0) {
                table = new Table(table, te);
                try {
                    //
                    new TableKey(table); // キーにできるか？
                    //
                } catch (UnsupportedOperationException e) {
                    return; // 異常終了
                }
                // 定跡は勝ち負けなしの５割とする
                eval.add(new DatabaseTable(table,100L,100L));
            }
        }
    }

    /**
     * eval move のリストを作る
     * 合法手のうちデータベースにあるもので、手番側にとって最も良い手の勝ち数と負け数を返す
     * @param base データベース
     * @param table 局面テーブル
     * @param win 先手勝数 (データが無い場合はこの値を返す)
     * @param los 先手負数 (データが無い場合はこの値を返す)
     * @return 指し手の評価結果
     */
    static EvalMoveResult getEvalMoveList(MainDatabase base, Table table, long win, long los) {
        //
        // 足切り倍率
        final long BORDER = 100;
        //
        List<AbstractTable> childList = table.createChild();
        int side = table.getSide();
        if (childList.isEmpty()) {
            win = side; // 手番が0なら先手が詰み
            los = 1 - side; // 手番が1なら後手が詰み
            return new EvalMoveResult(win, los);
        }
        if (TableDefine.checkWinTeTableList(table, childList)) {
            win = 1 - side; // 手番が先手なら先手勝ち
            los = side; // 手番が後手なら後手勝ち
            return new EvalMoveResult(win, los);
        }
        //
        long maxWinLos = 0;
        List<DatabaseTable> evalList = new ArrayList<>();
        for (AbstractTable addTable : childList) {
            TableKey teTableKey = new TableKey(addTable.table);
            long[] result = base.getData(teTableKey.getKey());
            if (result == null) {
                continue;
            }
            long w = result[0];
            long l = result[1];
            long wl = w + l;
            maxWinLos = Math.max(wl, maxWinLos);
            evalList.add(new DatabaseTable(addTable.table, result[0], result[1]));
        }
        if (evalList.isEmpty()) {
            // データがない場合は元の win/los を返す
            return new EvalMoveResult(win, los);
        }
        //
        // 足切り倍率で除算
        long border = maxWinLos / BORDER;
        DatabaseTable best = null;
        for (DatabaseTable eTable : evalList) {
            long wl = eTable.win + eTable.los;

            // 足切り
            if (wl < border) {
                continue;
            }

            // 最良値探索（Comparable を使わず自前で比較）
            if (best == null || eTable.compareTo(best) < 0) {
                best = eTable;
            }
        }
        if (best != null) {
            win = best.win;
            los = best.los;
        }
        return new EvalMoveResult(win, los);
    }

    /** 勝っているかをチェックする
     * 合法手が 1 つだけで、その局面が元の局面と同じ (WIN) なら勝っている
     * @param parent 元の局面テーブル
     * @param teTableList 手テーブルのリスト (合法手)
     * @return True:勝っている, False:勝っていない
     */
    static boolean checkWinTeTableList(Table parent, List<? extends AbstractTable> teTableList) {
        if (teTableList.size() != 1) {
            return false;
        }
        // getNewTe() は局面が同じ時に WIN を返すので equals() で同等の判定ができる
        // (bitboard を生成しない分速い)
        return parent.equals(teTableList.getFirst().table);
    }
}
