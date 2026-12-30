package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.MinMaxEvalTable;
import com.github.tand0.shogio.util.PnDnTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.TensoInterface;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;



/** 探索エンジン (αβ 法の反復深化)。対局では、これを継承した EngineExplorerPuct を使う */
public class EngineExplorerMinMax extends Engine {

    /** 先手詰み評価 */
    public static final float MAX_VALUE = 10.0f;

    /** 先手詰まされ評価 */
    public static final float MIN_VALUE = -10.0f;

    /** 学習する最大局面数 */
    private volatile long maxTableFactory = 100000;

    /** TensorFlow のインタフェース */
    final TensoInterface tensoInterface;

    /** 想定する指し手 */
    MinMaxEvalTable bestMove = null;

    /** 工場 (評価済みの局面テーブルのキャッシュ) */
    private final HashMap<Table, MinMaxEvalTable> factory = new HashMap<>();

    /** 推論の結果 (静的評価値) を、手をまたいで残しておく数の上限 (標準) */
    public static final int MAX_EVAL_CACHE = 200_000;

    /** 推論の結果を、手をまたいで残しておく数の上限 (0 は残さない) */
    private int maxEvalCache = MAX_EVAL_CACHE;

    /** 推論の結果を手をまたいで残しておく数の上限 の設定。
     * 1 エンジンで数十 MB になるので、エンジンをたくさん作る場合 (A004DBSearch など) は小さくすること
     * @param maxEvalCache 上限 (0 以下は残さない)
     */
    public void maxEvalCache(int maxEvalCache) {
        this.maxEvalCache = Math.max(0, maxEvalCache);
        if (this.maxEvalCache == 0) {
            evalCache.clear();
        }
    }

    /** 推論の結果を手をまたいで残しておく数の上限 の取得
     * @return 上限 (0 は残さない)
     */
    public int maxEvalCache() {
        return (int) (this.maxEvalCache * this.memoryRate);
    }

    /** 先読みで、相手の応手ごとに自分の手番の探索をしておく手の数 */
    private static final int PONDER_MOVES = 3;

    /** 工場の大きさを返す
     *
     * @return 工場の大きさ
     */
    public int getFactorySize() {
        return factory.size();
    }

    /**
     * 推論の結果のキャッシュ (局面 → 静的評価値)。
     * 探索木 (factory) と違い、手をまたいで残す。先読みで推論した結果を、相手が指した後の探索で使う。
     * 静的評価値は局面だけで決まるので、残しても結果は変わらない。
     * 古く使われていないものから消す (LRU)
     */
    final LinkedHashMap<Table, Float> evalCache = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Table, Float> eldest) {
            return maxEvalCache() < size();
        }
    };

    /** 読みの深さ (時間制限がない場合に使う。時間制限がある場合は時間いっぱいまで深くする) */
    private volatile int maxLevel = 5;

    /** 読みの最大幅 (1局面で調べる子局面の数。駒を取る手と王手は数えずに必ず読む) */
    private volatile int maxSon = 10;

    /** 反復深化で最善手が指定回数の深さ続けて変わらなければ終了 */
    private volatile int maxNoChange = 10;

    /** 学習する最大局面数 の設定
     * @param maxTableFactory 学習する最大局面数
     */
    public void maxTableFactory(long maxTableFactory) {
        this.maxTableFactory = maxTableFactory;
    }
    /** 学習する最大局面数 の取得
     * @return 学習する最大局面数
     */
    public long maxTableFactory() {
        return Math.max(1, (long) (this.maxTableFactory * this.memoryRate));
    }

    /** メモリが足りないと知らされるたびに、最大局面数に掛ける割合 (2 割減らす) */
    static final double MEMORY_STEP = 0.8;

    /** メモリが足りないときに、最大局面数を減らしてよい下限 (設定した値に対する割合) */
    static final double MEMORY_MIN_RATE = 0.1;

    /** メモリが足りないために減らしている割合 (1 なら減らしていない)。
     * 設定した値とは別に持つので、次の対局で設定し直しても、減らしたままになる。ほかのスレッドが変える */
    private volatile double memoryRate = 1;

    /** メモリが足りないので、最大局面数と、残しておく推論の結果の数を減らす
     * @return 減らしたら true (もう下限なら false)
     */
    boolean reduceMemory() {
        final double next = Math.max(MEMORY_MIN_RATE, memoryRate * MEMORY_STEP);
        final boolean changed = next < memoryRate;
        memoryRate = next;
        return changed;
    }

    /** 残してある推論の結果を、今の上限まで古い順に捨てる (エンジンのスレッドで呼ぶ) */
    void trimEvalCache() {
        final Iterator<Table> i = evalCache.keySet().iterator();
        for (int over = evalCache.size() - maxEvalCache(); 0 < over; over--) {
            i.next();
            i.remove();
        }
    }

    /** 最善手が変わらなかったら終了する回数 の設定
     * @param maxNoChange 最善手が変わらなかったら終了する回数
     */
    public void maxNoChange(int maxNoChange) {
        this.maxNoChange = maxNoChange;
    }

    /** 最善手が変わらなかったら終了する回数 の取得
     * @return 最善手が変わらなかったら終了する回数
     */
    public int maxNoChange() {
        return this.maxNoChange;
    }

    /** 反復深化で最善手が続けて変わらなかった深さの数 */
    public int nowNoChange = 0;

    /** 読みの深さ の設定
     * @param maxLevel 読みの深さ (1未満の場合は 1 にする)
     */
    public void maxLevel(int maxLevel) {
        this.maxLevel = Math.max(1,maxLevel);
    }

    /** 読みの深さ の取得
     * @return 読みの深さ
     */
    public int maxLevel() {
        return this.maxLevel;
    }

    /** 読みの最大幅 の設定
     * @param maxSon 読みの最大幅 (1未満の場合は 1 にする)
     */
    public void maxSon(int maxSon) {
        this.maxSon = Math.max(1,maxSon);
    }

    /** 読みの最大幅 の取得
     * @return 読みの最大幅
     */
    public int maxSon() {
        return this.maxSon;
    }

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_explorer";
    }

    /** コンストラクタ
     * @param tensoInterface TensorFlow のインタフェース
     * @param topOpBadTeableSet ダメな手の局面テーブルのセット
     */
    public EngineExplorerMinMax(TensoInterface tensoInterface, Set<AbstractTable> topOpBadTeableSet) {
        super();
        this.tensoInterface = tensoInterface;
        this.topOpBadTeableSet = topOpBadTeableSet;
        this.refreshBadTables();
    }

    /** ダメなテーブルのセット (StatusManager と共有しており、対局後に追加される) */
    private final Set<AbstractTable> topOpBadTeableSet;

    /** 探索中に参照するダメなテーブル (createNow のたびに topOpBadTeableSet から作り直す) */
    final Set<Table> badTables = new HashSet<>();

    /** ダメなテーブルを読み直す */
    final void refreshBadTables() {
        badTables.clear();
        for (AbstractTable addTable : topOpBadTeableSet) {
            badTables.add(addTable.table);
        }
    }

    /**
     * ダメなテーブルの評価値。
     * ダメなテーブルは「その手を指した後の局面」なので、指した側 (= 手番でない側) にとって最悪の値にする。
     * @param table ダメな手の局面テーブル
     * @return 手番が後手(先手が指した後)なら MIN_VALUE、手番が先手(後手が指した後)なら MAX_VALUE
     */
    static float badEval(Table table) {
        return (table.getSide() == 1) ? EngineExplorerMinMax.MIN_VALUE : EngineExplorerMinMax.MAX_VALUE;
    }

    /**
     * ダメなテーブルか？
     * @param table 局面テーブル
     * @return true:ダメなテーブル
     */
    public boolean isBadTable(Table table) {
        return badTables.contains(table);
    }

    /** 時間制限がある場合の読みの深さの上限 */
    public static final int MAX_DEPTH = 64;

    /** 静止探索 (駒の取り合い) の最大の深さ */
    public static final int MAX_QUIESCE_DEPTH = 8;

    /** 前の自分の手番から評価値 (勝率) がこれ以上動いたら、または深く読んでこれ以上悪くなったら、考える時間を延長する。
     * 0.07 は互角の付近で約 170 点。0.15 では、やねうら王に負けた対局の悪手の前後 (最大 0.108) でも延長しなかった */
    static final float EXTEND_SWING = 0.07f;

    /** 前の自分の手番の局面 (対局の探索だけ。まだ無ければ null) */
    Table lastRoot = null;

    /** 前の自分の手番で読んだ評価値 (先手の勝率) */
    float lastEval = 0.5f;

    /**
     * 前の自分の手番から評価が大きく動いたか。
     * 同じ対局で、1 つ前の自分の手番も探索していたときだけ比べる
     * (定跡や詰み探索で指した手の後や、新しい対局では比べない)
     * @param prevRoot 今の対局での、1 つ前の自分の手番の局面 (無ければ null)
     * @return 大きく動いたなら true
     */
    final boolean isEvalSwing(Table prevRoot) {
        final EngineResponse now = this.getNow();
        return (bestMove != null) && (now != null) && (prevRoot != null) && prevRoot.equals(lastRoot)
                && (EXTEND_SWING <= Math.abs(Math.clamp(now.eval(), 0f, 1f) - Math.clamp(lastEval, 0f, 1f)));
    }

    /**
     * 深く読んだら、1 つ前の深さより評価が大きく悪くなったか。
     * 残りの手をまだ読み終えていないので、代わりの手を探す時間が要る
     * @param prevScore 1 つ前の深さの評価値 (まだ無ければ NaN)
     * @param orNode true: 先手番
     * @return 大きく悪くなったなら true
     */
    private boolean isEvalDrop(float prevScore, boolean orNode) {
        if ((rootNext == 0) || Float.isNaN(prevScore)) {
            return false;  // この深さで読み終えた手が無い、または比べる値が無い
        }
        final float diff = Math.clamp(prevScore, 0f, 1f) - Math.clamp(iterationBestScore, 0f, 1f);
        return EXTEND_SWING <= (orNode ? diff : -diff);
    }

    /** 現在の深さで読むルートの手 (読む順)。時間を延長したときに、続きから読むために残す */
    private MinMaxEvalTable[] rootOrder = null;

    /** rootOrder のうち、次に読む手の番号 (0 は、現在の深さで読み終えた手が無い) */
    private int rootNext = 0;

    /** 現在の深さで読み終えたルートの手のうち、幅に数えた手の数 */
    private int rootQuiet = 0;

    /** 時間を延長したか。延長中は、局面数の上限に達しても読みを捨てて続ける */
    private boolean extended = false;

    /** 1 手だけで局面数の上限に達して、読み切れずに飛ばしたルートの手があるか */
    private boolean rootSkipped = false;

    /** 局面数の上限に達したか */
    private boolean isFactoryFull() {
        return maxTableFactory() <= factory.size();
    }

    /**
     * ルート局面とその子局面だけを残して、ほかの局面を捨てる (局面数の上限に達した後も、読みを続けるため)。
     * 推論の結果は evalCache に残るので、同じ局面をもう一度読んでも、多くは推論し直さない
     * @param root ルート局面の評価テーブル
     */
    private void releaseFactory(MinMaxEvalTable root) {
        factory.clear();
        pendingList.clear();
        factory.put(root.table, root);
        if (root.childCache == null) {
            return;
        }
        for (MinMaxEvalTable child : root.childCache) {
            child.childCache = null;
            child.ttBest = null;
            factory.putIfAbsent(child.table, child);
        }
    }

    /** 現在の深さでの最善手 (反復深化の深さごとに作り直す) */
    private MinMaxEvalTable iterationBest = null;

    /** 現在の深さでの最善手の評価値 */
    private float iterationBestScore = 0.5f;

    /** 反復深化で αβ 探索を行い、最善手を指す
     * <ul>
     * <li>時間制限がある場合 (targetTime &gt; 0) は、時間いっぱいまで深くする (上限 MAX_DEPTH)。</li>
     * <li>前の自分の手番から評価が大きく動いていたら、または深く読んで評価が急落したら、
     *     extendedTargetTime まで 1 回だけ延長し、まだ読んでいない手を続きから読む。
     *     局面数の上限に達して止まったときも延長する。</li>
     * <li>時間制限がない場合は maxLevel() の深さまで読む。</li>
     * <li>最善手が maxNoChange() 回の深さ続けて変わらなかったら終了する。</li>
     * </ul>
     * 途中の最善手は checkNoChange() で随時 setNow() する
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        AbstractTable table = r.addTableList().getLast();
        //
        List<AbstractTable> displayList;
        if (r.display()) {
            // 表示モードの時はこちら
            // 先頭に前局面を乗せる
            displayList = new ArrayList<>();
            displayList.addFirst(r.addTableList().getFirst());
        } else {
            displayList = null;
        }
        //
        // 前回の探索結果を消し、ダメなテーブルを読み直す (対局後に追加された分も反映する)
        factory.clear();
        pendingList.clear();
        refreshBadTables();
        //
        pastMyTables = pastMyTables(r.addTableList());  // 往復の判定に使う、自分の手番だった局面
        MinMaxEvalTable root =
                new MinMaxEvalTable(table.table, 0.5f, r.turn());
        factory.put(root.table, root);
        //
        nowNoChange = 0;  // 変更なしの回数
        bestMove = null;  // 初めは消す
        this.targetTime(r.targetTime());  // run() を通らずに呼ばれた場合も時間制限を効かせる
        // 時間制限があるときは、最後に「相手の詰みを見逃さない確認」をする時間を残しておく
        long realTarget = this.targetTime();
        if (0 < realTarget) {
            this.targetTime(searchTarget(realTarget));
        }
        final boolean isMatch = (0 < realTarget) && !r.display();
        final int prevIndex = r.addTableList().size() - 3;  // 1 つ前の自分の手番
        final Table prevRoot = (isMatch && (0 <= prevIndex)) ? r.addTableList().get(prevIndex).table : null;
        final int lastDepth = (0 < this.targetTime()) ? MAX_DEPTH : this.maxLevel();
        final boolean orNode = table.table.getSide() == 0;
        MinMaxEvalTable prevBest = null;
        float prevScore = Float.NaN;  // 1 つ前の深さの評価値
        boolean resume = false;  // true: 同じ深さの続きから読む
        extended = false;
        rootSkipped = false;
        for (int depth  = 1; depth <= lastDepth; depth++) {
            if (!resume) {
                iterationBest = null;
                rootNext = 0;
            }
            resume = false;
            // 窓は毎回全開にする
            // (浅い読みの値で窓を絞ると、深く読んで悪くなったときに正しい手が選べない)
            float eval = alphaBeta(root, r.turn(), depth,
                    EngineExplorerMinMax.MIN_VALUE, EngineExplorerMinMax.MAX_VALUE,
                    table.table, displayList);
            //
            // 時間切れや局面数の上限で止まっても、評価が大きく動いていたら 1 回だけ延長して、同じ深さの続きを読む
            if (isMatch && !extended && (realTarget < r.extendedTargetTime())
                    && this.queueIsEmpty() && this.isAborted()) {
                final boolean drop = isEvalDrop(prevScore, orNode);
                if (drop || isEvalSwing(prevRoot)) {
                    extended = true;
                    realTarget = r.extendedTargetTime();
                    this.targetTime(searchTarget(realTarget));
                    if (isFactoryFull()) {
                        releaseFactory(root);
                    }
                    if (0 < rootNext) {
                        resume = true;  // 読み終えた手は読み直さない
                    } else {
                        root.ttBest = bestMove;  // 今の最善手から読み直す
                    }
                    notifyExtend(r, drop ? prevScore : lastEval);
                    depth--;
                    continue;
                }
            }
            //
            // 最後に走らせることで必ず１回は回す
            if (this.isInterruptOrTimeout()  // 時間切れ・割り込み (途中の深さの結果は setNow 済み)
                    || isFactoryFull()  // これ以上深く読めない
                    || rootSkipped  // 1 手だけで上限に達するので、これ以上深く読めない
                    || (eval <= EngineExplorerMinMax.MIN_VALUE)  // 詰みが見つかった
                    || (EngineExplorerMinMax.MAX_VALUE <= eval)) {
                break;
            }
            nowNoChange = (bestMove == prevBest) ? (nowNoChange + 1) : 0;
            prevBest = bestMove;
            prevScore = (iterationBest != null) ? iterationBestScore : Float.NaN;
            if (maxNoChange() <= nowNoChange) {
                break;  // 最善手が変わらなくなった
            }
        }
        //
        // 選んだ手を指すと相手に詰みがあるなら、詰まされない手に替える
        if (0 < realTarget) {
            this.targetTime(mateCheckTarget(realTarget, r.extendedTargetTime(), EngineClock.now()));
            avoidMatedMove(root, r.turn(), table.table, displayList);
        }
        //
        // 次の自分の手番で、評価が大きく動いたかを比べるために残す
        if (isMatch && (bestMove != null)) {
            lastRoot = table.table;
            lastEval = this.getNow().eval();
        }
        //
        // 全消しする。
        // 過去の手を残しても良いが、
        // そうするとteが正しくなくなる問題が出たのでやめました
        factory.clear();
    }

    /** 相手の詰みの確認に使う時間を除いた、読みを終える時刻
     * @param realTarget 思考を終える時刻
     * @return 読みを終える時刻
     */
    static long searchTarget(long realTarget) {
        final long rest = realTarget - EngineClock.now();
        return realTarget - Math.clamp((long) (rest * MATE_CHECK_RATIO), 0, MATE_CHECK_MAX_MS);
    }

    /** 考える時間を延長したことを GUI に知らせる
     * @param r 将棋エンジンへの要求
     * @param before 大きく動く前の評価値
     */
    final void notifyExtend(EngineRequest r, float before) {
        try {
            r.forResult().send(new GUIMessage(String.format(Locale.ROOT,
                    "extend time: %.3f -> %.3f", before, this.getNow().eval())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 相手の詰みの確認に残しておく時間の割合 (残り時間に対して) */
    private static final double MATE_CHECK_RATIO = 0.2;

    /** 相手の詰みの確認に残しておく時間の上限 (ミリ秒) */
    private static final long MATE_CHECK_MAX_MS = 3000;

    /** 相手の詰みを確認する候補の手の数 (最善手を含む) */
    static final int MATE_CHECK_MOVES = 5;

    /** 相手の詰みの確認で、1 手あたりに読む最大局面数 */
    static final int MATE_CHECK_MAX_TABLE = 50_000;

    /** 相手の詰みの確認に、最低限使う時間 (ミリ秒)。延長してよい時刻までなら、読みの時間が短くてもこれだけは確かめる */
    static final long MATE_CHECK_MIN_MS = 1500;

    /**
     * 相手の詰みの確認を終える時刻。
     * 読みを終えた時点で残りが MATE_CHECK_MIN_MS より短ければ、延長してよい時刻 (extendedTarget) までは延ばす
     * @param realTarget 思考を終える時刻
     * @param extendedTarget 延長してよい時刻 (延長しない場合は realTarget と同じ。realTarget より前にはできない)
     * @param nowMs 今の時刻 (ミリ秒)
     * @return 確認を終える時刻
     */
    static long mateCheckTarget(long realTarget, long extendedTarget, long nowMs) {
        return Math.clamp(nowMs + MATE_CHECK_MIN_MS, realTarget, extendedTarget);
    }

    /** 相手の詰みの確認に使う詰み探索 (時間切れや割り込みでやめる) */
    private final PnDnSearch mateChecker = new PnDnSearch() {
        @Override
        public boolean isEnd() {
            return EngineExplorerMinMax.this.isInterruptOrTimeout();
        }
    };

    /**
     * 選んだ手を指すと相手に詰みがあるなら、詰まされない手に替える (相手の詰みを見逃さない確認)。
     * 探索の深さより長い相手の詰みを見逃さないために、手を決めた後で詰み探索で確かめる。
     * 最善手から順に、評価の良い手を MATE_CHECK_MOVES 手まで確かめる
     * @param root ルート局面の評価テーブル
     * @param turn 手数
     * @param rootTable ルート局面の局面テーブル
     * @param displayList GUIでの表示用リスト (表示しない場合は null)
     */
    private void avoidMatedMove(MinMaxEvalTable root, int turn, Table rootTable, List<AbstractTable> displayList) {
        final MinMaxEvalTable best = bestMove;
        if ((best == null) || (root.childCache == null) || best.table.equals(rootTable)) {
            return;  // 手が無い、または勝ち宣言
        }
        if ((best.eval <= EngineExplorerMinMax.MIN_VALUE) || (EngineExplorerMinMax.MAX_VALUE <= best.eval)) {
            return;  // 読みの中で勝ち負けが決まっている
        }
        // 候補: 最善手、続けて評価の良い順
        final MinMaxEvalTable[] sorted = root.childCache.clone();
        Arrays.sort(sorted);
        final List<MinMaxEvalTable> candidates = new ArrayList<>(MATE_CHECK_MOVES);
        candidates.add(best);
        for (MinMaxEvalTable c : sorted) {
            if (MATE_CHECK_MOVES <= candidates.size()) {
                break;
            }
            if (c != best) {
                candidates.add(c);
            }
        }
        final MinMaxEvalTable chosen = chooseNotMated(candidates);
        if ((chosen == null) || (chosen == best)) {
            return;  // 最善手のままで良い、または全部詰まされる
        }
        bestMove = chosen;
        changeDisplayList(displayList, chosen);
        this.setNow(new EngineResponse(
                turn, rootTable, chosen.table, EngineExplorerMinMax.class, displayList, chosen.eval));
    }

    /** ディスプレイリストの末尾に追加する。同じ局面が既にあれば、古い方を消す (末尾が最後に選んだ手になる)。
     * MinMaxEvalTable.equals() は評価値が同じなら違う手でも true になるので、contains() は使わず局面だけで比べる。
     * 先頭は指す前の局面なので消さない
     * @param displayList GUIでの表示用リスト (表示しない場合は null)
     * @param target 追加するもの (null なら何もしない)
     */
    public static void changeDisplayList(List<AbstractTable> displayList, AbstractTable target) {
        if ((displayList == null) || (target == null)) {
            return;
        }
        if (!displayList.isEmpty()) {
            displayList.subList(1, displayList.size()).removeIf(x -> x.table.equals(target.table));
        }
        displayList.add(target);
    }

    /**
     * 候補の手を順に見て、指した後に相手の詰みが見つからない最初の手を返す。
     * 時間切れで確かめられなかった手は、詰まされると分かった手よりはましなので、そのまま返す
     * @param candidates 候補の手 (指した後の局面。相手の手番)
     * @return 詰まされない手 (全部詰まされる場合は null)
     */
    MinMaxEvalTable chooseNotMated(List<MinMaxEvalTable> candidates) {
        for (MinMaxEvalTable c : candidates) {
            final Boolean known = knownMate(c.table);
            if (known != null) {
                if (!known) {
                    return c;  // ほかの係がもう確かめていて、相手の詰みは無かった
                }
                continue;  // ほかの係が、相手の詰みを見つけていた: 次の候補へ
            }
            if (this.isInterruptOrTimeout()) {
                return c;  // 時間切れ: 確かめられない
            }
            final PnDnTable mate = mateChecker.createNow(c.table, MATE_CHECK_MAX_TABLE);
            if ((mate == null) || (mate.getPn(0) != 0)) {
                return c;  // 相手の詰みは見つからなかった
            }
            // 相手に詰みがある: 次の候補へ
        }
        return null;
    }

    /**
     * 指した後の局面で相手に詰みがあるかを、ほかの係 (詰み確認係など) がもう確かめていれば、その結果を返す
     * @param afterMove 指した後の局面 (相手の手番)
     * @return true: 相手に詰みがある、false: MATE_CHECK_MAX_TABLE 局面以上読んで詰みが無かった、null: 分からない
     */
    Boolean knownMate(Table afterMove) {
        return null;
    }

    /** 駒を、少し前にいたマスへ戻す手 (同じ駒の往復) の罰点 (勝率で 3%) */
    static final float UNDO_PENALTY = 0.03f;

    /** 往復とみなす範囲 (自分の手の数)。この手数の間にいたマスへ戻る手に罰点を付ける */
    static final int UNDO_WINDOW = 8;

    /** 往復の判定に使う、自分の手番だった局面 (2 手前、4 手前、…、UNDO_WINDOW 手分) */
    List<Table> pastMyTables = List.of();

    /**
     * 対局の履歴から、自分の手番だった局面を新しい順に取り出す (2 手前から UNDO_WINDOW 手分)
     * @param history 対局の履歴 (最後が今の局面)
     * @return 自分の手番だった局面 (履歴が足りなければ、ある分だけ)
     */
    static List<Table> pastMyTables(List<? extends AbstractTable> history) {
        final List<Table> list = new ArrayList<>(UNDO_WINDOW);
        for (int i = 1; i <= UNDO_WINDOW; i++) {
            final int index = history.size() - 1 - 2 * i;  // 最後 (size - 1) から 2i 手前
            if (index < 0) {
                break;
            }
            list.add(history.get(index).table);
        }
        return list;
    }

    /**
     * 駒を少し前にいたマスへ戻す手 (同じ駒の往復) なら、評価値に罰点を付ける
     * @param root 指す前の局面 (ルート局面)
     * @param child 指した後の局面
     * @param score 読んだ評価値 (先手の勝率。詰みは ±10)
     * @param orNode true: 先手が指した
     * @return 罰点を付けた評価値
     */
    float penalizeUndo(Table root, Table child, float score, boolean orNode) {
        if ((score <= MIN_VALUE) || (MAX_VALUE <= score)) {
            return score;  // 詰みの値はそのまま
        }
        if (!isReturnMove(root, child, pastMyTables, orNode ? 0 : 1)) {
            return score;
        }
        return orNode ? (score - UNDO_PENALTY) : (score + UNDO_PENALTY);
    }

    /**
     * 駒を少し前にいたマスへ戻す手か。
     * 動かした先のマスに、自分の手番だった少し前の局面で同じ駒 (種類と成り) がいて、
     * 今の局面ではそこを離れているなら、往復 (その間の手が無駄になった手損) とみなす。
     * 駒を取る手と打つ手、後ろに下がれない駒 (成っていない歩、香、桂) の手は、往復ではないので対象にしない
     * @param root 指す前の局面
     * @param child 指した後の局面
     * @param past 自分の手番だった少し前の局面
     * @param side 指した側 (0: 先手、1: 後手)
     * @return 往復なら true
     */
    static boolean isReturnMove(Table root, Table child, List<Table> past, int side) {
        if (past.isEmpty() || (root.getTegomaNum(side) != child.getTegomaNum(side))) {
            return false;  // 駒を取った (持ち駒が増えた) か、打った (減った)
        }
        // 動かした先のマス: 指した後に自分の駒があり、指す前とは違うマス
        for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
            final byte koma = child.getKoma(pos);
            if ((koma == TableDefine.pNull) || (Table.isSideKoma(koma) != side) || (koma == root.getKoma(pos))) {
                continue;
            }
            if (Table.getKomaNari(koma) <= TableDefine.pN) {
                return false;  // 歩、香、桂は後ろに下がれないので戻れない (同じマスに来たのは別の駒)
            }
            for (Table p : past) {
                if (p.getKoma(pos) == koma) {
                    return true;  // 少し前にこのマスにいた駒が戻ってきた
                }
            }
            return false;
        }
        return false;
    }

    /**
     * αβ狩りをする
     * @param table 探索する局面の評価テーブル
     * @param baseLevel 手数
     * @param depth 残りの読み深さ
     * @param alpha α値
     * @param beta β値
     * @param isFirst ルート局面の局面テーブル (２手目以降は null)
     * @param displayList GUIでの表示用リスト (表示しない場合は null)
     * @return 評価値
     */
    protected float alphaBeta(
            MinMaxEvalTable table,
            int baseLevel,
            int depth,
            float alpha,
            float beta,
            Table isFirst,
            List<AbstractTable> displayList) {
        //
        if ((isFirst == null) && isBadTable(table.table)) {
            // ダメなテーブルは展開せず、指した側にとって最悪の値を返す (ルートは対象外)
            return table.staticEval;
        }
        // 置換表: 同じ局面を同じ深さで読んであれば、その値を使う。
        // ルートは最善手を選び直す (往復の罰点も付く) ので、必ず読む
        if ((isFirst == null) && table.canUseTt(depth, alpha, beta)) {
            return table.ttValue();
        }
        if (depth <= 0) {  // 深さ制限: 駒の取り合いだけ読み切る
            final float q = quiesce(table, baseLevel, alpha, beta, MAX_QUIESCE_DEPTH);
            if (!this.isAborted()) {  // 途中で止まった値は残さない
                table.storeTt(0, q, alpha, beta);
            }
            return q;
        }
        if (isFactoryFull()) {  // サイズ制限
            return table.staticEval;
        }
        //
        // 合法手を入手して評価値に替えたあと sorted してリストに返す
        // [高速化] 反復深化で同じ局面を何度も展開するので、子局面は生成順のままキャッシュする。
        // 評価値は探索中に更新されるので、ソートは毎回行う。
        MinMaxEvalTable[] children = table.childCache;
        if (children == null) {
            List<MinMaxEvalTable> created = table.table.createChild(
                    (x) -> findTableDeferred(x, baseLevel)); // findTableDeferred 内で clone を取る
            evaluatePending(); // 新しく作った子局面をまとめて推論する
            children = created.toArray(new MinMaxEvalTable[0]);
            if (this.queueIsEmpty()) {
                // 割り込みが来ていると findTable が null を返して欠けるのでキャッシュしない
                table.childCache = children;
            }
        } else {
            children = children.clone(); // キャッシュ側の並びは変えない
        }
        boolean orNode = table.table.getSide() == 0;  //true:先手, false:後手
        float lowValue = orNode ? EngineExplorerMinMax.MIN_VALUE : EngineExplorerMinMax.MAX_VALUE;
        //
        // 勝敗の判定はソートの前に行う
        // (勝ち宣言の子局面は手番が親と同じなので、他の子局面と比較できない)
        if (children.length == 0) {  // 詰んだ (手番側の負け)
            return lowValue;
        }
        if (TableDefine.checkWinTeTableList(table.table, Arrays.asList(children))) {
            // 勝利した (相手玉を取れる、または入玉宣言で手番側の勝ち)
            return orNode ? EngineExplorerMinMax.MAX_VALUE : EngineExplorerMinMax.MIN_VALUE;
        }
        Arrays.sort(children); // 評価値でソート (安定ソート)
        moveToFront(children, table.ttBest); // 前に一番良かった手から読む
        MinMaxEvalTable[] minMaxList = children;
        //
        final float startAlpha = alpha;  // 置換表に入れる値の種類を決めるのに使う
        final float startBeta = beta;
        float value = lowValue;
        MinMaxEvalTable best = null;
        int quietNum = 0;
        int first = 0;
        if (isFirst != null) {
            if (0 < rootNext) {  // 時間を延長した: 同じ深さの、まだ読んでいない手から続ける
                minMaxList = rootOrder;
                first = rootNext;
                quietNum = rootQuiet;
                best = iterationBest;
                value = iterationBestScore;
                if (orNode) {
                    alpha = Math.max(alpha, value);
                } else {
                    beta = Math.min(beta, value);
                }
            } else {
                rootOrder = minMaxList;
            }
        }
        for (int i = first; i < minMaxList.length; i++) {
            final MinMaxEvalTable forTable = minMaxList[i];
            // 幅チェック: 駒を取る手と王手は幅に関係なく必ず読む
            if (!isTactical(table.table, forTable.table)) {
                quietNum++;
                if (maxSon() < quietNum) {
                    continue;
                }
            }
            float score = alphaBeta(
                    forTable, baseLevel + 1, depth - 1,
                    alpha, beta, null, displayList);
            if ((isFirst != null) && extended && isFactoryFull() && !this.isInterruptOrTimeout()) {
                // 延長中に局面数の上限に達した: ほかの手の読みを捨てて、この手を読み直す
                releaseFactory(table);
                score = alphaBeta(
                        forTable, baseLevel + 1, depth - 1,
                        alpha, beta, null, displayList);
                if (isFactoryFull() && !this.isInterruptOrTimeout() && (0 < rootNext)) {
                    // この手だけで上限に達する: 読み切れないので飛ばして、次の手を読む
                    releaseFactory(table);
                    rootSkipped = true;
                    continue;
                }
            }
            if (isFirst != null) {
                score = penalizeUndo(table.table, forTable.table, score, orNode);  // 駒の往復は少し悪く見る
            }
            if (this.isAborted()) {
                // 途中で止まった読みの値は信用できないので使わない
                // (ただし、まだ１手も無いなら何もないよりは良いので採用する)
                if ((isFirst != null) && (bestMove == null)) {
                    checkNoChange(forTable, score, baseLevel, isFirst, orNode, displayList);
                }
                return orNode ? Math.max(value, score) : Math.min(value, score);
            }
            forTable.eval = score;  // 次の深さで良い手から読むための並び替え用
            checkNoChange(forTable, score, baseLevel, isFirst, orNode, displayList);
            if (isFirst != null) {
                rootNext = i + 1;
                rootQuiet = quietNum;
            }
            if (orNode ? (value < score) : (score < value)) {
                best = forTable;
            }
            if (orNode) { // orノード
                value = Math.max(value, score);
                alpha = Math.max(alpha, value);
            } else {
                value = Math.min(value, score);
                beta = Math.min(beta, value);
            }
            if (beta <= alpha) {  // αβカット (勝ちが見つかった場合もここで抜ける)
                break;
            }
        }
        // 手番側から見て窓に届かなかったときは、どの手が良いか分からないので、前の最善手を残す
        if ((best != null) && (orNode ? (startAlpha < value) : (value < startBeta))) {
            table.ttBest = best;
        }
        if (isFirst == null) {  // ルートの値は往復の罰点が入っているので残さない
            table.storeTt(depth, value, startAlpha, startBeta);
        }
        return value;
    }

    /**
     * 指定した手を先頭に動かす (ほかの手の順番は変えない)
     * @param children 子局面の配列
     * @param first 先頭にする手 (null や、配列に無い場合は何もしない)
     */
    private static void moveToFront(MinMaxEvalTable[] children, MinMaxEvalTable first) {
        if (first == null) {
            return;
        }
        for (int i = 0; i < children.length; i++) {
            if (children[i] == first) {
                System.arraycopy(children, 0, children, 1, i);
                children[0] = first;
                return;
            }
        }
    }

    /**
     * 静止探索: 駒を取る手だけを読み、駒の取り合いが落ち着いた局面の評価値を返す
     * (読みの末端で駒を取られっぱなしになる水平線効果を防ぐ)
     * @param table 探索する局面の評価テーブル
     * @param baseLevel 手数
     * @param alpha α値
     * @param beta β値
     * @param qDepth 残りの静止探索の深さ
     * @return 評価値
     */
    protected float quiesce(MinMaxEvalTable table, int baseLevel, float alpha, float beta, int qDepth) {
        final float standPat = table.staticEval;  // 何も取らない場合の評価値
        if ((qDepth <= 0)
                || isFactoryFull()
                || this.isInterruptOrTimeout()) {
            return standPat;
        }
        final Table parent = table.table;
        final boolean orNode = parent.getSide() == 0;
        if (orNode) {
            if (beta <= standPat) {
                return standPat;
            }
            alpha = Math.max(alpha, standPat);
        } else {
            if (standPat <= alpha) {
                return standPat;
            }
            beta = Math.min(beta, standPat);
        }
        //
        // 駒を取る手 (手番側の持ち駒が増える手) だけを集める
        final int mover = parent.getSide();
        final int handNum = parent.getTegomaNum(mover);
        List<MinMaxEvalTable> captures = parent.createChild(
                (x) -> (handNum < x.getTegomaNum(mover)) ? findTableDeferred(x, baseLevel) : null);
        evaluatePending();
        if (captures.isEmpty()) {
            return standPat;
        }
        MinMaxEvalTable[] children = captures.toArray(new MinMaxEvalTable[0]);
        Arrays.sort(children);
        //
        float value = standPat;
        for (MinMaxEvalTable child : children) {
            float score = quiesce(child, baseLevel + 1, alpha, beta, qDepth - 1);
            if (orNode) {
                value = Math.max(value, score);
                alpha = Math.max(alpha, value);
            } else {
                value = Math.min(value, score);
                beta = Math.min(beta, value);
            }
            if ((beta <= alpha) || this.isAborted()) {
                break;
            }
        }
        return value;
    }

    /**
     * 読みを打ち切るべきか？ (時間切れ・割り込み・局面数の上限)
     * 打ち切った読みの値は浅い評価が混ざって信用できないので、最善手の更新には使わない
     * @return true: 打ち切る
     */
    private boolean isAborted() {
        return this.isInterruptOrTimeout() || isFactoryFull();
    }

    /**
     * 駒を取る手、または王手か？ (幅の制限をかけずに必ず読む手)
     * @param parent 指す前の局面テーブル
     * @param child 指した後の局面テーブル
     * @return true: 駒を取る手、または王手
     */
    static boolean isTactical(Table parent, Table child) {
        final int mover = parent.getSide();
        if (parent.getTegomaNum(mover) < child.getTegomaNum(mover)) {
            return true;  // 駒を取った
        }
        final int ou = child.getMyOu(1 - mover);
        return (0 <= ou) && (ou < TableDefine.B_MAX * TableDefine.B_MAX)
                && AllBitboard.isAttacked(child, ou, mover);  // 王手
    }

    /**
     * ルート局面の最善手が変わったかチェックする
     * 現在の深さでの最善手より良ければ最善手を差し替えて setNow() する
     * @param forTable 評価した子局面の評価テーブル
     * @param score 子局面を読んだ評価値
     * @param baseLevel 手数
     * @param isFirst ルート局面の局面テーブル (２手目以降は null で、その場合は何もしない)
     * @param orNode true:先手番 (OR ノード)、 false:後手番 (AND ノード)
     * @param displayList GUIでの表示用リスト (表示しない場合は null)
     */
    public void checkNoChange(
            MinMaxEvalTable forTable, float score, int baseLevel, Table isFirst, boolean orNode,
            List<AbstractTable> displayList) {
        if (isFirst == null) { // 次に指す手だけを考える
            return;
        }
        if ((iterationBest == null)
                || (orNode && (iterationBestScore < score))
                || (!orNode && (score < iterationBestScore))) {
            iterationBest = forTable;
            iterationBestScore = score;
            bestMove = forTable; // best moveを差し替える
            //
            changeDisplayList(displayList, bestMove);
            //
            // 候補として途中結果を入れておく
            this.setNow(new EngineResponse(
                    baseLevel, isFirst, bestMove.table, EngineExplorerMinMax.class,
                    displayList, score));
        }
    }

    /** まだ推論していない評価テーブルのリスト (evaluatePending() でまとめて推論する) */
    private final List<MinMaxEvalTable> pendingList = new ArrayList<>();

    /**
     * テーブルの評価値を得る (推論は後でまとめて行う版)
     * 工場にあればそれを返し、無ければ工場に追加する。
     * 新しく追加したものは評価値を仮の 0.5f にして pendingList に積むので、
     * 使う前に evaluatePending() を呼ぶこと
     * @param child 子局面の局面テーブル
     * @param nowLevel 手数
     * @return 子局面の評価テーブル (新しい要求が来ている場合は null)
     */
    protected MinMaxEvalTable findTableDeferred(Table child, int nowLevel) {
        if (! this.queueIsEmpty()) {
            return null; // 新しい要求が来たのであれば以降処理はしない
        }
        MinMaxEvalTable value = factory.get(child);  // 工場から取って来る
        if (value == null) {
            Table cloneTable = child.clone();  // factoryに突っ込む前に変更されないようcloneを取る
            if (isBadTable(cloneTable)) {
                // ダメなテーブルは評価せず最悪の値にする
                value = new MinMaxEvalTable(cloneTable, badEval(cloneTable), nowLevel);
            } else {
                final Float cached = evalCache.get(cloneTable);
                if (cached != null) {
                    // 先読みや前の探索で推論済み
                    value = new MinMaxEvalTable(cloneTable, cached, nowLevel);
                } else {
                    // 評価値は evaluatePending() でまとめて求める
                    value = new MinMaxEvalTable(cloneTable, 0.5f, nowLevel);
                    pendingList.add(value);
                }
            }
            factory.put(cloneTable, value);
        }
        return value;
    }

    /**
     * pendingList にある評価テーブルをまとめて推論して、評価値を設定する
     * 評価値が取れない (モデルが無い) 場合は 0.5f のままにする
     */
    protected void evaluatePending() {
        if (pendingList.isEmpty()) {
            return;
        }
        List<Table> tables = new ArrayList<>(pendingList.size());
        for (MinMaxEvalTable pending : pendingList) {
            tables.add(pending.table);
        }
        Float[] results = this.tensoInterface.runCompiledModelBatch(tables);
        for (int i = 0; i < results.length; i++) {
            Float result = results[i];
            if (result != null && (!Float.isNaN(result))) {
                pendingList.get(i).eval = result;
                pendingList.get(i).staticEval = result;
                if (0 < maxEvalCache) {
                    evalCache.put(pendingList.get(i).table, result);
                }
            }
        }
        pendingList.clear();
    }

    /** 先読みで使う、結果を受け取らない SendListener */
    static final SendListener NOP_LISTENER = x -> { };

    /**
     * 相手の手番の間に読む (先読み)。
     * <ol>
     * <li>相手の手番の局面を読む。相手の応手と、それに対する自分の手の評価値が evalCache に溜まる。</li>
     * <li>相手の応手を、相手にとって良い順に PONDER_MOVES 手選び、
     *     それぞれを自分の手番の局面として読む (相手が実際に指したときの探索とほぼ同じ局面を推論しておく)。</li>
     * </ol>
     * 結果 (指し手) は使わない。推論の結果は evalCache に残り、相手が指した後の探索で使われる。
     * 次の要求が来たら isInterruptOrTimeout() が true になり、すぐにやめる
     * @param p 先読みの要求
     */
    @Override
    protected void ponder(EnginePonder p) {
        if (p.addTableList().isEmpty()) {
            return;  // 読む局面が無い
        }
        final Table root = p.addTableList().getLast().table;
        createNow(new EngineRequest(NOP_LISTENER, p.turn(),
                List.of(new AbstractTable(root)), false, 0));
        //
        for (Table reply : likelyReplies(root, PONDER_MOVES)) {
            if (this.isInterruptOrTimeout()) {
                return;
            }
            createNow(new EngineRequest(NOP_LISTENER, p.turn() + 1,
                    List.of(new AbstractTable(reply)), false, 0));
        }
    }

    /**
     * 相手が指しそうな手の後の局面を、相手にとって良い順に返す。
     * 評価値は evalCache から取る (推論していない手は後ろにする)
     * @param root 相手の手番の局面
     * @param count 返す数の上限
     * @return 相手が指した後の局面のリスト
     */
    List<Table> likelyReplies(Table root, int count) {
        final boolean senteToMove = root.getSide() == 0;
        final List<Table> replies = new ArrayList<>();
        final List<Float> evals = new ArrayList<>();
        for (AbstractTable child : root.createChild()) {
            if (child.table.equals(root)) {
                return new ArrayList<>();  // 相手がすぐに勝てる (読む必要がない)
            }
            final Float e = evalCache.get(child.table);
            if (e == null) {
                continue;  // 推論していない手 (読みで切り捨てられた手) は選ばない
            }
            replies.add(child.table);
            evals.add(e);
        }
        final Integer[] order = new Integer[replies.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        // 先手の手番なら先手の勝率が高い順、後手の手番なら低い順
        Arrays.sort(order, (a, b) -> senteToMove
                ? Float.compare(evals.get(b), evals.get(a))
                : Float.compare(evals.get(a), evals.get(b)));
        final List<Table> result = new ArrayList<>();
        for (int i = 0; (i < order.length) && (i < count); i++) {
            result.add(replies.get(order[i]));
        }
        return result;
    }
}
