package com.github.tand0.shogio.usi;

import java.util.Map;

/**
 * CSA と USI の指し手を相互に変換するための盤面。
 * <p>
 * CSA の指し手 ({@code +7776FU}) は動かした後の駒の種類を持ち、
 * USI の指し手 ({@code 7g7f}) は成るかどうか ({@code +}) だけを持つ。
 * 変換には動かす駒の種類が要るので、盤面を追いかける。
 * USI の position コマンドに渡す SFEN も作る。
 */
public final class CsaBoard {
    /** 成る前の駒 (持ち駒にできる駒) の CSA の名前。持ち駒の添字の順 */
    static final String[] BASE = {"FU", "KY", "KE", "GI", "KI", "KA", "HI"};

    /** 成る前の駒の USI (SFEN) の文字。BASE と同じ順 */
    static final char[] BASE_USI = {'P', 'L', 'N', 'S', 'G', 'B', 'R'};

    /** SFEN で持ち駒を書く順 (飛、角、金、銀、桂、香、歩)。BASE の添字 */
    private static final int[] SFEN_HAND_ORDER = {6, 5, 4, 3, 2, 1, 0};

    /** 成った駒 → 成る前の駒 */
    private static final Map<String, String> DEMOTE = Map.of(
            "TO", "FU", "NY", "KY", "NK", "KE", "NG", "GI", "UM", "KA", "RY", "HI");

    /** 成る前の駒 → 成った駒 */
    private static final Map<String, String> PROMOTE = Map.of(
            "FU", "TO", "KY", "NY", "KE", "NK", "GI", "NG", "KA", "UM", "HI", "RY");

    /** 盤面 [筋 1～9][段 1～9]。{@code +FU} のように先後と駒の名前、空きは null */
    private final String[][] board = new String[10][10];

    /** 持ち駒の数 [0:先手、1:後手][BASE の添字] */
    private final int[][] hands = new int[2][BASE.length];

    /** true: 先手の手番 */
    private boolean senteToMove = true;

    /** 空の盤面を作る (Game_Summary の局面を読むときに使う) */
    public CsaBoard() {
    }

    /**
     * 平手の初期局面を作る
     * @return 平手の初期局面
     */
    public static CsaBoard hirate() {
        CsaBoard b = new CsaBoard();
        b.setHirate();
        return b;
    }

    /** 平手の初期局面にする */
    private void setHirate() {
        clear();
        setRow("P1-KY-KE-GI-KI-OU-KI-GI-KE-KY");
        setRow("P2 * -HI *  *  *  *  * -KA * ");
        setRow("P3-FU-FU-FU-FU-FU-FU-FU-FU-FU");
        setRow("P7+FU+FU+FU+FU+FU+FU+FU+FU+FU");
        setRow("P8 * +KA *  *  *  *  * +HI * ");
        setRow("P9+KY+KE+GI+KI+OU+KI+GI+KE+KY");
        senteToMove = true;
    }

    /** 盤面と持ち駒を空にする */
    private void clear() {
        for (String[] col : board) {
            java.util.Arrays.fill(col, null);
        }
        for (int[] h : hands) {
            java.util.Arrays.fill(h, 0);
        }
    }

    /**
     * Game_Summary の BEGIN Position ～ END Position の 1 行を読む
     * <ul>
     * <li>{@code P1}～{@code P9}: 段ごとの駒</li>
     * <li>{@code PI}: 平手 (後ろに {@code 82HI} のように落とす駒が続くこともある)</li>
     * <li>{@code P+}、{@code P-}: 駒を置く (筋と段が 00 なら持ち駒)</li>
     * <li>{@code +}、{@code -}: 手番</li>
     * <li>{@code +7776FU,T12}: それまでに指された手</li>
     * </ul>
     * @param line 1 行
     */
    public void readPositionLine(String line) {
        if (line.isEmpty()) {
            return;
        }
        if (line.equals("+") || line.equals("-")) {
            senteToMove = line.equals("+");
        } else if (line.startsWith("PI")) {
            setHirate();
            for (int i = 2; i + 4 <= line.length(); i += 4) {
                board[line.charAt(i) - '0'][line.charAt(i + 1) - '0'] = null;  // 駒落ち
            }
        } else if (line.length() >= 2 && line.charAt(0) == 'P' && Character.isDigit(line.charAt(1))) {
            setRow(line);
        } else if (line.startsWith("P+") || line.startsWith("P-")) {
            setPieces(line);
        } else if (isMoveLine(line)) {
            apply(line);
        }
    }

    /**
     * {@code P1-KY-KE…} の形の 1 段を読む (左が 9 筋)
     * @param line 1 段
     */
    private void setRow(String line) {
        final int y = line.charAt(1) - '0';
        for (int i = 0; i < 9; i++) {
            final int start = 2 + i * 3;
            final String cell = (start + 3 <= line.length()) ? line.substring(start, start + 3) : " * ";
            board[9 - i][y] = cell.trim().equals("*") ? null : cell;
        }
    }

    /**
     * {@code P+00KA00FU} の形の行を読む (筋と段が 00 なら持ち駒、それ以外は盤に置く)
     * @param line 1 行
     */
    private void setPieces(String line) {
        final char sign = line.charAt(1);
        for (int i = 2; i + 4 <= line.length(); i += 4) {
            final int x = line.charAt(i) - '0';
            final int y = line.charAt(i + 1) - '0';
            final String kind = line.substring(i + 2, i + 4);
            if (kind.equals("AL")) {
                continue;  // 残りの駒すべて (使われないので無視する)
            }
            if (x == 0) {
                hands[side(sign)][baseIndex(kind)]++;
            } else {
                board[x][y] = sign + kind;
            }
        }
    }

    /**
     * CSA の指し手の行か ({@code +7776FU} の後ろに {@code ,T12} が付くこともある)
     * @param line 1 行
     * @return 指し手の行なら true
     */
    public static boolean isMoveLine(String line) {
        return line.matches("^[+-]\\d{4}[A-Z]{2}(,T\\d+)?$");
    }

    /**
     * CSA の指し手を指す
     * @param csaMove {@code +7776FU} (後ろの {@code ,T12} は無視する)
     */
    public void apply(String csaMove) {
        final char sign = csaMove.charAt(0);
        final int fx = csaMove.charAt(1) - '0';
        final int fy = csaMove.charAt(2) - '0';
        final int tx = csaMove.charAt(3) - '0';
        final int ty = csaMove.charAt(4) - '0';
        final String kind = csaMove.substring(5, 7);
        if (fx == 0) {
            hands[side(sign)][baseIndex(kind)]--;
        } else {
            board[fx][fy] = null;
        }
        final String captured = board[tx][ty];
        if (captured != null) {
            hands[side(sign)][baseIndex(captured.substring(1))]++;
        }
        board[tx][ty] = sign + kind;
        senteToMove = (sign != '+');
    }

    /**
     * CSA の指し手を USI の指し手にする (指す前の盤面で呼ぶ)
     * @param csaMove {@code +7776FU}
     * @return {@code 7g7f}、{@code P*5e}、{@code 8h2b+} など
     */
    public String toUsiMove(String csaMove) {
        final int fx = csaMove.charAt(1) - '0';
        final int fy = csaMove.charAt(2) - '0';
        final String to = square(csaMove.charAt(3) - '0', csaMove.charAt(4) - '0');
        final String kind = csaMove.substring(5, 7);
        if (fx == 0) {
            return BASE_USI[baseIndex(kind)] + "*" + to;
        }
        final String before = board[fx][fy];
        final boolean promote = (before != null) && !before.substring(1).equals(kind);
        return square(fx, fy) + to + (promote ? "+" : "");
    }

    /**
     * USI の指し手を CSA の指し手にする (指す前の盤面で呼ぶ。指すのは手番の側)
     * @param usiMove {@code 7g7f}、{@code P*5e}、{@code 8h2b+} など
     * @return {@code +7776FU}
     */
    public String toCsaMove(String usiMove) {
        final char sign = senteToMove ? '+' : '-';
        if (usiMove.charAt(1) == '*') {
            final int index = new String(BASE_USI).indexOf(Character.toUpperCase(usiMove.charAt(0)));
            if (index < 0) {
                throw new IllegalArgumentException("打つ駒が分かりません: " + usiMove);
            }
            return sign + "00" + csaSquare(usiMove, 2) + BASE[index];
        }
        final int fx = usiMove.charAt(0) - '0';
        final int fy = usiMove.charAt(1) - 'a' + 1;
        final String piece = board[fx][fy];
        if (piece == null) {
            throw new IllegalArgumentException("動かす駒がありません: " + usiMove);
        }
        String kind = piece.substring(1);
        if (usiMove.endsWith("+")) {
            kind = PROMOTE.get(kind);
            if (kind == null) {
                throw new IllegalArgumentException("成れない駒です: " + usiMove);
            }
        }
        return sign + csaSquare(usiMove, 0) + csaSquare(usiMove, 2) + kind;
    }

    /**
     * 今の局面の SFEN (手数は 1 にする)
     * @return {@code lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1} など
     */
    public String toSfen() {
        final StringBuilder sb = new StringBuilder();
        for (int y = 1; y <= 9; y++) {
            int empty = 0;
            for (int x = 9; x >= 1; x--) {
                final String piece = board[x][y];
                if (piece == null) {
                    empty++;
                    continue;
                }
                if (empty > 0) {
                    sb.append(empty);
                    empty = 0;
                }
                sb.append(sfenPiece(piece));
            }
            if (empty > 0) {
                sb.append(empty);
            }
            if (y < 9) {
                sb.append('/');
            }
        }
        sb.append(senteToMove ? " b " : " w ");
        final StringBuilder hand = new StringBuilder();
        for (int side = 0; side < 2; side++) {
            for (int index : SFEN_HAND_ORDER) {
                final int n = hands[side][index];
                if (n == 0) {
                    continue;
                }
                if (n > 1) {
                    hand.append(n);
                }
                final char c = BASE_USI[index];
                hand.append(side == 0 ? c : Character.toLowerCase(c));
            }
        }
        sb.append(hand.isEmpty() ? "-" : hand).append(" 1");
        return sb.toString();
    }

    /**
     * 手番
     * @return true: 先手の手番
     */
    public boolean isSenteToMove() {
        return senteToMove;
    }

    /**
     * 駒の SFEN の文字 (成り駒は前に + を付け、後手は小文字)
     * @param piece {@code +FU} など
     * @return SFEN の文字
     */
    private static String sfenPiece(String piece) {
        final String kind = piece.substring(1);
        final String usi;
        if (kind.equals("OU")) {
            usi = "K";
        } else {
            final String base = DEMOTE.getOrDefault(kind, kind);
            usi = (DEMOTE.containsKey(kind) ? "+" : "") + BASE_USI[baseIndex(base)];
        }
        return (piece.charAt(0) == '+') ? usi : usi.toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * 持ち駒の添字 (成り駒は成る前の駒にする)
     * @param kind CSA の駒の名前
     * @return BASE の添字
     */
    private static int baseIndex(String kind) {
        final String base = DEMOTE.getOrDefault(kind, kind);
        for (int i = 0; i < BASE.length; i++) {
            if (BASE[i].equals(base)) {
                return i;
            }
        }
        throw new IllegalArgumentException("持ち駒にできない駒です: " + kind);
    }

    /**
     * 先後の添字
     * @param sign + か -
     * @return 0: 先手、1: 後手
     */
    private static int side(char sign) {
        return (sign == '+') ? 0 : 1;
    }

    /**
     * USI のマス ({@code 7g})
     * @param x 筋
     * @param y 段
     * @return USI のマス
     */
    private static String square(int x, int y) {
        return "" + (char) ('0' + x) + (char) ('a' + y - 1);
    }

    /**
     * USI のマス ({@code 7g}) を CSA のマス ({@code 77}) にする
     * @param usiMove USI の指し手
     * @param pos マスの位置
     * @return CSA のマス
     */
    private static String csaSquare(String usiMove, int pos) {
        final char x = usiMove.charAt(pos);
        final char y = usiMove.charAt(pos + 1);
        if (x < '1' || x > '9' || y < 'a' || y > 'i') {
            throw new IllegalArgumentException("マスが分かりません: " + usiMove);
        }
        return "" + x + (char) ('1' + (y - 'a'));
    }
}
