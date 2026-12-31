package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.PnDnInfo;
import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.Table;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 詰みエンジン */
public class EnginePnDn extends Engine {

    /** 覚えておく局面の数の上限 (詰みがある局面、詰みが無いと分かった局面それぞれ) */
    private static final int CACHE_SIZE = 10_000;

    /**
     * 先読みで探索する最大局面数。
     * まず全ての応手をふだんと同じ局面数で読み、時間が残っていればもっと深く読み直す
     */
    private static final int[] PONDER_MAX_TABLE = {PnDnSearch.MAX_TABLE, 300_000};

    /**
     * 詰みがある局面 → 詰ませる手 (指した後の局面と、詰み筋の表示に使う PnDn テーブル)。
     * 先読みで見つけた詰みを、相手が指した後に探索し直さずに返すために使う
     */
    private final Map<Table, PnDnInfo> mateCache = lruMap();

    /**
     * 詰みが無かった局面 → 探索した最大局面数。
     * ふだんの探索の上限以上で詰みが見つからなかった局面は、もう一度探索しても見つからないので探索しない
     */
    private final Map<Table, Integer> noMateCache = lruMap();

    /** 古く使われていないものから消す (LRU) 表を作る
     * @param <V> 値の型
     * @return 表 (ほかのスレッドから createNowExclusive() で呼ばれても壊れないように synchronized にする)
     */
    private static <V> Map<Table, V> lruMap() {
        return Collections.synchronizedMap(new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Table, V> eldest) {
                return CACHE_SIZE < size();
            }
        });
    }

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_mate";
    }

    /** コンストラクタ */
    public EnginePnDn() {
        super();
    }

    /** 詰み筋を探索して１手指す
     * 詰みが見つかった場合は先手勝率を 1.0f または 0.0f にする。
     * 先読みで詰みが見つかっている局面は探索せずに返し、詰みが無いと分かっている局面は探索しない
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        //
        if (r == null) {
            fail(null);
            return; // r が入ってなければ終了
        }
        // テーブルを取得する
        TableInfo lastTable = r.addTableList().getLast();
        if (lastTable == null) {
            fail(r);
            return; // データ取れない
        }
        final Table root = lastTable.table;
        //
        // 先読みで詰みが見つかっている
        final PnDnInfo cached = mateCache.get(root);
        if (cached != null) {
            setMate(r, root, cached);
            return;
        }
        // 先読みで、ふだん以上の局面数を読んで詰みが無かった
        final Integer tried = noMateCache.get(root);
        if ((tried != null) && (PnDnSearch.MAX_TABLE <= tried)) {
            return;
        }
        //
        PnDnInfo target = emi.createNow(root);
        //
        // 結果を出す
        if (target != null) {
            int or = 0;
            if (target.getPn(or) == 0) {
                mateCache.put(root, target);
                setMate(r, root, target);
            } else {
                this.setNow(new EngineResponse(
                        r.turn(), root, target.table, EnginePnDn.class,
                        r.display() ? new ArrayList<>(List.of(target)) : null, 0.5f));
            }
        }
    }

    /** 詰みが見つかったときの応答を設定する
     * @param r 将棋エンジンへの要求
     * @param root 今の局面
     * @param mate 詰ませる手 (指した後の局面の PnDn テーブル)
     */
    private void setMate(EngineRequest r, Table root, PnDnInfo mate) {
        if (Repetition.judge(r.addTableList(), mate.table) != Repetition.Result.NONE) {
            return;  // 詰みの筋でも、この王手で同じ局面が 4 回目になると、連続王手の千日手で負ける。探索に任せる
        }
        // displayするか否か設定する
        List<TableInfo> displayList = null;
        if (r.display()) { // 詰み筋を表示ルーチン側に渡す
            displayList = new ArrayList<>();
            displayList.addFirst(r.addTableList().getFirst()); // 元の状況
            displayList.add(mate); // 詰みの手
        }
        final float eval = (root.getSide() == 0) ? 1.0f : 0.0f;
        this.setNow(new EngineResponse(
                r.turn(), root, mate.table, EnginePnDn.class, displayList, eval));
    }

    /**
     * 相手の手番の間に読む (先読み)。
     * 相手の応手それぞれについて、応手の後の局面 (自分の手番) で詰みを探し、見つけた詰みを覚えておく。
     * まず全ての応手をふだんと同じ局面数で読み、時間が残っていればもっと深く読み直す。
     * 次の要求が来たら isInterruptOrTimeout() が true になり、すぐにやめる
     * @param p 先読みの要求
     */
    @Override
    protected void ponder(EnginePonder p) {
        if (p.addTableList().isEmpty()) {
            return;  // 読む局面が無い
        }
        final Table root = p.addTableList().getLast().table;  // 相手の手番の局面
        final List<TableInfo> replies = root.createChild();
        for (int maxTable : PONDER_MAX_TABLE) {
            for (TableInfo reply : replies) {
                if (isInterruptOrTimeout()) {
                    return;
                }
                final Table t = reply.table;
                if (t.equals(root) || mateCache.containsKey(t)) {
                    continue;  // 相手の勝ち (応手が無い)、または詰みが分かっている
                }
                final Integer tried = noMateCache.get(t);
                if ((tried != null) && (maxTable <= tried)) {
                    continue;  // この局面数ではもう読んだ
                }
                final PnDnInfo target = emi.createNow(t, maxTable);
                if ((target != null) && (target.getPn(0) == 0)) {
                    mateCache.put(t, target);
                } else if (!isInterruptOrTimeout()) {
                    noMateCache.put(t, maxTable);  // 途中でやめたときは、詰みが無いとは言えない
                }
            }
        }
    }

    /** メモリが足りないので、覚えている結果を捨てる (捨てても、もう一度探索するだけ) */
    @Override
    protected void releaseMemory() {
        mateCache.clear();
        noMateCache.clear();
    }

    /** メモリが足りなくなったなら、覚えている結果を捨てる */
    @Override
    protected void onFailure(Throwable e) {
        if (e instanceof OutOfMemoryError) {
            releaseMemory();
        }
    }

    /** 詰みを探す計算 */
    private final PnDnSearch emi = new PnDnSearch() {
        /** 探索を終了するべきか？
         * @return true:キューに要求が来た、または時間に到達した
         */
        @Override
        public boolean isEnd() {
            return EnginePnDn.this.isInterruptOrTimeout();
        }
    };
}
