package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.AllBitboard;
import com.github.tand0.shogio.util.EvalInfo;
import com.github.tand0.shogio.util.MaxMoves;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TensoInterface;
import com.github.tand0.shogio.util.MoveLabel;
import com.github.tand0.shogio.util.PolicyTenso;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 探索エンジン (モンテカルロ木探索、PUCT)。対局で使う。
 * <p>
 * 良さそうな手ほど何度も読み、一番多く読んだ手を指す。
 * モデルは勝率だけを返す (指し手の確率は返さない) ので、手の有望さ (事前確率) は、子局面の静的評価値から作る。
 * 駒を取った直後の静的評価値は、取り返される前なので良く見えすぎる。そこで、読んだ手の有望さは、読んだ値で付け直す。
 * 局面数の上限、読む幅、時間の延長、相手の詰みの確認、往復の罰点、ダメな手は、αβ 法の EngineExplorerMinMax と同じ。
 * maxLevel() と maxNoChange() は使わない
 * </p>
 */
public class EngineExplorerPuct extends EngineExplorerMinMax {

    /** PUCT の探索の広さ (大きいほど、あまり読んでいない手も読む) */
    static final double C_PUCT = Double.parseDouble(System.getProperty("shogio.tune.puct", "1.0"));

    /** 事前確率の温度 (小さいほど、静的評価値の良い手に集中する) */
    static final double PRIOR_TEMPERATURE = 0.05;

    /** Policy を有望さに混ぜる強さ (0 なら使わない) */
    static final double POLICY_RATE = Double.parseDouble(System.getProperty("shogio.policy.rate", "0.75"));

    /** Policy を混ぜるときの、事前確率の温度 */
    static final double POLICY_TEMPERATURE =
            Double.parseDouble(System.getProperty("shogio.policy.temperature", "0.15"));

    /** Policy の値の下限 (対数)。Policy がほとんど 0 の手も、読んだ値が良ければ読めるようにする */
    static final double POLICY_MIN_LOG = -8;

    /** Policy の順で何番目までの手を読む候補にするか (駒を取る手と王手は、順番に関係なく残す)。
     * floodgate の棋譜では、指された手の約 95% が 20 番目までに入る */
    static final int POLICY_MOVES = Integer.getInteger("shogio.policy.moves", 20);

    /** 勝率を、読み進めた局面だけ推論するかを決める Java のシステムプロパティ (標準は true。false で切る)。
     * 展開したときに子の勝率を推論しないので、同じ時間で多くの局面を読める (Policy が使えるときだけ)。
     * 切った探索との対局は、推論をタブレットと同じ速さにして 19 勝 0 敗 1 引き分け */
    public static final String LAZY_VALUE = "shogio.policy.lazy";

    /** まだ推論していない子の値を、親の値からどれだけ手番側に悪く見積もるか (勝率。LAZY_VALUE のときだけ使う) */
    static final double UNREAD_REDUCTION =
            Double.parseDouble(System.getProperty("shogio.policy.unread", "0.05"));

    /** 推論の計算中に、次に展開する局面を選ぶかを決める Java のシステムプロパティ (標準は true。false で切る)。
     * 1 回に多くの局面をまとめる推論 (GPU) で、勝率を後回しにするときだけ効く */
    public static final String ASYNC_INFER = "shogio.policy.async";

    /** 1 回にまとめて展開する局面の数 */
    static final int LEAVES = PolicyTenso.DEFAULT_LEAVES;

    /** 時間制限の無い要求 (GUI の表示モードなど) で考える時間の上限 (ミリ秒) */
    static final long NO_LIMIT_MS = 10_000;

    /** 詰み確認係に局面を渡す、読んだ回数 (これより少ない節は、まだ大事か分からないので渡さない) */
    static final int MATE_VISITS = 8;

    /** 詰み確認係が最初に読む局面数 */
    static final int MATE_BUDGET = 5_000;

    /** 読んだ回数が MATE_VISITS のこの倍になったら、詰み確認係にもっと深く読み直させる */
    static final int MATE_DEEPEN = 4;

    /** 詰み確認係が読み直すときの局面数 */
    static final int MATE_DEEP_BUDGET = 50_000;

    /** 節の値に、最善の応手の値を混ぜる割合 (残りは読んだ値の平均。平均だけだと、1 手だけある厳しい応手の値が薄まる) */
    static final double BEST_REPLY_RATE =
            Double.parseDouble(System.getProperty("shogio.tune.best", "0.8"));

    /** 最善の応手とみなすのに要る、読んだ回数の割合 (親の回数に対する %) */
    static final int BEST_REPLY_PERCENT = 10;

    /** 最善の応手とみなすのに要る、読んだ回数の下限 */
    static final int BEST_REPLY_VISITS = 4;

    /** 探索木の節。値は全部、先手の勝率 */
    static final class Node {
        /** 局面 */
        final Table table;
        /** 静的評価値 */
        float staticEval;
        /** 事前確率 (展開したときの静的評価値から作る。末端の値を求めるのに使う) */
        float prior;
        /** 今の有望さ (読んだ値から作り直した事前確率。select() のたびに付け直す) */
        double weight;
        /** Policy から求めた、有望さへの足し分 (対数。Policy が無ければ 0) */
        double policyBias;
        /** 往復の罰点 (ルートの手だけ) */
        float penalty;
        /** 駒を取る手か王手なら 1、そうでなければ -1、まだ調べていなければ 0 */
        private byte tactical;
        /** 子の節 (まだ展開していなければ null) */
        Node[] children;
        /** 子の有望さを付けるときの温度 (Policy を混ぜる節では変える) */
        double temperature = PRIOR_TEMPERATURE;
        /** 合法手を全部 children に入れたなら true (幅で切り捨てた手が無い) */
        boolean full;
        /** 静的評価値を推論済み (または、推論の要らない局面) なら true。false なら staticEval は親の値からの見積もり */
        boolean evaluated = true;
        /** 子の静的評価値を推論せずに展開したなら true */
        boolean lazy;
        /** 今のまとまりで展開を待っているなら true */
        boolean pending;
        /** 読んだ回数 */
        int visits;
        /** まとめて展開する間の、仮の負けの数 (同じ手ばかり選ばないようにする) */
        int virtualLoss;
        /** 読んだ値の合計 */
        double valueSum;
        /** 最善の応手の値を混ぜた値 (混ぜられる応手がまだ無ければ NaN) */
        float blended = Float.NaN;
        /** 千日手で引き分けになる局面なら true (ここで終わるので、展開しない) */
        boolean draw;
        /** 決まった勝ち負け (1: 先手の勝ち、-1: 後手の勝ち、0: 決まっていない) */
        int proof;

        /** コンストラクタ
         * @param table 局面
         * @param staticEval 静的評価値
         */
        Node(Table table, float staticEval) {
            this.table = table;
            this.staticEval = staticEval;
        }

        /** この節になる手が、駒を取る手か王手か (同じ判定を 2 回しないように覚えておく)
         * @param parent 指す前の局面
         * @return true: 駒を取る手か王手
         */
        boolean isTactical(Table parent) {
            if (tactical == 0) {
                tactical = (byte) (EngineExplorerMinMax.isTactical(parent, table) ? 1 : -1);
            }
            return tactical == 1;
        }

        /** 手番側から見た勝ちの印
         * @return 先手番なら 1、後手番なら -1
         */
        int win() {
            return (table.getSide() == 0) ? 1 : -1;
        }

        /** 読んだ値の平均 (静的評価値も 1 回分に数える)
         * @return 先手の勝率
         */
        private float average() {
            return (float) ((staticEval + valueSum) / (1 + visits));
        }

        /** 節の値 (読んだ値の平均に、最善の応手の値を混ぜたもの)
         * @return 先手の勝率
         */
        float mean() {
            return Float.isNaN(blended) ? average() : blended;
        }

        /** 十分に読んだ子の中で手番側に一番良い値を、読んだ値の平均に混ぜる (葉から根へ順に呼ぶ) */
        void blend() {
            blended = Float.NaN;
            if ((children == null) || (proof != 0)) {
                return;
            }
            final int min = Math.max(BEST_REPLY_VISITS, visits * BEST_REPLY_PERCENT / 100);
            float best = Float.NaN;
            for (Node y : children) {
                if ((y.proof != 0) || (y.visits < min)) {
                    continue;
                }
                final float value = y.mean();
                if (Float.isNaN(best) || (win() * (value - best) > 0)) {
                    best = value;
                }
            }
            if (!Float.isNaN(best)) {
                blended = (float) ((1 - BEST_REPLY_RATE) * average() + BEST_REPLY_RATE * best);
            }
        }

        /** GUI や将棋サーバに渡す評価値
         * @return 先手の勝率 (勝ち負けが決まっていれば ±10)
         */
        float eval() {
            return switch (proof) {
                case 1 -> MAX_VALUE;
                case -1 -> MIN_VALUE;
                default -> mean();
            };
        }
    }

    /** 探索木のルート (前の手番や先読みで読んだ分を使い回すために残す) */
    private Node tree = null;

    /** 対局の始めから今までの局面 (千日手の判定に使う。最後が探索木のルート) */
    private List<Table> history = List.of();

    /** 引き分け (千日手と最大手数) の値 (先手の勝率)。大会では引き分けは 0.5 勝なので 0.5 */
    static final float DRAW_RATE = 0.5f;

    /** 前に求めた Policy の結果。モデルの出力 (MoveLabel.SIZE 個) のままでは大きいので、合法手の分だけを残す
     * @param value 静的評価値 (先手の勝率)
     * @param bias 有望さへの足し分 (Table.createChild() の順)
     */
    private record KnownPolicy(float value, float[] bias) {
    }

    /** 推論の結果 (maxEvalCache()) のこの数分の 1 だけ、Policy の結果も残す (標準で 2 万局面、約 7 MB) */
    static final int KNOWN_POLICY_DIVISOR = 10;

    /** 前に求めた Policy の結果。手順が違っても同じ局面なら、推論し直さずに使う (展開を後回しにする探索だけ)。
     * 古く使われていないものから消す (LRU)。エンジンのスレッドだけが使う */
    private final LinkedHashMap<Table, KnownPolicy> knownPolicies = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Table, KnownPolicy> eldest) {
            return maxKnownPolicies() < size();
        }
    };

    /** 残しておく Policy の結果の数の上限
     * @return 上限 (0 は残さない)
     */
    private int maxKnownPolicies() {
        return maxEvalCache() / KNOWN_POLICY_DIVISOR;
    }

    /** 残してある推論と Policy の結果を、今の上限まで古い順に捨てる */
    @Override
    void trimEvalCache() {
        super.trimEvalCache();
        final Iterator<Table> i = knownPolicies.keySet().iterator();
        for (int over = knownPolicies.size() - maxKnownPolicies(); 0 < over; over--) {
            i.next();
            i.remove();
        }
    }

    /** 最大手数。達したら引き分け (無ければ MaxMoves.NONE) */
    private int maxMoves = MaxMoves.NONE;

    /** history の中に、それぞれの局面が出てきた回数 */
    private final Map<Table, Integer> historyCount = new HashMap<>();

    /** 探索木の節の数 (GUI への表示のため、ほかのスレッドからも読む) */
    private final AtomicInteger nodes = new AtomicInteger();

    /** true: 相手の詰みの確認に取っておく時間を、延長できるときは短くする (対局で比べるための設定。標準は false) */
    private static final boolean SHORT_MATE_KEEP = Boolean.getBoolean("shogio.tune.mate");

    /** 相手の詰みの確認に取っておく時間の上限 (ミリ秒)。確認が長引いても延長できるときに使う */
    static final long SHORT_MATE_KEEP_MS = 500;

    /**
     * 読みを終える時刻。確認はふつうすぐ終わるので、長引いたときに今までと同じ長さまで延ばせるなら、
     * 取っておく時間を短くして、そのぶん読む
     * @param target 思考を終える時刻
     * @param extendedTarget 延長してよい時刻
     * @param keep 今まで取っておいた時間 (ミリ秒)
     * @return 読みを終える時刻
     */
    static long shortKeepTarget(long target, long extendedTarget, long keep) {
        final long shortKeep = Math.min(keep, SHORT_MATE_KEEP_MS);
        return (target + keep - shortKeep <= extendedTarget) ? (target - shortKeep) : (target - keep);
    }

    /** 詰み確認係 (探索木の中の局面の詰みを、別のスレッドで調べる。最初に読むときにスレッドを立てる) */
    private final MateProver mateProver = new MateProver();

    /** この Java のシステムプロパティを true にすると、詰み確認係を使わない (詰み確認係を止めた版と比べる対局で使う) */
    public static final String NO_MATE_PROVER = "shogio.noMateProver";

    /** true: 詰み確認係を使う */
    private volatile boolean useMateProver = !Boolean.getBoolean(NO_MATE_PROVER);

    /** true: 今の探索で、詰み確認係に局面を渡す (詰み確認係を使い、根が終盤のとき。search() で決める) */
    private boolean mateActive;

    /** true: 勝率を、読み進めた局面だけ推論する */
    private volatile boolean lazyValue = Boolean.parseBoolean(System.getProperty(LAZY_VALUE, "true"));

    /** 勝率を、読み進めた局面だけ推論するかを設定する
     * @param lazy true: 読み進めた局面だけ推論する (Policy が使えなければ、今まで通り子を全部推論する)
     */
    public void lazyValue(boolean lazy) {
        this.lazyValue = lazy;
    }

    /** true: 推論の計算中に、次に展開する局面を選ぶ */
    private volatile boolean asyncInfer = Boolean.parseBoolean(System.getProperty(ASYNC_INFER, "true"));

    /** 推論の計算中に、次に展開する局面を選ぶかを設定する
     * @param async true: 選ぶ (1 回に多くの局面をまとめない推論では、今まで通り終わるのを待つ)
     */
    public void asyncInfer(boolean async) {
        this.asyncInfer = async;
    }

    /** 今の推論で、計算中に次の局面を選ぶか。1 回にまとめる数が少ない推論 (CPU) では、計算を取り合うので選ばない
     * @return true: 選ぶ
     */
    private boolean isAsync() {
        return asyncInfer && (LEAVES < leaves());
    }

    /** 推論を頼むスレッド (初めて使うときに作る)。探索木と控えには触らず、推論の結果を返すだけにする */
    private ExecutorService inferThread;

    /** 推論を頼んで、まだ結果を探索木に入れていないまとまり (無ければ null。エンジンのスレッドだけが使う) */
    private Batch inFlight = null;

    /** 今の推論で、勝率を後回しにできるか
     * @return true: できる
     */
    private boolean isLazy() {
        return lazyValue && (0 < POLICY_RATE)
                && (this.tensoInterface instanceof PolicyTenso p) && p.hasPolicy();
    }

    /** 1 回にまとめて展開する局面の数。
     * 勝率を後回しにできないときは、展開する局面ごとに子を全部推論するので、LEAVES のままにする
     * @return 局面の数
     */
    private int leaves() {
        return isLazy() ? ((PolicyTenso) this.tensoInterface).leaves() : LEAVES;
    }

    /** 詰み確認係を使うかを設定する
     * @param use true: 使う
     */
    public void useMateProver(boolean use) {
        this.useMateProver = use;
    }

    /** ルートの手を読んだ回数 (テストで読みの配分を確かめるため)
     * @param table 手を指した後の局面
     * @return 読んだ回数 (ルートの手に無ければ -1)
     */
    int rootVisits(Table table) {
        for (Node x : tree.children) {
            if (x.table.equals(table)) {
                return x.visits;
            }
        }
        return -1;
    }

    /** 探索木のルート (テストで確かめるため)
     * @return ルートの節
     */
    Node root() {
        return tree;
    }

    /** 詰み確認係 (テストで結果を確かめるため)
     * @return 詰み確認係
     */
    MateProver mateProver() {
        return mateProver;
    }

    /** コンストラクタ
     * @param tensoInterface TensorFlow のインタフェース
     * @param topOpBadTeableSet ダメな手の局面テーブルのセット
     */
    public EngineExplorerPuct(TensoInterface tensoInterface, Set<TableInfo> topOpBadTeableSet) {
        super(tensoInterface, topOpBadTeableSet);
    }

    /** engine 名を取得する
     * @return engine 名
     */
    @Override
    public String getEngineId() {
        return "engine_explorer_puct";
    }

    /** 探索木の節の数を返す
     * @return 節の数
     */
    @Override
    public int getFactorySize() {
        return nodes.get();
    }

    /** 最善手を探して setNow() する。途中の最善手も随時 setNow() する
     * @param r 将棋エンジンへの要求
     */
    @Override
    public void createNow(EngineRequest r) {
        search(r, (0 < r.targetTime()) ? r.targetTime() : (EngineClock.now() + NO_LIMIT_MS));
    }

    /**
     * 相手の手番の間に読む (先読み)。相手の手番の局面から木を育て、相手が指した後の探索で使い回す。
     * 次の要求が来るか、局面数の上限に達したらやめる
     * @param p 先読みの要求
     */
    @Override
    protected void ponder(EnginePonder p) {
        if (p.addTableList().isEmpty()) {
            return;  // 読む局面が無い
        }
        pondered = p.addTableList().getLast().table;
        search(new EngineRequest(NOP_LISTENER, p.turn(), p.addTableList(), false, 0, 0, p.maxMoves()), 0);
    }

    /**
     * 時間いっぱいまで読む。最善手の勝ち負けが決まったときは、その前にやめる。
     * 局面数の上限に達したら、対局の自分の手番では、あまり読んでいない枝を捨てて続ける
     * (先読みだけで上限に達していても、すぐに指してしまわないようにする)。それ以外はやめる
     * @param r 将棋エンジンへの要求
     * @param limit 思考を終える時刻 (0 は時間制限なし。先読みだけで使う)
     */
    private void search(EngineRequest r, long limit) {
        final Table now = r.addTableList().getLast().table;
        final boolean isMatch = (0 < r.targetTime()) && !r.display();
        final int prevIndex = r.addTableList().size() - 3;  // 1 つ前の自分の手番
        final Table prevRoot = (isMatch && (0 <= prevIndex)) ? r.addTableList().get(prevIndex).table : null;
        List<TableInfo> displayList = null;
        if (r.display()) {
            displayList = new ArrayList<>();
            displayList.add(r.addTableList().getFirst());  // 先頭に前局面を乗せる
        }
        // 最後に「相手の詰みを見逃さない確認」をする時間を残しておく
        this.targetTime((0 < limit) ? searchTarget(limit) : 0);
        // 相手の詰みの確認に使ってよい時間 (読みを長くしても、確認の長さは変えない)
        mateKeep = (0 < limit) ? (limit - this.targetTime()) : 0;
        if (SHORT_MATE_KEEP && isMatch) {
            this.targetTime(shortKeepTarget(limit, r.extendedTargetTime(), mateKeep));
        }
        bestMove = null;
        //
        setHistory(Repetition.tables(r.addTableList()), r.maxMoves());
        final Node ponderTree = isMatch ? takePonderTree(r) : null;
        final Node root = prepareRoot(now, pastMyTables(r.addTableList()));
        if (ponderTree != null) {
            notifyPonder(r, ponderTree, now, root.visits);
        }
        if (root.children.length == 0) {
            return;  // 指す手が無い (詰み)、または、もう勝っている
        }
        // 終盤だけ詰み確認係に局面を渡す (終盤でなければ、詰み確認係のスレッドは寝たまま CPU を使わない)
        mateActive = useMateProver && Endgame.isEndgame(now);
        if (mateActive) {
            mateProver.start(getEngineId() + "_mate");
        }
        final int checkedBefore = mateProver.checked();
        final int foundBefore = mateProver.found();
        try {
            searchLoop(r, now, root, limit, isMatch, prevRoot, displayList);
        } finally {
            mateProver.cancel();  // 読むのをやめたので、詰み確認係もやめる (結果は次の探索で使う)
        }
        if (mateActive) {
            notifyMate(r, mateProver.checked() - checkedBefore, mateProver.found() - foundBefore);
        }
    }

    /** 相手の詰みの確認に使ってよい時間 (ミリ秒。search() で決める) */
    private long mateKeep = 0;

    /** 先読みした局面 (相手の手番)。先読みの後に自分の手番が来たら null に戻す */
    private Table pondered = null;

    /** この対局で、先読みの結果を確かめた回数 */
    private int ponderCount = 0;

    /** この対局で、先読みが当たった回数 */
    private int ponderHits = 0;

    /** 前に考えた自分の手番の手数 (次の対局が始まったら、当たった回数を数え直すため) */
    private int lastTurn = 0;

    /** 相手が指す前の局面を先読みしていたら、その木を返す
     * @param r 将棋エンジンへの要求 (対局の自分の手番)
     * @return 先読みした木 (先読みしていない場合は null)
     */
    private Node takePonderTree(EngineRequest r) {
        if (r.turn() <= lastTurn) {
            ponderCount = 0;  // 次の対局が始まった
            ponderHits = 0;
        }
        lastTurn = r.turn();
        final Table before = pondered;
        pondered = null;
        final int size = r.addTableList().size();
        final boolean isPondered = (before != null) && (2 <= size) && before.equals(r.addTableList().get(size - 2).table)
                && (tree != null) && before.equals(tree.table) && (0 < tree.visits);
        return isPondered ? tree : null;
    }

    /** 先読みが当たったかと、この対局で当たった率を GUI に知らせる。
     * 先読みで一番多く読んだ相手の手を、相手が指したら当たりとする。外れでも、読んでいた手なら、読んだ分は使い回す
     * @param r 将棋エンジンへの要求
     * @param before 先読みした木
     * @param now 相手が指した後の局面
     * @param reused 使い回す、読んだ回数
     */
    private void notifyPonder(EngineRequest r, Node before, Table now, int reused) {
        final boolean isHit = (before.children != null) && Arrays.stream(before.children)
                .max(Comparator.comparingInt(x -> x.visits)).filter(x -> x.table.equals(now)).isPresent();
        ponderCount++;
        ponderHits += isHit ? 1 : 0;
        try {
            r.forResult().send(new GUIMessage(ponderMessage(isHit, reused, before.visits, ponderHits, ponderCount)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 先読みの結果を知らせる文字列
     * @param isHit true: 当たった
     * @param reused 使い回す、読んだ回数
     * @param visits 先読みで読んだ回数
     * @param hits この対局で当たった回数
     * @param count この対局で先読みの結果を確かめた回数
     * @return 文字列
     */
    static String ponderMessage(boolean isHit, int reused, int visits, int hits, int count) {
        return String.format(Locale.ROOT, "ponder %s: reuse=%d/%d total=%d/%d (%d%%)",
                isHit ? "hit" : "miss", reused, visits, hits, count, Math.round(100.0 * hits / count));
    }

    /**
     * 詰み確認係が調べた局面の数と、見つけた詰みの数を GUI に知らせる
     * @param r 将棋エンジンへの要求
     * @param checked この探索の間に、詰み確認係が最後まで調べた局面の数
     * @param found この探索の間に、詰み確認係が見つけた詰みの数
     */
    private void notifyMate(EngineRequest r, int checked, int found) {
        try {
            r.forResult().send(new GUIMessage(
                    mateMessage(checked, found, mateProver.checked(), mateProver.found())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 途中まで書き換えた探索木は使えないので、捨てる。メモリが足りなくなったなら、上限も減らす */
    @Override
    protected void onFailure(Throwable e) {
        tree = null;
        inFlight = null;  // 結果を入れる木を捨てた
        nodes.set(0);
        if (e instanceof OutOfMemoryError) {
            evalCache.clear();
            knownPolicies.clear();
            mateProver.clear();
            reduceMemory();
        }
    }

    /** メモリが足りないので、詰みの結果を捨てて、上限も減らす
     * (探索木は、このエンジンのスレッドが使っているので触らない。次に上限を確かめるときに減る) */
    @Override
    protected void releaseMemory() {
        mateProver.clear();
        reduceMemory();
    }

    /** エンジンのスレッドが終わるときに、詰み確認係のスレッドも止める */
    @Override
    protected void onQuit() {
        mateProver.stop();
        if (inferThread != null) {
            inferThread.shutdown();
            inferThread = null;
        }
    }

    /**
     * 詰み確認係の数を GUI に知らせる文
     * 例: mate prover: checked=12 mate=1 (total checked=340 mate=5)
     * @param checked この探索の間に、最後まで調べた局面の数
     * @param found この探索の間に、見つけた詰みの数
     * @param totalChecked これまでに最後まで調べた局面の数 (先読みの分も含む)
     * @param totalFound これまでに見つけた詰みの数 (先読みの分も含む)
     * @return 文
     */
    static String mateMessage(int checked, int found, int totalChecked, int totalFound) {
        return "mate prover: checked=" + checked + " mate=" + found
                + " (total checked=" + totalChecked + " mate=" + totalFound + ")";
    }

    /**
     * search() の読む部分。時間いっぱいまで読み、最後に相手の詰みを確かめる
     * @param r 将棋エンジンへの要求
     * @param now 今の局面
     * @param root ルートの節 (展開済みで、子がある)
     * @param limit 思考を終える時刻 (0 は時間制限なし。先読みだけで使う)
     * @param isMatch true: 対局の自分の手番
     * @param prevRoot 1 つ前の自分の手番の局面 (評価が大きく動いたかを比べる。無ければ null)
     * @param displayList GUI での表示用リスト (表示しない場合は null)
     */
    private void searchLoop(EngineRequest r, Table now, Node root, long limit, boolean isMatch,
                            Table prevRoot, List<TableInfo> displayList) {
        long realTarget = limit;
        boolean isExtended = false;
        long cost = 0;  // 前のまとまりを読むのにかかった時間 (ミリ秒)
        Node best = null;
        while (true) {
            final Node top = ranked(root)[0];
            if (top != best) {
                best = top;
                bestMove = new EvalInfo(best.table, best.eval(), r.turn());
                changeDisplayList(displayList, bestMove);
                offerBestMove(best);
            }
            bestMove.eval = best.eval();
            respond(r, now, bestMove, displayList);
            //
            if ((best.proof != 0) || !this.queueIsEmpty()) {
                break;
            }
            final boolean isFull = maxTableFactory() <= nodes.get();
            if ((inFlight != null) && (isFull || this.isInterruptOrTimeout())) {
                finishInFlight(root);  // 頼んである推論の結果を入れてから、もう一度最善手を選ぶ
                continue;
            }
            if (isFull && !(isMatch && shrink(root))) {
                break;
            }
            if (this.isInterruptOrTimeout()) {
                // 評価が大きく動いていたら 1 回だけ延長する
                if (!isMatch || isExtended || (r.extendedTargetTime() <= realTarget) || !isEvalSwing(prevRoot)) {
                    break;
                }
                isExtended = true;
                realTarget = r.extendedTargetTime();
                this.targetTime(searchTarget(realTarget));
                mateKeep = realTarget - this.targetTime();
                notifyExtend(r, lastEval);
            }
            final long start = EngineClock.now();
            final int leaves = leaves();
            // 頼んである推論があれば、その結果を待つ時間も要る
            final long wait = (inFlight == null) ? 0 : cost;
            if ((0 < wait) && (0 < this.targetTime()) && (this.targetTime() - start <= wait)) {
                finishInFlight(root);  // 次を頼んでも間に合わない
                continue;
            }
            final int size = batchSize(this.targetTime() - start - wait, cost, leaves);
            final int inferred = simulate(root, size);
            if (0 < inferred) {
                cost = (EngineClock.now() - start) * leaves / inferred;
            }
        }
        finishInFlight(root);  // 途中でやめたときも、次の探索のために、選んだ末端を元に戻しておく
        //
        // 選んだ手を指すと相手に詰みがあるなら、詰まされない手に替える
        if ((0 < realTarget) && this.queueIsEmpty() && (best.proof == 0)) {
            // 読みの時間が短くても、延長してよい時刻までなら MATE_CHECK_MIN_MS は確かめる
            this.targetTime(isMatch
                    ? Math.max(mateCheckTarget(realTarget, r.extendedTargetTime(), EngineClock.now()),
                            SHORT_MATE_KEEP ? Math.min(EngineClock.now() + mateKeep, r.extendedTargetTime()) : 0)
                    : realTarget);
            avoidMated(r, root, displayList);
        }
        //
        // 次の自分の手番で、評価が大きく動いたかを比べるために残す
        if (isMatch) {
            lastRoot = now;
            lastEval = this.getNow().eval();
        }
    }

    /**
     * 1 回にまとめて展開する局面の数。
     * 推論の遅い端末で時間を超えないように、残り時間が少なければ減らす
     * @param rest 読みを終えるまでの時間 (ミリ秒。先読みでは時間制限が無いので使わない)
     * @param cost leaves 個を読むのにかかる時間 (ミリ秒)
     * @param leaves 時間が十分にあるときに、まとめる数
     * @return 1 以上 leaves 以下
     */
    int batchSize(long rest, long cost, int leaves) {
        if (this.targetTime() == 0) {
            return leaves;
        }
        if (rest <= 0) {
            return 1;  // もう時間が無い (cost が 0 のときに、0 で割らないように先に確かめる)
        }
        if (cost <= rest) {
            return leaves;
        }
        return Math.clamp(leaves * rest / cost, 1, leaves);
    }

    /** 途中の最善手を設定する
     * @param r 将棋エンジンへの要求
     * @param now 今の局面
     * @param move 指す手
     * @param displayList GUI での表示用リスト (表示しない場合は null)
     */
    private void respond(EngineRequest r, Table now, EvalInfo move, List<TableInfo> displayList) {
        this.setNow(new EngineResponse(
                r.turn(), now, move.table, EngineExplorerPuct.class, displayList, move.eval));
    }

    /**
     * 相手に詰みがある手を選んでいたら、読んだ回数の多い順に、詰まされない手を探して替える
     * @param r 将棋エンジンへの要求
     * @param root ルートの節
     * @param displayList GUI での表示用リスト (表示しない場合は null)
     */
    private void avoidMated(EngineRequest r, Node root, List<TableInfo> displayList) {
        final List<EvalInfo> candidates = new ArrayList<>(MATE_CHECK_MOVES);
        for (Node x : ranked(root)) {
            if (MATE_CHECK_MOVES <= candidates.size()) {
                break;
            }
            candidates.add(new EvalInfo(x.table, x.eval(), r.turn()));
        }
        final EvalInfo chosen = chooseNotMated(candidates);
        if ((chosen == null) || (chosen == candidates.getFirst())) {
            return;  // 最善手のままで良い、または全部詰まされる
        }
        bestMove = chosen;
        changeDisplayList(displayList, chosen);
        respond(r, root.table, chosen, displayList);
    }

    /**
     * 終盤では、今の最善手を指した後の局面を、いちばん先に詰み確認係に調べさせる。
     * 読みの間ずっと別のスレッドで調べるので、最後の確認の時間が短くても、相手の詰みを見逃しにくい。
     * 詰みが見つかれば、applyMate でその手が負けになり、最善手から外れる
     * @param best 最善手の節
     */
    private void offerBestMove(Node best) {
        if (mateActive && (best.proof == 0)) {
            mateProver.offer(best.table, MATE_CHECK_MAX_TABLE, Integer.MAX_VALUE);
        }
    }

    /**
     * 詰み確認係がもう調べていれば、その結果を使う (最後の確認で、同じ局面を読み直さない)
     * @param afterMove 指した後の局面 (相手の手番)
     * @return true: 相手に詰みがある、false: MATE_CHECK_MAX_TABLE 局面以上読んで詰みが無かった、null: 分からない
     */
    @Override
    Boolean knownMate(Table afterMove) {
        if (!useMateProver) {
            return null;
        }
        final MateProver.Result known = mateProver.result(afterMove);
        if (known == null) {
            return null;
        }
        if (known.mate()) {
            return Boolean.TRUE;
        }
        return (MATE_CHECK_MAX_TABLE <= known.budget()) ? Boolean.FALSE : null;
    }

    /** ディスプレイリストの末尾に追加する (EngineExplorerMinMax と同じ処理)
     * @param displayList GUIでの表示用リスト (表示しない場合は null)
     * @param target 追加するもの (null なら何もしない)
     */
    public static void changeDisplayList(List<TableInfo> displayList, TableInfo target) {
        EngineExplorerMinMax.changeDisplayList(displayList, target);
    }

    /** 対局の始めから今までの局面を覚える。
     * 前の対局の続きでなければ、千日手の回数や最大手数が変わるので、前の木は使わない
     * @param next 対局の始めから今までの局面
     * @param nextMaxMoves 最大手数
     */
    private void setHistory(List<Table> next, int nextMaxMoves) {
        // もう最大手数を過ぎている対局は、最大手数が無いものとする (全部の手が引き分けに見えてしまうため)
        final int newMaxMoves = (next.size() - 1 < nextMaxMoves) ? nextMaxMoves : MaxMoves.NONE;
        if ((newMaxMoves != maxMoves) || (next.size() < history.size()) || !next.subList(0, history.size()).equals(history)) {
            tree = null;
        }
        maxMoves = newMaxMoves;
        history = next;
        historyCount.clear();
        for (Table table : next) {
            historyCount.merge(table, 1, Integer::sum);
        }
    }

    /** 次の手で最大手数に達するか
     * @param path ルートから、指す前の節まで
     * @return true: 達する
     */
    private boolean isLastMove(List<Node> path) {
        // 指した後の手数 = 今の手数 (history.size() - 1) + ルートからの手数 (path.size())
        return (maxMoves != MaxMoves.NONE) && (maxMoves <= history.size() - 1 + path.size());
    }

    /** 指した後の局面で千日手になるかを調べる
     * @param path ルートから、指す前の節まで
     * @param next 指した後の局面
     * @return 判定の結果
     */
    private Repetition.Result repetition(List<Node> path, Table next) {
        int count = 1 + historyCount.getOrDefault(next, 0);
        for (int i = 1; i < path.size(); i++) {  // ルートは history に入っている
            if (path.get(i).table.equals(next)) {
                count++;
            }
        }
        if (count < Repetition.LIMIT) {
            return Repetition.Result.NONE;  // ほとんどの手はここで終わる
        }
        final List<Table> line = new ArrayList<>(history);
        for (Node x : path.subList(1, path.size())) {
            line.add(x.table);
        }
        line.add(next);
        return Repetition.judge(line);
    }

    /**
     * 今の局面をルートにする。前の木に今の局面があれば、そこから下を使い回す
     * @param now 今の局面
     * @param past 自分の手番だった少し前の局面 (往復の判定に使う)
     * @return 展開済みのルートの節
     */
    private Node prepareRoot(Table now, List<Table> past) {
        final Set<Table> oldBad = Set.copyOf(badTables);
        refreshBadTables();
        if (!oldBad.equals(badTables)) {
            tree = null;  // ダメな手が変わったので、前の木の勝ち負けは使えない
            mateProver.clear();  // 詰み確認係の結果も、ダメな手を負けとして読んだものは使えない
        }
        Node root = find(tree, now, 2);
        if (root == null) {
            root = new Node(now, 0.5f);
        }
        tree = root;
        nodes.set(count(root));
        if (root.children == null) {
            root.evaluated = !isLazy();
            expand(List.of(List.of(root)));
        }
        // ルートの手は、Policy が見落とした良い手や悪い手に気づけるように、全部の勝率を推論しておく
        infer(Arrays.stream(root.children).filter(x -> !x.evaluated).toList());
        for (Node x : root.children) {
            x.penalty = isReturnMove(now, x.table, past, now.getSide()) ? UNDO_PENALTY : 0f;
        }
        return root;
    }

    /** 木の中から局面を探す
     * @param x 探し始める節 (null なら見つからない)
     * @param table 探す局面
     * @param depth 探す深さ
     * @return 見つかった節 (無ければ null)
     */
    private static Node find(Node x, Table table, int depth) {
        if ((x == null) || x.table.equals(table)) {
            return x;
        }
        if ((depth == 0) || (x.children == null)) {
            return null;
        }
        for (Node child : x.children) {
            final Node found = find(child, table, depth - 1);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** 節の数を数える
     * @param x 数え始める節
     * @return x を含めた節の数
     */
    private static int count(Node x) {
        int sum = 1;
        if (x.children != null) {
            for (Node child : x.children) {
                sum += count(child);
            }
        }
        return sum;
    }

    /**
     * 木が局面数の上限に達したので、あまり読んでいない節の子を捨てて、上限の半分以下にする。
     * 捨てた節も、読んだ回数と値の平均は残る。もう一度選ばれたら展開し直す (推論の結果は、多くが evalCache に残っている)
     * @param root ルートの節 (子は捨てない)
     * @return 読みを続けられるなら true (ルートの子だけで上限に達する場合などは false)
     */
    private boolean shrink(Node root) {
        trimEvalCache();  // メモリが足りずに上限を減らしたときは、推論の結果も減らす
        for (int min = 2; (min <= root.visits) && (maxTableFactory() / 2 < nodes.get()); min *= 2) {
            trim(root, min);
            nodes.set(count(root));
        }
        return nodes.get() < maxTableFactory();
    }

    /** 読んだ回数が少ない節の子を捨てる
     * @param parent 調べる節 (この節の子は捨てない)
     * @param min 子を残す節の、読んだ回数の下限
     */
    private static void trim(Node parent, int min) {
        for (Node child : parent.children) {
            if (child.children == null) {
                continue;
            }
            if (child.visits < min) {
                child.children = null;
            } else {
                trim(child, min);
            }
        }
    }

    /** 推論をまとめて頼む、末端の節の集まり */
    private static final class Batch {
        /** 値を足す節 (それぞれ、ルートから末端まで) */
        final List<List<Node>> paths = new ArrayList<>();
        /** 展開する節 */
        final List<Node> leaves = new ArrayList<>();
        /** 展開する節ごとの、子の節 */
        final List<List<Node>> children = new ArrayList<>();
        /** Policy を求める節の、leaves の添字 */
        final List<Integer> policyAt = new ArrayList<>();
        /** Policy を求める局面 */
        final List<Table> policyTables = new ArrayList<>();
        /** 勝率を別に求める節 */
        final List<Node> values = new ArrayList<>();
        /** 推論の結果 (頼んでいなければ null) */
        Future<List<PolicyTenso.Out>> future;

        /** 推論する局面が無いか
         * @return true: 無い
         */
        boolean isNothingToInfer() {
            return policyTables.isEmpty() && values.isEmpty();
        }
    }

    /**
     * 末端を size 個まで選んで展開し、末端の値を、ルートまでの節に足す。
     * 推論の計算中に次を選ぶときは、選んだ末端の推論を頼むだけにして、1 つ前に頼んだ末端の結果を入れる
     * @param root ルートの節
     * @param size 選ぶ末端の数
     * @return 時間を測るのに使う、結果を入れた末端の数 (前に頼んだものが無くて、待たなかったら 0)
     */
    private int simulate(Node root, int size) {
        if (!isLazy()) {
            final List<List<Node>> leaves = new ArrayList<>(size);  // 展開する末端までの節
            final List<List<Node>> paths = selectLeaves(root, size, leaves);
            if (!leaves.isEmpty()) {
                expand(leaves);
            }
            for (List<Node> path : paths) {
                backup(path, root);
            }
            return size;
        }
        final List<List<Node>> leaves = new ArrayList<>(size);
        final Batch next = new Batch();
        next.paths.addAll(selectLeaves(root, size, leaves));
        for (List<Node> path : leaves) {
            addLeaf(next, path);
        }
        if (!isAsync()) {
            finishInFlight(root);  // 途中で設定が変わったとき
            finish(next, inferBatch(next), root);
            return size;
        }
        final Batch before = inFlight;
        inFlight = null;
        final List<PolicyTenso.Out> outs = (before == null) ? null : waitFor(before);
        if (next.isNothingToInfer()) {
            finish(next, List.of(), root);
        } else {
            startInfer(next);  // 前の結果を木に入れる間も、推論を休ませない
            inFlight = next;
        }
        if (before == null) {
            return 0;
        }
        finish(before, outs, root);
        return before.leaves.size();
    }

    /** 頼んである推論があれば、結果を待って探索木に入れる
     * @param root ルートの節
     */
    private void finishInFlight(Node root) {
        final Batch before = inFlight;
        if (before != null) {
            inFlight = null;
            finish(before, waitFor(before), root);
        }
    }

    /** 推論の結果を探索木に入れて、末端の値を、ルートまでの節に足す
     * @param batch 推論した末端
     * @param outs 推論の結果
     * @param root ルートの節
     */
    private void finish(Batch batch, List<PolicyTenso.Out> outs, Node root) {
        applyBatch(batch, outs);
        for (List<Node> path : batch.paths) {
            backup(path, root);
        }
    }

    /** 別のスレッドで推論を始める
     * @param batch 推論する末端
     */
    private void startInfer(Batch batch) {
        // ハッシュ値は初めて使うときに計算して局面に覚えるので、2 つのスレッドで同時に計算しないように、先に計算しておく
        batch.policyTables.forEach(Table::hashCode);
        batch.values.forEach(x -> x.table.hashCode());
        if (inferThread == null) {
            inferThread = Executors.newSingleThreadExecutor(r -> {
                final Thread thread = new Thread(r, getEngineId() + "_infer");
                thread.setDaemon(true);
                return thread;
            });
        }
        batch.future = inferThread.submit(() -> inferBatch(batch));
    }

    /** 頼んである推論の結果を待つ。割り込まれても、木が途中のままにならないように最後まで待つ (割り込みは後で伝える)
     * @param batch 推論を頼んである末端
     * @return 推論の結果
     */
    private static List<PolicyTenso.Out> waitFor(Batch batch) {
        boolean isInterrupted = false;
        try {
            while (true) {
                try {
                    return batch.future.get();
                } catch (InterruptedException e) {
                    isInterrupted = true;
                }
            }
        } catch (ExecutionException e) {
            // 今まで通り、エンジンのスレッドの失敗として扱う
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw (e.getCause() instanceof RuntimeException cause) ? cause : new IllegalStateException(e.getCause());
        } catch (CancellationException e) {
            throw new IllegalStateException(e);
        } finally {
            if (isInterrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 読む末端を選ぶ。前に Policy を求めた局面は、その場で展開して値を足し、別の末端を選ぶ
     * @param root ルートの節
     * @param size 選ぶ末端の数
     * @param leaves 推論して展開する末端の追加先 (それぞれ、ルートから末端まで)
     * @return 後で値を足す末端 (展開の要らない末端も入る)
     */
    private List<List<Node>> selectLeaves(Node root, int size, List<List<Node>> leaves) {
        final List<List<Node>> paths = new ArrayList<>(size);
        int known = 0;  // 推論せずに展開した節の数
        while (paths.size() < size) {
            final List<Node> path = new ArrayList<>();
            Node x = root;
            path.add(x);
            while (true) {
                if (x != root) {
                    applyMate(x);  // ルートの詰みは EnginePnDn が調べる
                }
                if ((x.children == null) || (x.proof != 0)) {
                    break;
                }
                x = select(x, x == root);
                path.add(x);
            }
            if (x.pending) {
                break;  // ほかに読みたい末端が無い
            }
            for (Node y : path) {
                y.virtualLoss++;
            }
            if (expandKnown(path)) {
                backup(path, root);  // 推論を待たずに、続けて次の末端を選ぶ
                if (size <= ++known) {
                    break;  // 時間を超えないように、まとめる数までにする
                }
                continue;
            }
            paths.add(path);
            if ((x.proof == 0) && !x.draw) {
                x.pending = true;
                leaves.add(path);
            }
        }
        return paths;
    }

    /** 末端の値を、ルートまでの節に足す
     * @param path ルートから、末端の節まで
     * @param root ルートの節
     */
    private void backup(List<Node> path, Node root) {
        final Node leaf = path.getLast();
        leaf.pending = false;
        final double value = leafValue(leaf);
        for (Node x : path.reversed()) {
            x.visits++;
            x.virtualLoss--;
            x.valueSum += value;
            prove(x);
            x.blend();
            if (x != root) {
                offerMate(x);
            }
        }
    }

    /** 前に Policy を求めた局面なら、推論せずに展開する。
     * 子の千日手などは手順で変わるので、子は作り直す
     * @param path ルートから、展開する節まで
     * @return true: 展開した。false: Policy を求めていない (展開していない)、または展開の要らない節
     */
    private boolean expandKnown(List<Node> path) {
        final Node x = path.getLast();
        if ((x.proof != 0) || x.draw || !isLazy()) {
            return false;
        }
        final KnownPolicy known = knownPolicies.get(x.table);
        if (known == null) {
            return false;
        }
        final List<Node> list = createChildren(path);
        final int legal = list.size();
        if (!x.evaluated) {
            x.evaluated = true;
            x.staticEval = known.value();
        }
        if (legal == known.bias().length) {  // 勝ち負けが決まった節は、子が無い
            for (int i = 0; i < legal; i++) {
                list.get(i).policyBias = known.bias()[i];
            }
            x.temperature = POLICY_TEMPERATURE;
            dropByPolicy(x, list);
        }
        estimateChildren(x, list);
        setChildren(x, list, legal);
        return true;
    }

    /** 求めた Policy の結果を、次に同じ局面を展開するときのために残す
     * @param x 展開する節 (setPolicy() と静的評価値の推論を済ませたもの)
     * @param list 子の節 (絞る前の、合法手の全部)
     */
    private void rememberPolicy(Node x, List<Node> list) {
        final Float value = evalCache.get(x.table);  // 勝率の推論に成功したときだけ入っている
        if ((value == null) || (x.temperature != POLICY_TEMPERATURE) || (maxKnownPolicies() <= 0)) {
            return;
        }
        final float[] bias = new float[list.size()];
        for (int i = 0; i < bias.length; i++) {
            bias[i] = (float) list.get(i).policyBias;
        }
        knownPolicies.put(x.table, new KnownPolicy(value, bias));
    }

    /** 前に推論していない子の勝率を、推論せずに親の値から見積もっておく (その子を読むときに推論する)
     * @param x 展開する節
     * @param list 子の節 (捨てる手の控えを引かないように、絞った後に呼ぶ)
     */
    private void estimateChildren(Node x, List<Node> list) {
        x.lazy = true;
        final List<Node> unknown = new ArrayList<>(list.size());
        addUnknown(list, unknown);
        for (Node y : unknown) {
            y.staticEval = unreadValue(x);
        }
    }

    /** 詰み確認係が、この節の手番側に詰みがあると調べ終えていたら、手番側の勝ちにする
     * @param x 節
     */
    private void applyMate(Node x) {
        if ((x.proof == 0) && !x.draw && useMateProver && mateProver.isMate(x.table)) {
            x.proof = x.win();
        }
    }

    /**
     * 読んだ回数が MATE_VISITS になった節と、その MATE_DEEPEN 倍になった節を、詰み確認係に渡す。
     * 勝ち負けが決まっている節と、手番側に王手が無い節は渡さない (王手が無ければ詰みも無い)。
     * 読んだ回数を優先度にするので、よく読む節ほど先に調べる
     * @param x 節 (読んだ回数を足した後)
     */
    private void offerMate(Node x) {
        if (!mateActive || (x.proof != 0) || (x.children == null)) {
            return;
        }
        final int budget;
        if (x.visits == MATE_VISITS) {
            budget = MATE_BUDGET;
        } else if (x.visits == MATE_VISITS * MATE_DEEPEN) {
            budget = MATE_DEEP_BUDGET;
        } else {
            return;
        }
        if (hasCheck(x)) {
            mateProver.offer(x.table, budget, x.visits);
        }
    }

    /** 手番側に王手があるか (展開した子から調べる。王手は幅に関係なく必ず子に残している)
     * @param x 展開済みの節
     * @return 王手があれば true
     */
    private static boolean hasCheck(Node x) {
        for (Node y : x.children) {
            if (isInCheck(y.table)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 子の有望さを、今の値 (読んだ手は読んだ値の平均、まだ読んでいない手は静的評価値) から付け直す。
     * 展開したときの事前確率のままだと、「飛車で角を取り、取り返される」ような損な手を、取った直後の評価値だけで
     * 有望とみなして読み続け、本当に厳しい手をほとんど読まない
     * @param x 展開済みの節
     */
    private static void updateWeights(Node x) {
        final float unread = unreadValue(x);
        final int win = x.win();
        double top = Double.NEGATIVE_INFINITY;
        for (Node y : x.children) {
            if (y.proof == 0) {
                top = Math.max(top, score(y, y.evaluated ? y.mean() : unread, win, x.temperature));
            }
        }
        double sum = 0;
        for (Node y : x.children) {
            if (y.proof == 0) {
                y.weight = Math.exp(score(y, y.evaluated ? y.mean() : unread, win, x.temperature) - top);
                sum += y.weight;
            }
        }
        for (Node y : x.children) {
            y.weight = (y.proof == 0) ? (y.weight / sum) : 0;  // 勝ち負けの決まった手は、select() が有望さを使わない
        }
    }

    /** まだ推論していない子の値の見積もり。親の値より、手番側に少し悪くする
     * @param x 親の節
     * @return 先手の勝率
     */
    private static float unreadValue(Node x) {
        return (float) Math.clamp(x.mean() - (x.win() * UNREAD_REDUCTION), 0.0, 1.0);
    }

    /** 手の有望さ (対数)。値の良さに、Policy の足し分を加える
     * @param y 子の節
     * @param value 子の値 (先手の勝率)
     * @param win 親の手番側から見た勝ちの印
     * @param temperature 温度
     * @return 有望さ (対数)
     */
    private static double score(Node y, float value, int win, double temperature) {
        return ((win == 1) ? value : (1 - value)) / temperature + y.policyBias;
    }

    /** 次に読む子を選ぶ (PUCT)
     * @param x 展開済みの節
     * @param isRoot ルートなら true (往復の罰点を付ける)
     * @return 選んだ子
     */
    private static Node select(Node x, boolean isRoot) {
        final int win = x.win();
        final double scale = C_PUCT * Math.sqrt(x.visits + x.virtualLoss + 1);
        updateWeights(x);
        final float unread = unreadValue(x);
        Node best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (Node y : x.children) {
            double score;
            if (y.proof != 0) {
                score = (y.proof == win) ? 1e6 : -1e6;
            } else {
                final float value = y.evaluated ? y.mean() : unread;
                final double mean = (win == 1) ? value : (1 - value);
                final int tries = 1 + y.visits + y.virtualLoss;
                score = mean * (1 + y.visits) / tries + scale * y.weight / tries;
                if (isRoot) {
                    score -= y.penalty;
                }
            }
            if (bestScore < score) {
                bestScore = score;
                best = y;
            }
        }
        return best;
    }

    /** 末端をまとめて展開し、子の静的評価値をまとめて推論する
     * @param leaves 展開する節 (それぞれ、ルートからその節まで)
     */
    private void expand(List<List<Node>> leaves) {
        if (isLazy()) {
            final Batch batch = new Batch();
            for (List<Node> path : leaves) {
                addLeaf(batch, path);
            }
            applyBatch(batch, inferBatch(batch));
            return;
        }
        final List<List<Node>> all = new ArrayList<>(leaves.size());
        final List<Node> unknown = new ArrayList<>();
        for (List<Node> path : leaves) {
            final List<Node> list = createChildren(path);
            all.add(list);
            addUnknown(list, unknown);
        }
        final int[] legal = all.stream().mapToInt(List::size).toArray();  // 絞る前の、合法手の数
        if ((0 < POLICY_RATE) && (this.tensoInterface instanceof PolicyTenso p) && p.hasPolicy()) {
            inferPolicy(p, leaves.stream().map(List::getLast).toList(), all, unknown);
        } else {
            infer(unknown);
        }
        for (int i = 0; i < leaves.size(); i++) {
            setChildren(leaves.get(i).getLast(), all.get(i), legal[i]);
        }
    }

    /** 子の節を作る。勝ち負けが決まっている節は、proof を決めて空のリストを返す
     * @param path ルートから、展開する節まで
     * @return 子の節。勝率はまだ入れていない (evaluated が false の子は、addUnknown() で入れる)
     */
    private List<Node> createChildren(List<Node> path) {
        final Node x = path.getLast();
        final List<TableInfo> created = x.table.createChild();
        final List<Node> list = new ArrayList<>(created.size());
        if (created.isEmpty()) {
            x.proof = -x.win();  // 詰んだ (手番側の負け)
            return list;
        }
        if (TableDefine.checkWinTeTableList(x.table, created)) {
            x.proof = x.win();  // 相手玉を取れる、または入玉宣言で手番側の勝ち
            return list;
        }
        final boolean lastMove = isLastMove(path);
        for (TableInfo c : created) {
            final Node y = new Node(c.table, 0.5f);
            final Repetition.Result repetition = repetition(path, c.table);
            if (repetition == Repetition.Result.DRAW) {
                y.draw = true;
                y.staticEval = DRAW_RATE;
            } else if (repetition != Repetition.Result.NONE) {
                y.proof = (repetition == Repetition.Result.SENTE_WIN) ? 1 : -1;  // 連続王手をした側の負け
                y.staticEval = (y.proof == 1) ? 1f : 0f;
            } else if (lastMove) {
                if (c.table.createChild().isEmpty()) {
                    y.proof = x.win();  // 最後の手で詰ませたら勝ち
                    y.staticEval = (y.proof == 1) ? 1f : 0f;
                } else {
                    y.draw = true;  // 最大手数なので引き分け
                    y.staticEval = DRAW_RATE;
                }
            } else if (isBadTable(c.table)) {
                y.proof = -x.win();  // ダメな手は、指した側の負けとみなす
                y.staticEval = (y.proof == 1) ? 1f : 0f;
            } else {
                y.evaluated = false;
            }
            list.add(y);
        }
        return list;
    }

    /** 前に推論した子に、残してある静的評価値を入れる
     * @param list 子の節
     * @param unknown まだ推論していない子の追加先
     */
    private void addUnknown(List<Node> list, List<Node> unknown) {
        for (Node y : list) {
            if (y.evaluated) {
                continue;
            }
            final Float cached = evalCache.get(y.table);
            if (cached != null) {
                y.staticEval = cached;
                y.evaluated = true;
            } else {
                unknown.add(y);
            }
        }
    }

    /** 展開する節の Policy と、子の静的評価値を推論し、子を Policy の上位の手に絞る。
     * Policy を先に求める推論なら、絞った後の子だけの静的評価値を求める。どちらでも、残る子は同じ
     * @param tenso Policy も求められる推論
     * @param leaves 展開する節
     * @param all 展開する節ごとの、子の節 (絞った手は取り除く)
     * @param unknown まだ推論していない子
     */
    private void inferPolicy(PolicyTenso tenso, List<Node> leaves, List<List<Node>> all, List<Node> unknown) {
        final List<Integer> index = new ArrayList<>(leaves.size());
        final List<Table> parents = new ArrayList<>(leaves.size());
        for (int i = 0; i < leaves.size(); i++) {
            if (1 < all.get(i).size()) {  // 合法手が 1 つ以下なら、Policy は要らない
                index.add(i);
                parents.add(leaves.get(i).table);
            }
        }
        if (parents.isEmpty() && unknown.isEmpty()) {
            return;
        }
        final boolean first = tenso.isPolicyFirst() && !parents.isEmpty();
        final List<Table> tables = new ArrayList<>(unknown.size());
        if (!first) {
            for (Node x : unknown) {
                tables.add(x.table);
            }
        }
        final List<PolicyTenso.Out> outs = tenso.runPolicyBatch(parents, tables);
        final Set<Node> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < parents.size(); i++) {
            final float[] policy = outs.get(i).policy();
            if (policy != null) {
                setPolicy(leaves.get(index.get(i)), all.get(index.get(i)), policy);
                dropped.addAll(dropByPolicy(leaves.get(index.get(i)), all.get(index.get(i))));
            }
        }
        if (first) {
            unknown.removeIf(dropped::contains);
            infer(unknown);
            return;
        }
        for (int i = 0; i < unknown.size(); i++) {
            setStaticEval(unknown.get(i), outs.get(parents.size() + i).value());
        }
    }

    /** 展開する節を、推論を頼む集まりに加える (勝率を後回しにするとき)。推論するのは、展開する節の Policy と勝率だけ
     * @param batch 加える先
     * @param path ルートから、展開する節まで
     */
    private void addLeaf(Batch batch, List<Node> path) {
        final Node x = path.getLast();
        final List<Node> list = createChildren(path);
        final boolean needPolicy = 1 < list.size();  // 合法手が 1 つ以下なら、Policy は要らない
        if (needPolicy) {
            batch.policyAt.add(batch.leaves.size());
            batch.policyTables.add(x.table);
        }
        // Policy と一緒に勝率も求まる推論なら、別に頼まない
        if (!x.evaluated && (x.proof == 0)
                && (!needPolicy || !((PolicyTenso) this.tensoInterface).isValueWithPolicy())) {
            batch.values.add(x);
        }
        batch.leaves.add(x);
        batch.children.add(list);
    }

    /** まとめて推論する (推論を頼むスレッドからも呼ぶ。探索木は変えない)
     * @param batch 推論する末端
     * @return 推論の結果 (Policy を求める局面、勝率を別に求める節の順)
     */
    private List<PolicyTenso.Out> inferBatch(Batch batch) {
        return batch.isNothingToInfer() ? List.of() : ((PolicyTenso) this.tensoInterface)
                .runPolicyBatch(batch.policyTables, batch.values.stream().map(x -> x.table).toList());
    }

    /** 推論の結果を節に入れ、子を Policy の上位の手に絞って展開する。
     * 子の勝率は推論せず、親の値から見積もっておく (その子を読むときに推論する)
     * @param batch 推論した末端
     * @param outs 推論の結果
     */
    private void applyBatch(Batch batch, List<PolicyTenso.Out> outs) {
        final int[] legal = batch.children.stream().mapToInt(List::size).toArray();  // 絞る前の、合法手の数
        final int policies = batch.policyTables.size();
        for (int i = 0; i < batch.values.size(); i++) {
            setStaticEval(batch.values.get(i), outs.get(policies + i).value());
        }
        for (int i = 0; i < policies; i++) {
            final Node x = batch.leaves.get(batch.policyAt.get(i));
            final List<Node> list = batch.children.get(batch.policyAt.get(i));
            if (!x.evaluated) {
                setStaticEval(x, outs.get(i).value());
            }
            if (outs.get(i).policy() == null) {
                // Policy が取れなかった: どの手が良いか分からないので、子の勝率を推論する
                final List<Node> unknown = new ArrayList<>();
                addUnknown(list, unknown);
                infer(unknown);
            } else {
                setPolicy(x, list, outs.get(i).policy());
                rememberPolicy(x, list);
                dropByPolicy(x, list);
            }
        }
        for (int i = 0; i < batch.leaves.size(); i++) {
            estimateChildren(batch.leaves.get(i), batch.children.get(i));
            setChildren(batch.leaves.get(i), batch.children.get(i), legal[i]);
        }
    }

    /** 子を、Policy の順で POLICY_MOVES 番目までの手に絞る。
     * 駒を取る手、王手、勝ち負けか引き分けが決まっている手は残す。王手されている局面と、Policy を付けられなかった節では絞らない
     * @param x 展開する節 (setPolicy() を済ませたもの)
     * @param list 子の節 (絞った手を取り除き、Policy の順に並べ替える)
     * @return 取り除いた子
     */
    static List<Node> dropByPolicy(Node x, List<Node> list) {
        if ((list.size() <= POLICY_MOVES) || (x.temperature != POLICY_TEMPERATURE) || isInCheck(x.table)) {
            return List.of();
        }
        list.sort((a, b) -> Double.compare(b.policyBias, a.policyBias));
        final List<Node> dropped = new ArrayList<>();
        for (Node y : list.subList(POLICY_MOVES, list.size())) {
            if ((y.proof == 0) && !y.draw && !y.isTactical(x.table)) {
                dropped.add(y);
            }
        }
        final Set<Node> set = Collections.newSetFromMap(new IdentityHashMap<>());
        set.addAll(dropped);
        list.removeIf(set::contains);
        return dropped;
    }

    /** Policy を合法手だけの確率に直し、子の有望さの足し分にする
     * @param x 展開する節
     * @param list 子の節 (合法手の全部)
     * @param policy MoveLabel の番号ごとの、確率にする前の値
     */
    static void setPolicy(Node x, List<Node> list, float[] policy) {
        final MoveLabel label = new MoveLabel(x.table);
        final double[] logit = new double[list.size()];
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < logit.length; i++) {
            final int at = label.toIndex(x.table.getNewTe(list.get(i).table));
            logit[i] = (at < 0) ? Double.NEGATIVE_INFINITY : policy[at];
            max = Math.max(max, logit[i]);
        }
        if (Double.isNaN(max) || Double.isInfinite(max)) {
            return;  // 番号にできる手が無い、または異常な出力
        }
        double sum = 0;
        for (double v : logit) {
            sum += Math.exp(v - max);
        }
        final double base = max + Math.log(sum);
        for (int i = 0; i < logit.length; i++) {
            list.get(i).policyBias = POLICY_RATE * Math.max(POLICY_MIN_LOG, logit[i] - base);
        }
        x.temperature = POLICY_TEMPERATURE;
    }

    /** 静的評価値をまとめて推論する。取れない (モデルが無い) 場合は 0.5 のままにする
     * @param list 推論する節
     */
    private void infer(List<Node> list) {
        if (list.isEmpty()) {
            return;
        }
        final List<Table> tables = new ArrayList<>(list.size());
        for (Node x : list) {
            tables.add(x.table);
        }
        final Float[] results = this.tensoInterface.runCompiledModelBatch(tables);
        for (int i = 0; i < results.length; i++) {
            setStaticEval(list.get(i), results[i]);
        }
    }

    /** 推論した静的評価値を節に入れる (取れなかった場合は 0.5 のままにする)
     * @param x 節
     * @param result 先手勝率
     */
    private void setStaticEval(Node x, Float result) {
        x.evaluated = true;
        if ((result == null) || Float.isNaN(result)) {
            return;
        }
        x.staticEval = Math.clamp(result, 0f, 1f);
        if (0 < maxEvalCache()) {
            evalCache.put(x.table, x.staticEval);
        }
    }

    /** 手番側の玉が王手されているか
     * @param table 局面テーブル
     * @return true: 王手されている (玉が盤上に無い場合は false)
     */
    static boolean isInCheck(Table table) {
        final int side = table.getSide();
        final int ou = table.getMyOu(side);
        return (0 <= ou) && (ou < TableDefine.B_MAX * TableDefine.B_MAX)
                && AllBitboard.isAttacked(table, ou, 1 - side);
    }

    /** 読む幅に絞って、事前確率を付けて、子にする (駒を取る手と王手は、幅に関係なく必ず残す)。
     * 王手されている局面では、受けの手を全部残す (切り捨てると、全部の受けが負けでも詰みと言い切れない)
     * @param x 展開する節
     * @param list 子の節
     * @param legal 合法手の数 (Policy で絞ったときは、list より多い)
     */
    private void setChildren(Node x, List<Node> list, int legal) {
        final int win = x.win();
        // 手番側に良い順 (Policy があれば、Policy も合わせた有望さの順)
        list.sort((a, b) -> Double.compare(
                score(b, b.staticEval, win, x.temperature), score(a, a.staticEval, win, x.temperature)));
        final List<Node> keep = new ArrayList<>(list.size());
        final boolean inCheck = isInCheck(x.table);
        int quiet = 0;
        for (Node y : list) {
            if (inCheck || y.isTactical(x.table) || (++quiet <= maxSon())) {
                keep.add(y);
            }
        }
        x.full = keep.size() == legal;
        if (!x.lazy && !keep.isEmpty()) {  // 子を推論していない節の値には、事前確率を使わない (leafValue())
            float top = keep.getFirst().staticEval;
            for (Node y : keep) {
                top = (win == 1) ? Math.max(top, y.staticEval) : Math.min(top, y.staticEval);
            }
            double sum = 0;
            for (Node y : keep) {
                y.prior = (float) Math.exp(-Math.abs(top - y.staticEval) / PRIOR_TEMPERATURE);
                sum += y.prior;
            }
            for (Node y : keep) {
                y.prior /= (float) sum;
            }
        }
        x.children = keep.toArray(new Node[0]);
        nodes.addAndGet(x.children.length);
    }

    /** 展開した末端の値。静的評価値と、子の静的評価値の期待値の平均にする (子を推論していない節では、静的評価値だけ)
     * @param x 末端の節
     * @return 先手の勝率
     */
    private static double leafValue(Node x) {
        if (x.proof != 0) {
            return (x.proof == 1) ? 1 : 0;
        }
        if (x.draw) {
            return DRAW_RATE;
        }
        if (x.lazy) {
            return x.staticEval;  // 子の値はまだ見積もりなので、使わない
        }
        double expected = 0;
        for (Node y : x.children) {
            expected += y.prior * y.staticEval;
        }
        return (x.staticEval + expected) / 2;
    }

    /** 子の勝ち負けから、この節の勝ち負けが決まったかを調べる
     * @param x 調べる節
     */
    private static void prove(Node x) {
        if ((x.proof != 0) || (x.children == null) || (x.children.length == 0)) {
            return;
        }
        final int win = x.win();
        boolean lost = x.full;  // 切り捨てた手があるなら、負けとは言い切れない
        for (Node y : x.children) {
            if (y.proof == win) {
                x.proof = win;
                return;
            }
            if (y.proof == 0) {
                lost = false;
            }
        }
        if (lost) {
            x.proof = -win;
        }
    }

    /** ルートの手を良い順に並べる (勝ち、読んだ回数が多い、平均が良い、負けの順)
     * @param root ルートの節
     * @return 並べた子 (root の並びは変えない)
     */
    private static Node[] ranked(Node root) {
        final int win = root.win();
        final Node[] sorted = root.children.clone();
        Arrays.sort(sorted, (a, b) -> {
            if (a.proof != b.proof) {
                return win * Integer.compare(b.proof, a.proof);
            }
            if (a.visits != b.visits) {
                return Integer.compare(b.visits, a.visits);
            }
            return win * Float.compare(b.mean(), a.mean());
        });
        return sorted;
    }
}
