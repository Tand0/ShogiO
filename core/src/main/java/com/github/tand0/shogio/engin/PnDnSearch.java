package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.PnDnInfo;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;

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
    private final HashSet<PnDnInfo> stack = new HashSet<>(MAX_LEVEL);

    /** 工場
     * 同じ局面テーブルに対して同じ PnDnInfo を返すためのキャッシュ
     */
    private final HashMap<Table, PnDnInfo> factory = new HashMap<>(MAX_TABLE);

    /**
     * 詰みがあるか確認する
     * 終了後に工場と同一局面回避用のスタックをクリアする
     * @param table 局面テーブル
     * @return 詰ませる手の PnDn テーブル (詰みが無い場合は null)
     */
    public PnDnInfo createNow(Table table) {
        PnDnInfo target;
        try {
            target = createNowFactoryStack(table);
        } finally {
            factory.clear();
            stack.clear();
        }
        if (target != null) {
            // 子局面をたどると、探索した局面がほとんど全部つながっている。
            // 残しておくと、結果を覚えている間 (EnginePnDn の mateCache)、その全部がメモリに残る
            target.setChildCache(-1, null);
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
    public PnDnInfo createNow(Table table, int maxTable) {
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
    public PnDnInfo createNowFactoryStack(Table table) {
        int or = 0; // or node 選択
        PnDnInfo next = new PnDnInfo(table, 1);
        PnDnInfo target = null;
        //
        stack.add(next);
        PnDnInfo calculateResult = null;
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
    public PnDnInfo calculateNode(int or, PnDnInfo t) {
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
        PnDnInfo[] children = t.getChildCache(or);
        if (children == null) {
            // 合法手の生成と、手番側がすぐに勝てるかの確認は、最初の 1 回だけ行う (局面は変わらないので結果も同じ)
            final List<PnDnInfo> list = createChildList(or, t);
            children = list.toArray(new PnDnInfo[0]);
            t.setChildCache(or, children);
            if (TableDefine.checkWinTeTableList(t.table, list)) {
                // 手番側がすぐに勝てる (相手の玉を取れる、入玉宣言できる)。
                // Pn/Dn を確定させないと、親が同じ子を選び続けて探索が終わらない
                t.setPn(or, 0);  // or条件:詰み、and条件:不詰み
                t.setDn(or, Integer.MAX_VALUE);
                return children[0];
            }
        }
        if (children.length == 0) {
            // 指せる手(orの時は王手を掛けられる手)が一つもない
            t.setDn(or, 0); // or条件:詰み局面がない(不詰み)、and条件:詰み
            t.setPn(or, Integer.MAX_VALUE);
            return null;
        }
        // collect 部分
        if (t.isNotExpand()) {
            t.setExpand();
            return children[0];
        }
        //
        // すでに展開されている。
        // Dn==0 (決着済み) を飛ばしながら、スタックに無い子局面から Pn が最小のものを選ぶ。
        // [高速化] リストのコピーと削除をやめて、キャッシュの配列をそのまま 1 回だけ見る
        PnDnInfo target = null;
        int bestValue = Integer.MAX_VALUE;
        boolean remain = false; // 決着していない子局面があるか
        for (PnDnInfo x : children) {
            if (x.getDn(or) == 0) {
                continue;
            }
            remain = true;
            final int value = x.getPn(or);
            if ((value < bestValue) && (!stack.contains(x))) {
                bestValue = value;
                target = x;
                if (value == 0) {
                    break; // or条件:自局が勝ち(詰ませている), and条件:不詰み
                }
            }
        }
        if (target != null) {
            stack.add(target); // スタックを積む
            calculateNode(1 - or, target); // and/or条件を反転させて子供を計算
            stack.remove(target); // スタックから外す
            //
            if ((target.getDn(or) != 0) && (target.getPn(or) == 0)) {
                target.setDn(or, Integer.MAX_VALUE);
                t.setPn(or, 0);
                t.setDn(or, Integer.MAX_VALUE);
                return target;
            }
        } else if (remain) {
            // 子局面は残っているが、どれもスタックにある (同じ局面に戻る手しかない)。
            // 連続王手の千日手は攻め方の負けなので、不詰みとして確定させる。
            // 子局面から Pn/Dn を計算し直すと値が変わらず、同じ局面を選び続けて探索が終わらない
            t.setDn(0, 0);  // or条件:不詰み
            t.setPn(0, Integer.MAX_VALUE);
            t.setDn(1, Integer.MAX_VALUE);  // and条件:不詰み
            t.setPn(1, 0);
            return null;
        }
        //
        // Or条件: Pnは最小値、Dnは合計値を得る。And条件: Dnは最小値、Pnは合計値を得る。
        // 調べた子局面も集計に入れる (外すと、AND ノードで調べ途中の一番良い受けが無視されて、詰みと誤判定する)。
        // 決着していない子局面が無ければ、Pn は最大値、Dn は 0 (or条件:不詰み、and条件:詰み) になる
        t.setPnDn(children, or);
        return target;
    }

    /**
     * 子局面のリストを作る。
     * 作った子局面は PnDnInfo に残して、再訪問時は合法手生成をしない (calculateNode)。
     * 子局面は factory 経由で同じインスタンスが返るので、残しても結果は変わらない
     * @param or 0: OR ノード、 1: AND ノード
     * @param t 現局面の PnDn テーブル
     * @return 子局面のリスト
     */
    protected List<PnDnInfo> createChildList(int or, PnDnInfo t) {
        return t.table.createChild(
                (x) -> findTable(or, t, x, t.table.equals(x) ? TableDefine.WIN : TableDefine.LOS),
                or == 0); // 攻め方 (OR ノード) は王手しか使わないので、王手にならない手は作らない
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
    protected PnDnInfo findTable(int or, PnDnInfo t, Table x, int te) {
        if (te == TableDefine.WIN) {
            t.setPn(or, 0);  // or条件:自局が勝ち(詰ませている), and条件:不詰み
            t.setDn(or, Integer.MAX_VALUE);
            // cloneを使って変更されないようにコピーを取る
            // [補足] x.clone() は table が mutable なのでせざるを得ない
            PnDnInfo winTable = new PnDnInfo(x.clone(), te);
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
        PnDnInfo pnDnTable = factory.get(x);
        if (pnDnTable == null) {
            // factory にいなければ生成 (factoryにいるならcloneは取ら無くて良い)
            // cloneを使って変更されないようにコピーを取る
            pnDnTable = new PnDnInfo(x.clone(), 1);
            // factory にいなければ追加
            factory.put(pnDnTable.table, pnDnTable);
        }
        return pnDnTable;
    }
}
