package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.PnDnTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * 詰みを探す計算 (PnDn 探索)。対局用の詰みエンジン (EnginePnDn) のほか、
 * 指す手が詰まされないかの確認 (EngineExplorerMinMax)、探索中の詰みの確認係 (MateProver)、棋譜の読み込み (TableDefine) が使う。
 * いつやめるかは、使う側が isEnd() で決める
 */
public abstract class PnDnSearch {
    /** 学習する最大局面数 (ふだんの探索の上限) */
    static final int MAX_TABLE = 100000;

    /** 今の探索の最大局面数 (先読みでは createNow(Table, int) で大きくする) */
    private int maxTable = MAX_TABLE;

    /** 読み深さ */
    private static final int MAX_LEVEL = 30;

    /** 探索を終了するべきか？
     * 要するに、キューになんか来たら
     * @return true:キューに要求が来た、または時間に到達した
     */
    public abstract boolean isEnd();

    /**
     * 同一局面回避用
     */
    private final HashSet<PnDnTable> stack = new HashSet<>(MAX_LEVEL);

    /** 工場
     * 同じ局面テーブルに対して同じ PnDnTable を返すためのキャッシュ
     */
    private final HashMap<Table, PnDnTable> factory = new HashMap<>(MAX_TABLE);

    /**
     * 詰みがあるか確認する
     * 終了後に工場と同一局面回避用のスタックをクリアする
     * @param table 局面テーブル
     * @return 詰ませる手の PnDn テーブル (詰みが無い場合は null)
     */
    public PnDnTable createNow(Table table) {
        PnDnTable target;
        try {
            target = createNowFactoryStack(table);
        } finally {
            factory.clear();
            stack.clear();
        }
        //
        // 結果を出す
        return target;
    }

    /**
     * 最大局面数を指定して、詰みがあるか確認する (先読みで、ふだんより深く読むときに使う)。
     * 終了後に工場と同一局面回避用のスタックをクリアする
     * @param table 局面テーブル
     * @param maxTable 最大局面数
     * @return 詰ませる手の PnDn テーブル (詰みが無い場合は null)
     */
    public PnDnTable createNow(Table table, int maxTable) {
        final int saved = this.maxTable;
        this.maxTable = maxTable;
        try {
            return createNow(table);
        } finally {
            this.maxTable = saved;
        }
    }

    /**
     * 詰みがあるか確認する (工場とスタックはクリアしない)
     * @param table 局面テーブル
     * @return 詰ませる手の PnDn テーブル (詰みが無い場合は null)
     */
    public PnDnTable createNowFactoryStack(Table table) {
        int or = 0; // or node 選択
        PnDnTable next = new PnDnTable(table, 1);
        PnDnTable target = null;
        //
        stack.add(next);
        PnDnTable calculateResult = null;
        for (;;) {
            int factorySize = factory.size();
            if (maxTable <= factorySize) break;
            if (isEnd()) break;
            int pn = next.getPn(or);
            int dn = next.getDn(or);
            if ((pn == 0) || (dn == 0)) break;
            calculateResult = calculateNode(or, next);
        }
        if (next.getPn(or) == 0) {
            target = calculateResult; // 詰ませた
        }
        //
        // 結果を出す
        return target;
    }

    /** PnDn の計算実際部分
     *
     * @param or 0: OR ノード、 1: AND ノード
     * @param t 現局面の PnDn テーブル
     * @return 次に探索する子局面の PnDn テーブル (無い場合は null)
     */
    public PnDnTable calculateNode(int or, PnDnTable t) {
        int stackSize = stack.size();
        if ((MAX_LEVEL <= stackSize)
                || isEnd()) {
            // 強制で終わらせる
            t.setDn(0, 0);  // or条件:不詰み
            t.setPn(0, Integer.MAX_VALUE);
            t.setDn(1, Integer.MAX_VALUE);  // and条件:不詰み
            t.setPn(1, 0);
            return null; // これ以上の計算不要
        }
        if ((t.getPn(or) == 0)|| (t.getDn(or) == 0)) {
            return null;
        }
        //
        List<PnDnTable> resultList = createChildCached(or, t);
        if (resultList.isEmpty()) {
            // target が null ということは、指せる手(orの時は王手を掛けられる手)が一つもない
            t.setDn(or, 0); // or条件:詰み局面がない(不詰み)、and条件:詰み
            t.setPn(or, Integer.MAX_VALUE);
            return null;
        }
        if (TableDefine.checkWinTeTableList(t.table, resultList)) {
            // 手番側がすぐに勝てる (相手の玉を取れる、入玉宣言できる)。
            // Pn/Dn を確定させないと、親が同じ子を選び続けて探索が終わらない
            t.setPn(or, 0);  // or条件:詰み、and条件:不詰み
            t.setDn(or, Integer.MAX_VALUE);
            return resultList.getFirst();
        }
        // collect 部分
        if (t.isNotExpand()) {
            t.setExpand();
            if (!resultList.isEmpty()) {
                return resultList.getFirst();
            }
            return null;
        }
        //
        // すでに展開されている
        // Dn==0なら削除する
        this.removeIf(or, resultList);
        //
        // 最小のターゲットえを得る
        PnDnTable target = this.getMinPnList(or, resultList);  // 最小の手を取るいたら消す
        //
        if (target != null) {
            stack.add(target); // スタックを詰む
            calculateNode(1 - or, target); // and/or条件を反転させて子供を計算
            stack.remove(target); // スタックを詰む
            //
            if (target.getDn(or) == 0) {
                // Dn==0なら削除する
                removeIf(or, resultList);
                //
            } else if (target.getPn(or) == 0) {
                // Pn==0なら
                target.setDn(or, Integer.MAX_VALUE);
                t.setPn(or, 0);
                t.setDn(or, Integer.MAX_VALUE);
                //
                // ターゲットを残して前消し
                resultList.clear();
                return target;
            } else {
                // まだ決着していない子局面は、Pn/Dn の集計に戻す。
                // getMinPnList() でリストから外したままにすると、AND ノードで
                // 「他の受けは全部詰み」のとき、調べ途中の一番良い受けが無視されて
                // 受けが無い (= 詰み) と誤判定する (玉が逃げられるのに詰みとして王手を続けてしまう)
                resultList.add(target);
            }
        } else if (!resultList.isEmpty()) {
            // 子局面は残っているが、どれもスタックにある (同じ局面に戻る手しかない)。
            // 連続王手の千日手は攻め方の負けなので、不詰みとして確定させる。
            // 子局面から Pn/Dn を計算し直すと値が変わらず、同じ局面を選び続けて探索が終わらない
            t.setDn(0, 0);  // or条件:不詰み
            t.setPn(0, Integer.MAX_VALUE);
            t.setDn(1, Integer.MAX_VALUE);  // and条件:不詰み
            t.setPn(1, 0);
            return null;
        } else {
            // target が null ということは、値が一つもない＝お前はもう詰んでいる
            t.setPn(or, Integer.MAX_VALUE);
            t.setDn(or, 0); // or条件:自局が詰んでいる(不詰み)、and条件:詰み
        }
        //
        t.setPnMin(resultList, or); // Or条件: Pnは最小値を得る, And条件: Dnは最小値を得る
        t.setDnSum(resultList, or); // Or条件: Dnは合計値を得る, And条件: Pnは合計値を得る
        return target;
    }

    /**
     * 子局面のリストを取得する。
     * [高速化] 一度生成した子局面は PnDnTable にキャッシュして、再訪問時は合法手生成をしない。
     * 子局面は factory 経由で同じインスタンスが返るので、キャッシュしても結果は変わらない。
     * 呼び出し側でリストを書き換える(removeIf など)ので、毎回新しい ArrayList を返す。
     * @param or 0: OR ノード、 1: AND ノード
     * @param t 現局面の PnDn テーブル
     * @return 子局面のリスト(書き換え可能)
     */
    protected List<PnDnTable> createChildCached(int or, PnDnTable t) {
        PnDnTable[] cache = t.getChildCache(or);
        if (cache == null) {
            List<PnDnTable> list = t.table.createChild(
                    (x) -> findTable(or, t, x, t.table.equals(x) ? TableDefine.WIN : TableDefine.LOS),
                    or == 0); // 攻め方 (OR ノード) は王手しか使わないので、王手にならない手は作らない
            cache = list.toArray(new PnDnTable[0]);
            t.setChildCache(or, cache);
            return list;
        }
        return new ArrayList<>(Arrays.asList(cache));
    }

    /**
     * リストから最も小さい Pn を取得する
     * 取得した要素はリストから削除する。スタックにある局面は除く
     * @param or 0: OR ノード、 1: AND ノード
     * @param pnDnTableList 子局面のリスト
     * @return Pn が最も小さい PnDn テーブル (無い場合は null)
     */
	public PnDnTable getMinPnList(int or, List<PnDnTable> pnDnTableList) {
        if (pnDnTableList.isEmpty()) { // empty なら終了
            return null;
        }
		PnDnTable best = null;
		int bestValue = Integer.MAX_VALUE;
        //
        int index = -1;
        int bestIndex = -1;
		for (PnDnTable x : pnDnTableList) {
            index++;
			int value = x.getPn(or);
			if ((value < bestValue) && (! stack.contains(x))) {
				bestValue = value;
				best = x;
                bestIndex = index;
                if (bestValue == 0) {
					break; // or条件:自局が勝ち(詰ませている), and条件:不詰み
				}
			}
		}
        if (bestIndex != -1) {
            pnDnTableList.remove(bestIndex);  // 同じ手はループするので考慮しない
        }
        return best;
	}

    /** 王手チェック用のビットボード (使い回す) */
    private final AllBitboard all = new AllBitboard(null);

    /**
     * テーブルを生成する
     * @param or 0: OR ノード、 1: AND ノード
     * @param t 現局面の PnDn テーブル
     * @param x 子局面の局面テーブル
     * @param te 指し手 (WIN の場合は勝ち局面として扱う)
     * @return 子局面の PnDn テーブル。不要な場合 (OR ノードで王手でない場合) は null
     */
    protected PnDnTable findTable(int or, PnDnTable t, Table x, int te) {
        if (te == TableDefine.WIN) {
            t.setPn(or, 0);  // or条件:自局が勝ち(詰ませている), and条件:不詰み
            t.setDn(or, Integer.MAX_VALUE);
            // cloneを使って変更されないようにコピーを取る
            // [補足] x.clone() は table が mutable なのでせざるを得ない
            PnDnTable winTable = new PnDnTable(x.clone(), te);
            winTable.setPn(or, 0);  // or条件:自局が勝ち(詰ませている), and条件:不詰み
            winTable.setDn(or, Integer.MAX_VALUE);
            return winTable;
        }
        if (or == 0) {
            all.clear(x);
            if (!all.isKingAttacked(x.getSide())) {
                // Or条件の場合は相手への王手でなければならないので、
                // Or条件の王手でなければ生成しない。
                // 生成しないので clone は取らなない
                return null;
            }
        }
        PnDnTable pnDnTable = factory.get(x);
        if (pnDnTable == null) {
            // factory にいなければ生成 (factoryにいるならcloneは取ら無くて良い)
            // cloneを使って変更されないようにコピーを取る
            pnDnTable = new PnDnTable(x.clone(), 1);
            // factory にいなければ追加
            factory.put(pnDnTable.table, pnDnTable);
        }
        return pnDnTable;
    }

    /** removeIf() を streamを使わないように変更。
     * Dn が 0 の要素をリストから削除する
     * @param or 0: OR ノード、 1: AND ノード
     * @param x 子局面のリスト
     */
    public void removeIf(int or, List<PnDnTable> x) {
        int write = 0;
        int size = x.size();
        for (int read = 0; read < size; read++) {
            PnDnTable p = x.get(read);
            if (p.getDn(or) != 0) {
                x.set(write++, p);
            }
        }
        x.subList(write, size).clear();
    }
}
