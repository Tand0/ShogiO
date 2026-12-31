package com.github.tand0.shogio.util;

import com.github.tand0.shogio.engin.PnDnSearch;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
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

    /** 千日手の文字列 */
    String STRING_REPETITION = "%SENNICHITE";

    /** 連続王手の千日手 (王手をかけた側の反則負け) の結果の行の先頭。
     * 棋譜に % の行は無く、この後ろに「先手の名前 win:後手の名前 lose」のように書いてある */
    String SUMMARY_CHECK_REPETITION = "'summary:oute_sennichite:";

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
            String file, InputStream stream, List<DatabaseInfo> eval, boolean learn, int rate)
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

    /** 盤上と持ち駒を合わせた駒の枚数の上限 (玉も含める) */
    int MAX_KOMA_NUM = 40;

    /** 棋譜ファイルの入力ストリームを開く関数 (アプリでは ContentResolver から開く) */
    @FunctionalInterface
    interface KifuOpener {
        /** 入力ストリームを開く
         * @return 入力ストリーム (開けない場合は null でも良い)
         * @throws IOException 開けない場合
         */
        InputStream open() throws IOException;
    }

    /** アプリで開いた棋譜・定跡ファイルの読み込み結果
     * @param tables 読み込んだ局面 (読み込めなかった場合は null)
     * @param message ログに出す文字列
     */
    record KifuLoadResult(List<TableInfo> tables, String message) {
        /** 読み込めたか
         * @return true:読み込めた
         */
        public boolean isOk() {
            return tables != null;
        }
    }

    /**
     * アプリで選んだ棋譜 (csa) か定跡 (db) のファイルを読み込む (MainActivity.readFromUriAsync() から使う)。
     * 読み込んだ局面の中に、TableKey にできない局面 (駒の数が多すぎるなど) が 1 つでもあれば、読み込めなかったことにする
     * (駒が全部で 41 枚以上ある局面も読み込めなかったことにする。TableKey は 41 枚目からを例外にせずに無視するため)
     * (定跡の sfen の局面も同じ。学習用の読み込みと違って、そこまでで止めずに Load NG にする)
     * @param fileName ファイル名 (拡張子で csa か db かを決める)
     * @param source ログに出すファイルの場所 (アプリでは URI)
     * @param opener 入力ストリームを開く関数
     * @return 読み込み結果
     */
    static KifuLoadResult loadKifu(String fileName, String source, KifuOpener opener) {
        final String extension = getExtension(fileName);
        if ((!EXTENSION_CSA.equals(extension)) && (!EXTENSION_DB.equals(extension))) {
            return new KifuLoadResult(null, "extension error uri=" + source + " ext=" + extension);
        }
        try (InputStream is = opener.open()) {
            if (is == null) {
                return new KifuLoadResult(null, "Load NG e=cannot open uri=" + source);
            }
            final List<DatabaseInfo> eval = new ArrayList<>();
            if (EXTENSION_CSA.equals(extension)) {
                runFileCsaStream(eval, false, is, 0);
            } else {
                runFileDbStream(is, eval, true);
            }
            // TableKey にできない局面があれば読み込めなかったことにする
            for (int i = 0; i < eval.size(); i++) {
                final Table table = eval.get(i).table;
                // TableKey は 41 枚目からの駒を例外にせずに無視するので、枚数はここで確かめる
                final int komaNum = Long.bitCount(table.occupiedLo()) + Long.bitCount(table.occupiedHi())
                        + table.getTegomaNum(0) + table.getTegomaNum(1);
                if (MAX_KOMA_NUM < komaNum) {
                    return new KifuLoadResult(null,
                            "Load NG e=TableKey error index=" + i + " koma=" + komaNum + " (max " + MAX_KOMA_NUM + ")");
                }
                try {
                    new TableKey(table);
                } catch (RuntimeException e) {
                    return new KifuLoadResult(null, "Load NG e=TableKey error index=" + i + " " + e.getMessage());
                }
            }
            final List<TableInfo> tables = new ArrayList<>(eval);
            return new KifuLoadResult(tables, "Load OK size=" + tables.size());
        } catch (Exception e) {
            return new KifuLoadResult(null, "Load NG e=" + e.getMessage());
        }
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
                if (str.length() <= i) {
                    break;  // 駒の名前が途中で切れている
                }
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
            str = str + " ".repeat(TableDefine.B_MAX * 3); // 行が短くても読めるように、後ろにスペースを付けた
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
     * 棋譜の結果の行 ('summary:終わり方:先手の名前 win:後手の名前 lose) から、勝った側を読む
     * @param line 結果の行
     * @return -1:勝敗が書いていない、0:先手の勝ち、1:後手の勝ち
     */
    private static int summaryWinner(String line) {
        final String[] split = line.trim().split(":");
        if (split.length < 4) {
            return -1;
        }
        final String black = split[split.length - 2];
        final String white = split[split.length - 1];
        if (black.endsWith(" win") && white.endsWith(" lose")) {
            return 0;
        }
        return (black.endsWith(" lose") && white.endsWith(" win")) ? 1 : -1;
    }

    /**
     * ファイルストリーム全体の処理 (CSA 形式の棋譜)。
     * 引き分け (%HIKIWAKE) と千日手 (%SENNICHITE) は、後手の勝ちとして読み込む
     * @param eval 読み込んだ手テーブルの追加先
     * @param learn true:学習用にデータを読み込む場合 (時間切れ・反則 (STRING_NOT_LEARN) で終わった棋譜は読み込まない。
     *              勝敗が分からない棋譜は引き分けとして読み込む)、
     *              false:データをとにかく吸出したいとき (アプリで棋譜を開く場合)
     * @param is ファイルの入力ストリーム
     * @param rate 0:レート関係なし、1以上:先手と後手の両方のレートがこの値以下の棋譜は読み込まない
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    static void runFileCsaStream(
            List<DatabaseInfo> eval, boolean learn, InputStream is, int rate)
            throws IOException {
        runFileCsaStream(eval, learn, is, rate, MAX_MATE);
    }

    /**
     * ファイルストリーム全体の処理 (CSA 形式の棋譜)。詰みを調べる局面の数を指定する (測るとき用)
     * @param eval 読み込んだ手テーブルの追加先
     * @param learn runFileCsaStream(List, boolean, InputStream, int) と同じ
     * @param is ファイルの入力ストリーム
     * @param rate runFileCsaStream(List, boolean, InputStream, int) と同じ
     * @param maxMate 終わりの局面から、何局面さかのぼって詰みを調べるか (ふだんは MAX_MATE)
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    static void runFileCsaStream(
            List<DatabaseInfo> eval, boolean learn, InputStream is, int rate, int maxMate)
            throws IOException {
        ArrayDeque<Table> nextList = new ArrayDeque<>();
        // 棋譜の終わり方 (%TORYO など。無い場合は null)
        String endCommand = null;
        // 連続王手の千日手で勝った側 (-1:連続王手の千日手ではない、0:先手、1:後手)
        int checkRepetitionWinner = -1;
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
                        } else if (str.startsWith(SUMMARY_CHECK_REPETITION)) {
                            checkRepetitionWinner = summaryWinner(str);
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
        final boolean repetition = (endCommand != null) && endCommand.startsWith(STRING_REPETITION);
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
        } else if (repetition) {
            winLos = 1;         // 千日手 (%SENNICHITE)。引き分けと同じく、後手の勝ちとして扱う
        } else if (checkRepetitionWinner != -1) {
            winLos = checkRepetitionWinner;  // 連続王手の千日手は、棋譜に書いてある勝敗にする
        } else {
            if ((!learn) && (rate != 0)) {
                // 学習モードでない、かつ、rateも0でない
                // 学習せず skip
                return;
            }
        }
        // 棋譜には 27 点法などで指した対局もあるので、終局の時点で 24 点法の宣言ができるなら、
        // さかのぼって、宣言できるようになった局面を探す (無ければ局面の数)
        final List<Table> tables = new ArrayList<>(nextList);
        final int lastIndex = tables.size() - 1;
        int declareFrom = tables.size();
        final int lastWinner = declarationWinner(last);  // 最後の局面の手番側が宣言できるときの勝者
        if (lastWinner != -1) {
            declareFrom = declarationStart(tables, lastIndex, lastWinner);
        } else if (0 < lastIndex) {
            // 最後に指した側が、指す前に宣言できた場合。実際の勝敗と違うときは、実際の勝敗を優先する
            // (先手の 24 ～ 30 点は引き分けなので、宣言せずに指し続けて勝つことがある)。
            // 千日手は、宣言していればその前に終わっていたので、宣言できた側の勝ちを優先する
            final int winner = declarationWinner(tables.get(lastIndex - 1));
            if ((winner != -1) && ((winLos == -1) || (winLos == winner) || repetition)) {
                winLos = winner;
                declareFrom = declarationStart(tables, lastIndex - 1, winner);
            }
        }
        long winRemain = (winLos == -1) ? ONE_LOS : (winLos == 0) ? ONE_WIN : ONE_LOS;
        long losRemain = (winLos == -1) ? ONE_LOS : (winLos == 0) ? ONE_LOS : ONE_WIN;
        //
        // 詰みチェックをして、詰んでいる場合は消していく
        // 後ろの局面から順に作るので、先頭に足していく (ArrayList の先頭に足すと毎回ずらすので、ArrayDeque に溜めてから移す)
        final ArrayDeque<DatabaseInfo> front = new ArrayDeque<>();
        eval.clear();
        Table pre = null;
        long winMate = (winLos == -1) ? ONE_LOS : (winLos == 0) ? 1 : 0;
        long losMate = (winLos == -1) ? ONE_LOS : (winLos == 0) ? 0 : 1;
        // 引き分けのときは詰みを読みに行かなくて良い。
        // 投了 (%TORYO) や入玉宣言 (%KACHI) で終わった対局も読まない
        // (最後の局面が詰んでいるとは限らず、打ち切りの無い詰み探索がとても長くかかるため)。
        // 詰みを読むのは、盤面で勝敗が決まった (詰んでいる、玉を取れる) 対局だけ。
        // 最後の局面で入玉宣言できる対局は、宣言できるようになった局面から後ろだけを消し、その手前の詰みは読まない
        final boolean endedByBoard = ((te == LOS) || (te == WIN)) && (lastWinner == -1);
        boolean notMate = (winLos == -1) || !endedByBoard;
        int max = 0;

        PnDnSearch EMI = new PnDnSearch() {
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
            if (declareFrom <= lastIndex - max) {
                // 24 点法なら対局が終わっていた局面: 詰みと同じ扱いにする
                front.addFirst(new DatabaseInfo(now, winMate, losMate));
            } else if (notMate) {
                front.addFirst(new DatabaseInfo(now, winRemain, losRemain));
            } else if (pre == null) {  // 1手前は詰みにならないはず
                PnDnInfo target = EMI.createNow(now);
                if (target != null) {
                    // 詰み手順がある
                    front.addFirst(new DatabaseInfo(now, winMate, losMate));
                } else {
                    pre = now;
                }
            } else {  // 2手前は詰みになるパターンがある
                // MAX_MATE手目まではチェックするがそれ以上はみない
                //   ＜ 時間掛かりすぎるので。じっくり削除したいが…
                PnDnInfo target = (maxMate <= max) ? null : EMI.createNow(now);
                if (target != null) {
                    front.addFirst(new DatabaseInfo(pre, winMate, losMate));
                    front.addFirst(new DatabaseInfo(now, winMate, losMate));
                    pre = null;
                } else {
                    // 詰みがない
                    front.addFirst(new DatabaseInfo(pre, winRemain, losRemain));
                    pre = null;
                    front.addFirst(new DatabaseInfo(now, winRemain, losRemain));
                    notMate = true;
                }
            }
        }
        //
        // 残処理
        if (pre != null) {
            front.addFirst(new DatabaseInfo(pre, winRemain, losRemain));
        }
        eval.addAll(front);
        //
        if ((winLos == -1) || repetition || ((endCommand != null) && endCommand.startsWith(STRING_DRAW))) {
            return; // 引き分け (%HIKIWAKE と %SENNICHITE を含む) の場合、以降のチェックはしない
        }
        //
        // 打開を促すため、勝った側の駒の並びが前と同じに戻った場合、その間の局面の勝ち数を下げる。
        // (以前は千日手を避けるため、盤面全体が同じ局面で駒の増減を見て下げていた)
        //
        // 勝った側 (winLos) について、同じ手番の 2 つの局面 i < j で、勝った側の盤上の駒
        // (種類・成り・位置) が完全に一致する (相手の駒と持ち駒は比べない) 場合、
        // i より後から j まで (i+1 ～ j) の局面の、勝った側の数を ONE_LOS だけ下げる。
        // 同じ局面が何度一致しても、下げるのは 1 局面につき 1 回だけ。
        // 負けた側の数と、詰み手順の局面 (片方が 0) はそのまま。
        final int n = eval.size();
        int end = 0;  // 詰み手順の手前まで
        while ((end < n) && (eval.get(end).win != 0) && (eval.get(end).los != 0)) {
            end++;
        }
        // 勝った側の駒の並びを先に作り、ハッシュが同じときだけ中身を比べる
        final byte[][] boards = new byte[end][];
        final int[] hashes = new int[end];
        for (int k = 0; k < end; k++) {
            boards[k] = eval.get(k).table.getSideBoard(winLos);
            hashes[k] = Arrays.hashCode(boards[k]);
        }
        final boolean[] lower = new boolean[n];
        boolean hit = false;
        for (int i = 0; i < end; i++) {
            for (int j = i + 2; j < end; j += 2) {  // 同じ手番の局面だけ比べる
                if ((hashes[i] == hashes[j]) && (eval.get(i).table.getSide() == eval.get(j).table.getSide())
                        && Arrays.equals(boards[i], boards[j])) {
                    for (int k = i + 1; k <= j; k++) {
                        lower[k] = true;
                    }
                    hit = true;
                }
            }
        }
        if (!hit) {
            return;
        }
        for (int k = 0; k < end; k++) {
            if (!lower[k]) {
                continue;
            }
            final DatabaseInfo y = eval.get(k);
            long winLong = y.win;
            long losLong = y.los;
            if (winLos == 0) {
                winLong = 1 < winLong ? winLong - ONE_LOS : winLong;
            } else {
                losLong = 1 < losLong ? losLong - ONE_LOS : losLong;
            }
            eval.set(k, new DatabaseInfo(y.table, winLong, losLong));
        }
    }


    /**
     * 手番側が 24 点法の入玉宣言をできるときの勝者
     * @param table 局面
     * @return -1:宣言できない、0:先手の勝ち、1:後手の勝ち (引き分けを含む)
     */
    static int declarationWinner(Table table) {
        final int side = table.getSide();
        final AllBitboard all = new AllBitboard(table);
        if (all.isKingAttacked(1 - side)) {
            return -1;  // 相手の玉を取れる局面は、入玉宣言では決まらない
        }
        final int result = table.isKingWin(side, all);
        return (result == 0) ? -1 : (0 < result) ? side : (1 - side);
    }

    /**
     * 24 点法の宣言が続けてできる局面を、同じ手番の局面だけをたどってさかのぼる
     * @param tables 対局の局面 (指した順)
     * @param index 宣言できる局面の番号
     * @param winner index の局面で宣言したときの勝者 (declarationWinner() の値)
     * @return 続けて宣言できる局面のうち、一番前の番号
     */
    static int declarationStart(List<Table> tables, int index, int winner) {
        int from = index;
        while ((2 <= from) && (declarationWinner(tables.get(from - 2)) == winner)) {
            from -= 2;
        }
        return from;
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
    static void runFileDbStream(InputStream is, List<DatabaseInfo> eval) throws IOException {
        runFileDbStream(is, eval, false);
    }

    /**
     * ファイル一つ分の処理 (sfen 形式の定跡)。
     * @param is ファイルの入力ストリーム
     * @param eval 読み込んだ手テーブルの追加先
     * @param strict true:TableKey にできない sfen の局面があれば IOException にする、
     *               false:そこで読み込みをやめる (それまでに読んだ局面は残す)
     * @throws IOException ファイルの読み込みに失敗した場合 (strict のときは TableKey にできない局面があった場合も)
     */
    static void runFileDbStream(InputStream is, List<DatabaseInfo> eval, boolean strict) throws IOException {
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
                        if (strict) {
                            throw new IOException("TableKey error sfen=" + line + " " + e.getMessage(), e);
                        }
                        return; // 異常終了
                    }
                    //
                    // 定跡は勝ち負けありの５割とする
                    // (合計 52。app.border = 50 を超えないと、A002DBSmall でアプリの定跡から外れる)
                    eval.add(new DatabaseInfo(table,ONE_LOS*26,ONE_LOS*26));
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
            Table table, String line, List<DatabaseInfo> eval) {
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
                eval.add(new DatabaseInfo(table,100L,100L));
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
        List<TableInfo> childList = table.createChild();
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
        List<DatabaseInfo> evalList = new ArrayList<>();
        for (TableInfo addTable : childList) {
            TableKey teTableKey = new TableKey(addTable.table);
            long[] result = base.getData(teTableKey.getKey());
            if (result == null) {
                continue;
            }
            long w = result[0];
            long l = result[1];
            long wl = w + l;
            maxWinLos = Math.max(wl, maxWinLos);
            evalList.add(new DatabaseInfo(addTable.table, result[0], result[1]));
        }
        if (evalList.isEmpty()) {
            // データがない場合は元の win/los を返す
            return new EvalMoveResult(win, los);
        }
        //
        // 足切り倍率で除算
        long border = maxWinLos / BORDER;
        DatabaseInfo best = null;
        for (DatabaseInfo eTable : evalList) {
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
    static boolean checkWinTeTableList(Table parent, List<? extends TableInfo> teTableList) {
        if (teTableList.size() != 1) {
            return false;
        }
        // getNewTe() は局面が同じ時に WIN を返すので equals() で同等の判定ができる
        // (bitboard を生成しない分速い)
        return parent.equals(teTableList.getFirst().table);
    }
}
