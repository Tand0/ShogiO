package com.github.tand0.shogio.fight;

import java.util.ArrayList;
import java.util.List;

/**
 * 対局相手にする USI エンジン。
 * どれも定跡を使わせない ({@link FightMatch#OPENINGS} の開始局面から、自分の力で指させる)。
 * 評価関数のファイルは、実行ファイルと同じフォルダに置く
 */
public enum UsiRival {
    /** やねうら王 */
    YANE(FightMatch.YANE, FightArgs.DEFAULT_ENGINE, "DepthLimit", List.of("FV_SCALE=20", "BookFile=no_book")),

    /** 技巧2 (params.bin、probability.bin、progress.bin、book.bin が要る)。level 1～5 は、将棋倶楽部24 の 8 級～2 段くらい */
    GIKOU("gikou", "D:/gitwork/shogi-etc/Gikou/bin/release", "DepthLimit",
            List.of("OwnBook=false", "SuddenDeathMargin=10")),

    /** Sunfish4 (eval.bin が要る) */
    SUNFISH("sunfish", "D:/gitwork/shogi-etc/sunfish4/sunfish_usi", "MaxDepth", List.of("UseBook=false")),

    /** 将棋所に付いている LesserKai (強さは変えられない) */
    LESSERKAI("lesserkai", "D:/gitwork/shogi-etc/Shogidokoro/Engine/Lesserkai.exe", null, List.of());

    /** opponent の値。対局でのログイン名にも使う */
    final String id;

    /** 実行ファイルの既定値 */
    final String engine;

    /** 読む深さの上限を決めるオプションの名前 (強さを変えられなければ null) */
    private final String depthOption;

    /** いつも渡すオプション (名前=値) */
    private final List<String> fixed;

    /** コンストラクタ
     * @param id opponent の値
     * @param engine 実行ファイルの既定値
     * @param depthOption 読む深さの上限を決めるオプションの名前
     * @param fixed いつも渡すオプション (名前=値)
     */
    UsiRival(String id, String engine, String depthOption, List<String> fixed) {
        this.id = id;
        this.engine = engine;
        this.depthOption = depthOption;
        this.fixed = fixed;
    }

    /** opponent の値から探す
     * @param opponent opponent の値
     * @return 相手 (USI エンジンでなければ null)
     */
    static UsiRival of(String opponent) {
        for (UsiRival rival : values()) {
            if (rival.id.equals(opponent)) {
                return rival;
            }
        }
        return null;
    }

    /** ほかの人が作ったソフトのログイン名か (その対局は学習に使わない)
     * @param name ログイン名、または opponent の値
     * @return ほかの人が作ったソフトなら true
     */
    public static boolean isRival(String name) {
        return of(name) != null;
    }

    /** CsaUsiBridge に渡すオプション
     * @param threads スレッド数
     * @param hash 作業用メモリ (MB)
     * @param level 読む深さの上限 (0 なら弱くしない)
     * @param nodes 読む局面数の上限 (0 なら弱くしない。やねうら王だけ)
     * @return {@code option.名前=値} のリスト
     */
    List<String> options(int threads, int hash, int level, int nodes) {
        if ((level < 0) || (nodes < 0)) {
            throw new IllegalArgumentException("level と nodes は 0 以上にしてください");
        }
        if ((0 < nodes) && (this != YANE)) {
            throw new IllegalArgumentException("nodes は " + YANE.id + " だけで使えます。" + id + " は level で弱くしてください");
        }
        if ((0 < level) && (depthOption == null)) {
            throw new IllegalArgumentException(id + " は強さを変えられません");
        }
        final List<String> list = new ArrayList<>(List.of("Threads=" + threads, "USI_Hash=" + hash));
        list.addAll(fixed);
        if (0 < level) {
            list.add(depthOption + "=" + level);
        }
        if (0 < nodes) {
            list.add("NodesLimit=" + nodes);
        }
        return list.stream().map(o -> "option." + o).toList();
    }
}
