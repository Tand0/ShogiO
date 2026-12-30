package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 手入力の対局を始める局面。平手、棋譜の途中、盤に並べた局面のどれか
 * @param position 開始局面の行 (CSA 形式。最後は手番の行)
 * @param moves 開始局面からの指し手と消費時間 (+7776FU,T12)
 * @param before 開始局面の前に指されていた手の数 (ふつうは 0。盤に並べた局面から始めるときに使う)
 * @param adjust 指し手の消費時間の合計に足す秒数 (0: 先手、1: 後手)。審判が消費時間を指定したときなどに使う
 * @param names 棋譜に書かれていた対局者名 (0: 先手、1: 後手。無ければ空)
 * @param maxMoves 引き分けになる手数 (棋譜に Max_Moves があればその値。無ければ選手権ルールの 320 手)
 */
public record HandStart(List<String> position, List<String> moves, int before, long[] adjust, String[] names,
                        int maxMoves) {
    /** 棋譜のコメントに残す、再開に必要な情報 */
    private static final Pattern RESUME = Pattern.compile("^'resume before=(\\d+) adjust=(-?\\d+),(-?\\d+)$");

    /** 平手
     * @return 平手の開始局面
     */
    public static HandStart hirate() {
        return new HandStart(List.of("PI", "+"), List.of(), 0, new long[2], new String[]{"", ""},
                MaxMoves.DEFAULT);
    }

    /** 盤に並べた局面
     * @param table 局面
     * @param before それまでに指されていた手の数
     * @return 開始局面
     */
    public static HandStart of(Table table, int before) {
        final HandStart start = new HandStart(
                toPosition(table), List.of(), before, new long[2], new String[]{"", ""}, MaxMoves.DEFAULT);
        if (!start.tables().getLast().equals(table)) {
            throw new IllegalArgumentException("この局面からは始められません (駒の数を確認してください)");
        }
        return start;
    }

    /** CSA 形式の棋譜を読む
     * @param csa 棋譜
     * @return 開始局面と指し手
     * @throws IllegalArgumentException 棋譜が読めない場合、指せない手がある場合
     */
    public static HandStart parse(String csa) {
        final List<String> position = new ArrayList<>();
        final List<String> moves = new ArrayList<>();
        final String[] names = {"", ""};
        final long[] adjust = new long[2];
        int before = 0;
        int maxMoves = MaxMoves.DEFAULT;
        String side = null;
        for (String raw : csa.split("\\R")) {
            final String line = raw.stripTrailing();
            final Matcher resume = RESUME.matcher(line);
            if (resume.matches()) {
                before = Integer.parseInt(resume.group(1));
                adjust[0] = Long.parseLong(resume.group(2));
                adjust[1] = Long.parseLong(resume.group(3));
            } else if (line.startsWith("'" + MaxMoves.KEY)) {
                maxMoves = MaxMoves.parse(line.substring(1 + MaxMoves.KEY.length()));
            } else if (line.startsWith("N+")) {
                names[0] = line.substring(2).trim();
            } else if (line.startsWith("N-")) {
                names[1] = line.substring(2).trim();
            } else if (line.startsWith("P")) {
                position.add(line);
            } else if (line.equals("+") || line.equals("-")) {
                side = line;
            } else if (line.startsWith("+") || line.startsWith("-")) {
                moves.add(line);
            } else if (line.startsWith("T") && !moves.isEmpty() && !moves.getLast().contains(",T")) {
                moves.add(moves.removeLast() + "," + line);
            } else if (line.startsWith("%")) {
                break;  // 終局
            }
        }
        if (position.isEmpty() && moves.isEmpty() && (side == null)) {
            throw new IllegalArgumentException("CSA 形式の棋譜ではありません");
        }
        if (position.isEmpty()) {
            position.add("PI");
        }
        position.add((side == null) ? "+" : side);
        final HandStart start = new HandStart(position, moves, before, adjust, names, maxMoves);
        start.tables();  // 指せない手が無いかを確かめる
        return start;
    }

    /** 途中までにする
     * @param ply 何手目まで進んだ局面か (開始局面の前の手も数える)
     * @return その局面までの棋譜
     */
    public HandStart until(int ply) {
        if ((ply < before) || (ply() < ply)) {
            throw new IllegalArgumentException("手数は " + before + " から " + ply() + " までです");
        }
        return new HandStart(position, List.copyOf(moves.subList(0, ply - before)), before, adjust, names,
                maxMoves);
    }

    /** 消費時間を指定する
     * @param used 消費時間の累計 (秒。0: 先手、1: 後手。負なら指し手の合計のまま)
     * @return 消費時間を直したもの
     */
    public HandStart withUsed(long[] used) {
        final long[] next = adjust.clone();
        for (int side = 0; side < 2; side++) {
            if (0 <= used[side]) {
                next[side] = used[side] - moveTime(side);
            }
        }
        return new HandStart(position, moves, before, next, names, maxMoves);
    }

    /** 何手目まで進んでいるか
     * @return 手数
     */
    public int ply() {
        return before + moves.size();
    }

    /** 指し手の消費時間の合計
     * @param side 0: 先手、1: 後手
     * @return 秒
     */
    private long moveTime(int side) {
        final String sign = (side == 0) ? "+" : "-";
        return moves.stream().filter(m -> m.startsWith(sign)).mapToLong(Table::changeTeStringToTime).sum();
    }

    /** 消費時間の累計
     * @param side 0: 先手、1: 後手
     * @return 秒
     */
    public long used(int side) {
        return moveTime(side) + adjust[side];
    }

    /** その側が指した手の数
     * @param side 0: 先手、1: 後手
     * @return 手数
     */
    public int count(int side) {
        // 開始局面の前の手は、交互に指して今の手番になったものとして数える
        final boolean lastMover = position.getLast().equals((side == 0) ? "-" : "+");
        final String sign = (side == 0) ? "+" : "-";
        return (lastMover ? ((before + 1) / 2) : (before / 2))
                + (int) moves.stream().filter(m -> m.startsWith(sign)).count();
    }

    /** 開始局面と、1 手ごとの局面
     * @return 局面 (最後が今の局面)
     * @throws IllegalArgumentException 指せない手がある場合
     */
    public List<Table> tables() {
        final Table first = Table.createNullTable();
        for (String line : position.subList(0, position.size() - 1)) {
            TableDefine.readCsaPositionLine(first, line);
        }
        first.setSide(position.getLast().equals("+") ? 0 : 1);
        first.endForCSAProtocol();
        final List<Table> list = new ArrayList<>(List.of(first));
        for (String line : moves) {
            final String move = line.split(",")[0];
            if (!HandMoves.legal(list.getLast()).contains(move)) {
                throw new IllegalArgumentException(
                        (before + list.size()) + " 手目の " + move + " は指せない手です");
            }
            list.add(HandMoves.apply(list.getLast(), move));
        }
        return list;
    }

    /** 棋譜に残すコメント (parse() で読む)
     * @return コメントの行
     */
    String comment() {
        return "'resume before=" + before + " adjust=" + adjust[0] + "," + adjust[1];
    }

    /** 局面を CSA 形式にする
     * @param table 局面
     * @return P1 ～ P9、持ち駒、手番の行
     */
    private static List<String> toPosition(Table table) {
        final List<String> lines = new ArrayList<>();
        for (int y = 0; y < TableDefine.B_MAX; y++) {
            final StringBuilder row = new StringBuilder("P" + (y + 1));
            for (int x = TableDefine.B_MAX - 1; 0 <= x; x--) {
                final byte koma = table.getKoma(x + (y * TableDefine.B_MAX));
                if (koma == TableDefine.pNull) {
                    row.append(" * ");
                } else {
                    row.append((Table.isSideKoma(koma) == 0) ? '+' : '-').append(Table.getKomaToString(koma));
                }
            }
            lines.add(row.toString());
        }
        for (int side = 0; side < 2; side++) {
            final StringBuilder hand = new StringBuilder((side == 0) ? "P+" : "P-");
            for (byte koma = TableDefine.pP; koma <= TableDefine.pR; koma++) {
                hand.repeat("00" + Table.getKomaToString(koma), table.getTegoma(koma, side));
            }
            if (2 < hand.length()) {
                lines.add(hand.toString());
            }
        }
        lines.add((table.getSide() == 0) ? "+" : "-");
        return lines;
    }
}
