/**
 * ShogiO と、ほかのソフト (やねうら王、技巧2 など) や前の版の ShogiO を、PC の中で自動で対局させて、棋譜を分析する道具。
 * <ol>
 * <li>{@link com.github.tand0.shogio.fight.FightMatch}: 将棋サーバ ({@link com.github.tand0.shogio.server.CsaServer}) を起動して、決めた局数を指させる</li>
 * <li>{@link com.github.tand0.shogio.fight.FightAnalyzer}: 棋譜をやねうら王で調べて、ShogiO が損をした手を探す</li>
 * </ol>
 * やねうら王との中継は {@link com.github.tand0.shogio.usi.CsaUsiBridge} を使う。
 * やねうら王の評価値は分析にだけ使い、学習の教師信号には使わない。
 */
package com.github.tand0.shogio.fight;
