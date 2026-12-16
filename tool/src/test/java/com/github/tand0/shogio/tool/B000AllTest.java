package com.github.tand0.shogio.tool;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * B000All (学習を一回り進める) の引数の解析と、ファイルの片付けのテスト
 */
public class B000AllTest {
    /** 作業用のフォルダ */
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** A004DBSearch の引数とそれ以外を分け、学習率は既定で小さい値にする */
    @Test
    public void parseTest() {
        B000All.Options o = B000All.parse(new String[] {"limit=2000000", "Depth=2", "dry=true"});
        Assert.assertEquals(List.of("limit=2000000", "depth=2"), o.searchArgs());
        Assert.assertEquals(B000All.DEFAULT_LEARNING_RATE, o.learningRate());
        Assert.assertFalse(o.scratch());
        Assert.assertTrue(o.dryRun());
        Assert.assertNull(o.model());
        //
        o = B000All.parse(new String[] {"lr=3e-4", "model=E:/m/model_saved_model"});
        Assert.assertEquals("3e-4", o.learningRate());
        Assert.assertEquals("E:/m/model_saved_model", o.model());
        //
        // 最初から学習し直すときは、学習率を指定しなければ Python の既定値
        o = B000All.parse(new String[] {"scratch=true"});
        Assert.assertTrue(o.scratch());
        Assert.assertNull(o.learningRate());
        Assert.assertEquals("1e-3", B000All.parse(new String[] {"scratch=true", "lr=1e-3"}).learningRate());
        //
        Assert.assertEquals(B000All.DEFAULT_LEARNING_RATE, B000All.parse(null).learningRate());
    }

    /** 知らない引数、形の違う引数、範囲外の学習率はエラーにする (片付ける前に止める) */
    @Test
    public void parseErrorTest() {
        for (String[] bad : new String[][] {
                {"foo=1"}, {"A004"}, {"lr=abc"}, {"lr=1e-6"}, {"lr=1"}, {"lr=-0.1"}}) {
            try {
                B000All.parse(bad);
                Assert.fail("エラーにならない: " + String.join(" ", bad));
            } catch (IllegalArgumentException e) {
                // 期待どおり
            }
        }
    }

    /** 学習の結果のファイルを作る */
    private record Files4(File searchDb, File savedModel, Path totalBinDir, File modelKeras) { }

    /**
     * 探索値の DB、model、学習データ、model.keras を作る
     * @param searchTime 探索値の DB の更新時刻
     * @param modelTime model の更新時刻
     * @return 作ったファイル
     * @throws IOException 作れない場合
     */
    private Files4 make(long searchTime, long modelTime) throws IOException {
        File searchDb = tmp.newFile("mytable_total_search.db");
        File savedModel = new File(tmp.newFolder("model_saved_model"), "saved_model.pb");
        Assert.assertTrue(savedModel.createNewFile());
        Path bin = tmp.newFolder("bin_mytable_total").toPath();
        Files.writeString(bin.resolve(A005DBWrite.COUNT_FILE), "{}");
        Files.writeString(bin.resolve(A005DBWrite.TRAIN_PREFIX + "0" + A005DBWrite.RECORD_SUFFIX), "x");
        File modelKeras = tmp.newFile("model.keras");
        Assert.assertTrue(searchDb.setLastModified(searchTime));
        Assert.assertTrue(savedModel.setLastModified(modelTime));
        return new Files4(searchDb, savedModel, bin, modelKeras);
    }

    /** model が探索値の DB より新しい: 探索値の DB を .old にし、total の学習データを消す。model.keras は残す */
    @Test
    public void prepareAfterTrainingTest() throws IOException {
        Files4 f = make(1_000_000_000_000L, 1_000_000_100_000L);
        List<String> actions = B000All.prepare(
                f.searchDb(), f.savedModel(), f.totalBinDir(), f.modelKeras(), false, false);
        Assert.assertEquals(2, actions.size());
        Assert.assertFalse(f.searchDb().exists());
        Assert.assertTrue(new File(f.searchDb().getPath() + ".old").exists());
        Assert.assertFalse(Files.exists(f.totalBinDir()));
        Assert.assertTrue(f.modelKeras().exists());
    }

    /** 表示だけの場合は何も変えない */
    @Test
    public void prepareDryRunTest() throws IOException {
        Files4 f = make(1_000_000_000_000L, 1_000_000_100_000L);
        List<String> actions = B000All.prepare(
                f.searchDb(), f.savedModel(), f.totalBinDir(), f.modelKeras(), true, true);
        Assert.assertEquals(3, actions.size());
        Assert.assertTrue(f.searchDb().exists());
        Assert.assertTrue(Files.exists(f.totalBinDir().resolve(A005DBWrite.COUNT_FILE)));
        Assert.assertTrue(f.modelKeras().exists());
    }

    /** 探索値の DB が model より新しい (今の model で探索済み): 何も片付けない (途中で止まった後のやり直し) */
    @Test
    public void prepareAlreadySearchedTest() throws IOException {
        Files4 f = make(1_000_000_100_000L, 1_000_000_000_000L);
        List<String> actions = B000All.prepare(
                f.searchDb(), f.savedModel(), f.totalBinDir(), f.modelKeras(), false, false);
        Assert.assertEquals(1, actions.size());  // 残すという表示だけ
        Assert.assertTrue(f.searchDb().exists());
        Assert.assertTrue(Files.exists(f.totalBinDir().resolve(A005DBWrite.COUNT_FILE)));
    }

    /** 最初から学習し直す場合は、model.keras を .old にする */
    @Test
    public void prepareScratchTest() throws IOException {
        Files4 f = make(1_000_000_100_000L, 1_000_000_000_000L);
        B000All.prepare(f.searchDb(), f.savedModel(), f.totalBinDir(), f.modelKeras(), true, false);
        Assert.assertFalse(f.modelKeras().exists());
        Assert.assertTrue(new File(f.modelKeras().getPath() + ".old").exists());
    }

    /** 探索値の DB がまだ無い場合は何もしない (A004DBSearch が作る) */
    @Test
    public void prepareNoSearchDbTest() throws IOException {
        Files4 f = make(1_000_000_000_000L, 1_000_000_100_000L);
        Assert.assertTrue(f.searchDb().delete());
        Assert.assertTrue(B000All.prepare(
                f.searchDb(), f.savedModel(), f.totalBinDir(), f.modelKeras(), false, false).isEmpty());
        Assert.assertTrue(Files.exists(f.totalBinDir().resolve(A005DBWrite.COUNT_FILE)));
    }
}
