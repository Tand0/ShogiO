package com.github.tand0.shogio.engin;

import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.DatabaseTable;
import com.github.tand0.shogio.util.Table;
import com.github.tand0.shogio.util.TableDefine;
import com.github.tand0.shogio.util.TensoInterface;

import org.junit.Assert;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** engin パッケージのテスト用ユーティリティ */
final class EngineTestUtil {
    private EngineTestUtil() {
    }

    /** 局面のハッシュから決まる、決定的な評価値を返すモック */
    static final TensoInterface HASH_TENSO = table -> (table.hashCode() & 0xFFFF) / 65535f;

    /** 駒の価値 (添字は Table.getKomaNari() の値: 1..7 は生駒、9..15 は成駒) */
    private static final int[] KOMA_VALUE = {
            0, 1, 3, 4, 5, 6, 8, 10, // 空白, 歩, 香, 桂, 銀, 金, 角, 飛
            0,                       // 玉
            6, 6, 6, 6, 0, 10, 12,   // と, 成香, 成桂, 成銀, (金), 馬, 竜
    };

    /** 駒得 (盤上と持ち駒) から先手勝率を返すモック。駒の取り合いを正しく読めるかの確認用 */
    static final TensoInterface MATERIAL_TENSO = table -> {
        int diff = 0;
        for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
            byte koma = table.getKoma(pos);
            if (koma == TableDefine.pNull) {
                continue;
            }
            int v = KOMA_VALUE[Table.getKomaNari(koma)];
            diff += (Table.isSideKoma(koma) == 0) ? v : -v;
        }
        for (byte k = TableDefine.pP; k <= TableDefine.pR; k++) {
            diff += KOMA_VALUE[k] * (table.getTegoma(k, 0) - table.getTegoma(k, 1));
        }
        return 0.5f + diff / 1000f;
    };

    /** 結果を捨てる SendListener */
    static final SendListener NOP_LISTENER = x -> { };

    /** 初期局面 */
    static Table initTable() {
        return new Table(null, 0);
    }

    /**
     * CSA 形式で指し手を進めた局面を作る
     * @param moves "+7776FU" 形式の指し手
     * @return 局面
     */
    static Table play(String... moves) {
        Table t = initTable();
        for (String m : moves) {
            t = new Table(t, Table.changeTeStringToInt(m));
        }
        return t;
    }

    /**
     * シード固定のランダム対局で局面を作る（終局したらその直前で止める）
     * @param seed 乱数シード
     * @param moves 手数
     * @return 局面
     */
    static Table randomPosition(long seed, int moves) {
        Random rand = new Random(seed);
        Table t = initTable();
        for (int i = 0; i < moves; i++) {
            List<AbstractTable> c = t.createChild();
            if (c.size() <= 1) {
                break;
            }
            Table next = c.get(rand.nextInt(c.size())).table;
            if (next.equals(t)) {
                break;
            }
            t = next;
        }
        return t;
    }

    /**
     * テスト用アセットの CSA ファイルを読んで最終局面を返す
     * @param dir ディレクトリ名 (mate, mate_engine, mate_not)
     * @param name ファイル名
     * @return 最終局面
     */
    static Table loadCsa(String dir, String name) throws IOException {
        File file = new File(new File(".").getAbsoluteFile(), "src/test/assets/" + dir + "/" + name);
        List<DatabaseTable> eval = new ArrayList<>();
        try (FileInputStream fr = new FileInputStream(file)) {
            Assert.assertTrue(file.getName(), TableDefine.runFile(file.getAbsolutePath(), fr, eval, false, 0));
        }
        Assert.assertFalse(eval.isEmpty());
        return eval.getLast().table;
    }

    /**
     * 1局面だけのリクエストを作る
     * @param table 局面
     * @param turn 手数
     * @param display 表示モード
     * @return リクエスト
     */
    static EngineRequest request(Table table, int turn, boolean display) {
        List<AbstractTable> list = new ArrayList<>();
        list.add(new AbstractTable(table));
        return new EngineRequest(NOP_LISTENER, turn, list, display, 0);
    }

    /**
     * エンジンを1回動かす (Engine.run() と同じく fail() を先に呼ぶ)
     * @param engine エンジン
     * @param r リクエスト
     * @return 応答
     */
    static EngineResponse think(Engine engine, EngineRequest r) {
        engine.fail(r);
        engine.createNow(r);
        return engine.getNow();
    }

    /**
     * 応答の指し手を CSA 文字列にする
     * @param res 応答
     * @return CSA 文字列
     */
    static String teString(EngineResponse res) {
        return Table.changeTeIntToString(res.te());
    }
}
