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
     * @param learn true:学習用にデータを読み込む場合(最後勝者が分からないとデータ全捨てします)、
     *              false:データをとにかく吸出したいとき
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
     * ファイルストリーム全体の処理 (CSA 形式の棋譜)
     * @param eval 読み込んだ手テーブルの追加先
     * @param learn true:学習用にデータを読み込む場合(最後勝者が分からないとデータ全捨てします)、
     *              false:データをとにかく吸出したいとき
     * @param is ファイルの入力ストリーム
     * @param rate 0:レート関係なし、1以上:先手と後手の両方のレートがこの値以下の棋譜は読み込まない
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    static void runFileCsaStream(
            List<DatabaseTable> eval, boolean learn, InputStream is, int rate)
            throws IOException {
        int sameSum = 0;
        ArrayDeque<Table> nextList = new ArrayDeque<>();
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
        if (te == LOS) {
            winLos = side;
        } else if (te == WIN) {
            winLos = 1 - side;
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
        eval.clear();
        Table pre = null;
        long winMate = (winLos == -1) ? ONE_LOS : (winLos == 0) ? 1 : 0;
        long losMate = (winLos == -1) ? ONE_LOS : (winLos == 0) ? 0 : 1;
        boolean notMate = winLos == -1; // 引き分けのときは詰みを読みに行かなくて良い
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
                eval.addFirst(new DatabaseTable(now, winRemain, losRemain));
            } else if (pre == null) {  // 1手前は詰みにならないはず
                PnDnTable target = EMI.createNow(now);
                if (target != null) {
                    // 詰み手順がある
                    eval.addFirst(new DatabaseTable(now, winMate, losMate));
                } else {
                    pre = now;
                }
            } else {  // 2手前は詰みになるパターンがある
                // MAX_MATE手目まではチェックするがそれ以上はみない
                //   ＜ 時間掛かりすぎるので。じっくり削除したいが…
                PnDnTable target = (MAX_MATE <= max) ? null : EMI.createNow(now);
                if (target != null) {
                    eval.addFirst(new DatabaseTable(pre, winMate, losMate));
                    eval.addFirst(new DatabaseTable(now, winMate, losMate));
                    pre = null;
                } else {
                    // 詰みがない
                    eval.addFirst(new DatabaseTable(pre, winRemain, losRemain));
                    pre = null;
                    eval.addFirst(new DatabaseTable(now, winRemain, losRemain));
                    notMate = true;
                }
            }
        }
        //
        // 残処理
        if (pre != null) {
            eval.addFirst(new DatabaseTable(pre, winRemain, losRemain));
        }
        //
        if (winLos == -1) {
            return; // 引き分けの場合、以降のチェックはしない
        }
        //
        // 盤面が同じ局面がある場合、以降の勝率を下げる
        DatabaseTable x;
        int i = 0;
        for ( ; i < eval.size(); i++) {
            x = eval.get(i);
            if ((x.win == 1) || (x.los == 1)) {
                break;
            }
            for (int j = i + 1; j < eval.size(); j++) {
                DatabaseTable y = eval.get(j);
                if ((y.win == 1) || (y.los == 1)) {
                    break;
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
        // 同一局面で先手勝ち(y.win==3)のとき、先手より有利(0<sameSum)なら、同一局面以前のwin値を下げる
        // 同一局面で先手勝ち(y.win==3)のとき、先手より不利(sameSum<0)なら、同一局面以降のwin値を下げる
        // 同一局面で後手勝ち(y.los==3)のとき、先手より有利(0<sameSum)なら、同一局面以降のlos値を下げる
        // 同一局面で後手勝ち(y.los==3)のとき、先手より不利(sameSum<0)なら、同一局面以前のlos値を下げる
        boolean isAfter = (winLos == 0) ? 0 < sameSum : 0 > sameSum;
        List<DatabaseTable> evalOld = new ArrayList<>(eval);
        eval.clear();
        for (int j = 0; j < evalOld.size() ; j++) {
            DatabaseTable y = evalOld.get(j);
            if ((y.win == 1) || (y.los == 1)) {
                eval.add(y);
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
     * bad move のリストを作る
     * データベースに無い合法手のうち、ただで取られるコマがあるものを悪手の候補にする
     * @param base データベース
     * @param table 局面テーブル
     * @return 悪手の学習用の結果 (詰んでいる、または詰ませている場合は null)
     */
    static BadMoveResult getBadMoveList(MainDatabase base, Table table) {
        int side = table.getSide(); // 0:先手、1:後手
        List<AbstractTable> addTableList = table.createChild();
        if (addTableList.isEmpty()) {
            // 詰んでいる
            return null;
        }
        if (TableDefine.checkWinTeTableList(table, addTableList)) {
            // 詰ませている
            return null;
        }
        //
        // 合法手が詰みでも詰まされてもない
        List<AbstractTable> badAddTableList = new ArrayList<>();
        //
        float targetBadRate = side == 0 ? Float.MAX_VALUE : Float.MIN_VALUE;
        boolean hitFlag = false;
        for (AbstractTable addTable : addTableList) {
            TableKey baseTableKey = new TableKey(addTable.table);
            long[] result = base.getData(baseTableKey.getKey());
            if (result != null) {
                // データベースに存在する場合
                long baseWin = result[0];
                long baseLos = result[1];
                float baseRate = DatabaseTable.getWinLosToRate(baseWin, baseLos);
                if ((baseRate <= 0.001f) || (0.999 <= baseRate)) {
                    continue; // 上限に近いものは他さしても同じようなものなので無視する
                }
                hitFlag = true;
                targetBadRate = (side == 0)
                        ? Math.min(baseRate,targetBadRate) // 先手の場合、先手最低勝率を探す
                        : Math.max(baseRate,targetBadRate); // 後手の場合、先手最高勝率を探す
            } else {
                // データベースに存在しない場合は加算候補
                if (checkFreeKoma(addTable.table)) {
                    // ただで取られるコマがあるなら加算する
                    badAddTableList.add(addTable);
                }
            }
        }
        if (! hitFlag) { // データベースに参考となる評価値が一つもない
            badAddTableList.clear(); // 学習しなくて良い
        }
        float rate = 2.0f;
        if (side == 0) {
            // 先手の場合、rate=1に近づくほど良い手、0に近づくほど悪手
            // 先手の場合、悪手として rate を 1/2 させたものを学習させる
            targetBadRate = targetBadRate / rate;
        } else {
            // 後手の場合、rate=0に近づくほど良い手、1に近づくほど悪手
            // 後手の場合、悪手として rate を 1/2 せたものを学習させる
            targetBadRate = ((rate - 1.0f)/rate) + (targetBadRate/ rate);
        }
        //
        // rateを適当に win losに変換する
        long targetWin = (long) (10000 * targetBadRate);
        long targetLos = (long) (10000 * (1 - targetBadRate));
        //
        return new BadMoveResult(badAddTableList, targetWin, targetLos);
    }

    /**
     * ただで取られるコマがあるならtrueを返す
     * @param table 局面テーブル
     * @return True: ただで取られるコマがある, False: ただで取られるコマはない
     */
     static boolean checkFreeKoma(Table table) {
         InputGen inputGen = new InputGen();
         inputGen.updateTable(table);
         long[] board = new long[2];
         table.getBitboard(board, 1 - table.getSide());
         int pos = -1;
         while ((pos = AllBitboard.getBitBoardNext(board, pos)) < B_MAX * B_MAX) {
             byte koma = table.getKoma(pos);
             if ((koma == 0) || (0 != Table.isSideKoma(koma))) {
                 continue;
             }
             int x = pos % B_MAX;
             int y = pos / B_MAX;
             float ans = inputGen.get(x, y, InputGen.DANGER_CHANNEL)
                     - inputGen.get(x, y, InputGen.DANGER_CHANNEL + 1);
             if (ans < 0) {
                 return true;
             }
         }
         return false;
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
