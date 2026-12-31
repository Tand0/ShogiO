package com.github.tand0.shogio.engin;

import android.os.Debug;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import com.github.tand0.shogio.litert.TFLiteManager;
import com.github.tand0.shogio.util.TableInfo;
import com.github.tand0.shogio.util.PolicyTenso;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TensoInterface;

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;

/** 端末で、Policy を使う探索と使わない探索を、同じ局面と同じ時間で動かして、読んだ量を出力する */
public class PolicySearchDeviceTest {
    /** ログのタグ */
    private static final String TAG = "PolicySearchTest";

    /** 1 局面を読む時間 (ミリ秒) */
    private static final long THINK_MS = 4000;

    /** 中盤の局面までの指し手 */
    private static final String[] GAMES = {
            "+7776FU-8384FU+7968GI-3334FU+6877GI-7162GI+2726FU-3142GI+2625FU-4233GI+3736FU-4132KI+6978KI-7374FU+3948GI-5354FU+5756FU-5141OU+5969OU-6152KI+4958KI-8485FU+8879KA-2231KA+6766FU-4344FU+9796FU-1314FU+1716FU-3164KA+7946KA-6446KA+4746FU-5242KI+2937KE-7475FU+7675FU-4131OU+7574FU-6364FU+4847GI-6263GI+4645FU-8283HI",
            "+5756FU-8384FU+7776FU-8485FU+8877KA-5354FU+2858HI-7162GI+5948OU-5142OU+4838OU-3334FU+7968GI-4232OU+3828OU-6253GI+7722UM-3222OU+5655FU-5455FU+5855HI-5344GI+5559HI-8586FU+8786FU-8286HI+6978KI-3142GI+1716FU-9394FU+8977KE-9495FU+3938GI-0088FU+0087FU-8682HI+7888KI-4132KI+4746FU-1314FU+0041KA-9596FU+9796FU-2133KE",
            "+6978KI-8384FU+7776FU-8485FU+8877KA-3334FU+7968GI-4132KI+3948GI-7162GI+3736FU-7374FU+2726FU-2277UM+6877GI-3122GI+4746FU-9394FU+9796FU-6364FU+4847GI-2233GI+2937KE-1314FU+1716FU-6263GI+5968OU-5142OU+2625FU-8173KE+4948KI-6162KI+4756GI-8586FU+8786FU-1415FU+1615FU-7365KE+7788GI-8286HI+2524FU-0039KA+2838HI-0087FU",
            "+2726FU-3334FU+7776FU-4344FU+3736FU-9394FU+7978GI-9495FU+3948GI-3132GI+5756FU-3243GI+2625FU-2233KA+4958KI-4132KI+5968OU-8384FU+8866KA-8485FU+4746FU-6152KI+1716FU-8586FU+8786FU-8286HI+6877OU-8682HI+2827HI-0088FU+6979KI-8889TO+7989KI-7374FU+6655KA-8292HI+1615FU-5354FU+5566KA-9282HI+2524FU-2324FU+0025FU-2425FU",
            "+7776FU-8384FU+2726FU-8485FU+8877KA-3334FU+7988GI-2277UM+8877GI-3122GI+2625FU-2233GI+3938GI-7162GI+3736FU-4132KI+2937KE-5142OU+5968OU-7374FU+3745KE-3344GI+2524FU-2324FU+2824HI-0023FU+2434HI-4445GI+3432RY-4232OU+0022FU-6273GI+2221TO-0028KA+0037KE-4554GI+0031KA-7364GI+3122UM-3241OU+0018KI-2837UM+3837GI-4152OU",
            "+2726FU-3334FU+7776FU-4344FU+3938GI-9394FU+2625FU-2233KA+3736FU-9495FU+8877KA-8242HI+5968OU-3132GI+5756FU-5162OU+6878OU-3243GI+8786FU-7374FU+4958KI-5354FU+3837GI-4152KI+7766KA-6272OU+8977KE-6162KI+7988GI-4232HI+4746FU-3342KA+4645FU-4233KA+4544FU-4344GI+2524FU-2324FU+0045FU-4445GI+6633UM-3233HI+0022KA-3435FU"
    };

    /** 推論した局面の数 */
    private int evals;

    /** 1 局面を読んで、結果を出力する
     * @param name ログに出す名前
     * @param tenso 推論
     * @param table 局面
     * @param turn 手数
     */
    private void think(String name, TensoInterface tenso, Table table, int turn) {
        final EngineExplorerPuct engine = new EngineExplorerPuct(tenso, new HashSet<>());
        final long start = EngineClock.now();
        final EngineRequest r = new EngineRequest(x -> { }, turn, List.of(new TableInfo(table)), false,
                start + THINK_MS);
        evals = 0;
        engine.fail(r);
        engine.createNow(r);
        int visits = 0;
        for (TableInfo child : table.createChild()) {
            visits += Math.max(0, engine.rootVisits(child.table));
        }
        final int te = engine.getNow().te();
        Log.i(TAG, name + " 手=" + Table.changeTeIntToString(te) + " 読んだ回数=" + visits + " 節=" + engine.getFactorySize()
                + " 推論=" + evals + " 時間=" + (EngineClock.now() - start)
                + "ms メモリ=" + Debug.getPss() / 1024 + "MB");
        Assert.assertTrue("合法手を返す", table.createChild().stream().anyMatch(c -> table.getNewTe(c.table) == te));
    }

    /** 推論の回数 */
    private int batches;

    /** 推論にかかった時間 (ナノ秒) */
    private long inferNs;

    /** Policy を頼まない推論の局面の数 */
    private int valueEvals;

    /** Policy を頼まない推論にかかった時間 (ナノ秒) */
    private long valueNs;

    /** 推論の回数と時間を数える
     * @param manager 推論
     * @return 数える推論
     */
    private PolicyTenso timed(TFLiteManager manager) {
        batches = 0;
        inferNs = 0;
        valueEvals = 0;
        valueNs = 0;
        return new PolicyTenso() {
            @Override
            public boolean hasPolicy() {
                return manager.hasPolicy();
            }

            @Override
            public boolean isPolicyFirst() {
                return manager.isPolicyFirst();
            }

            @Override
            public boolean isValueWithPolicy() {
                return manager.isValueWithPolicy();
            }

            @Override
            public int leaves() {
                return manager.leaves();
            }

            @Override
            public Float runCompiledModel(Table table) {
                return manager.runCompiledModel(table);
            }

            @Override
            public Float[] runCompiledModelBatch(List<Table> tables) {
                final long t0 = System.nanoTime();
                final Float[] values = manager.runCompiledModelBatch(tables);
                valueNs += System.nanoTime() - t0;
                valueEvals += tables.size();
                return values;
            }

            @Override
            public List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables) {
                final long t0 = System.nanoTime();
                final List<Out> outs = manager.runPolicyBatch(policyTables, tables);
                inferNs += System.nanoTime() - t0;
                batches++;
                evals += policyTables.size() + tables.size();
                return outs;
            }
        };
    }

    /** Policy あり・なしで読む */
    @Test
    public void compareTest() {
        try (TFLiteManager manager = new TFLiteManager(
                InstrumentationRegistry.getInstrumentation().getTargetContext().getAssets())) {
            Assume.assumeTrue("model_policy.tflite が無い", manager.hasPolicy());
            // Policy を使えない推論に見せる
            final TensoInterface valueOnly = new TensoInterface() {
                @Override
                public Float runCompiledModel(Table table) {
                    return manager.runCompiledModel(table);
                }

                @Override
                public Float[] runCompiledModelBatch(List<Table> tables) {
                    evals += tables.size();
                    return manager.runCompiledModelBatch(tables);
                }
            };
            for (String game : GAMES) {
                Table table = new Table(null, 0);
                for (int i = 0; i < game.length(); i += 7) {
                    table = new Table(table, Table.changeTeStringToInt(game.substring(i, i + 7)));
                }
                manager.setCacheMaxSize(0);
                think("なし", valueOnly, table, game.length() / 7);
                think("あり", timed(manager), table, game.length() / 7);
                Log.i(TAG, "推論の回数=" + batches + " 局面=" + evals + " 推論の時間=" + inferNs / 1_000_000 + "ms"
                        + " 勝率だけの局面=" + valueEvals + " 時間=" + valueNs / 1_000_000 + "ms");
            }
        }
    }
}
