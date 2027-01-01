package com.github.tand0.shogio.linux;

import com.github.tand0.shogio.tool.MyPropertiesAccess;
import com.github.tand0.shogio.util.PropertyDefine;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Properties;

/** TFLiteManagerLinux の SavedModel の場所のテスト (model が無くても動く) */
public class TFLiteManagerLinuxModelDirTest {

    /** model の種類ごとの置き場。resnet (と、指定なし) は app.model.dir そのもの、ほかは横の「名前 + _ + 種類」
     * (Python の A001_create.model_dir_of() と同じ決まり) */
    @Test
    public void modelRootDirOfTest() {
        final String resnet = MyPropertiesAccess.toLocalPath("E:/assets/result/resnet");
        Assert.assertEquals(resnet, TFLiteManagerLinux.modelRootDirOf("E:/assets/result/resnet", null));
        Assert.assertEquals(resnet, TFLiteManagerLinux.modelRootDirOf("E:/assets/result/resnet", ""));
        Assert.assertEquals(resnet, TFLiteManagerLinux.modelRootDirOf("E:/assets/result/resnet", "resnet"));
        Assert.assertEquals(resnet + "_se_attn",
                TFLiteManagerLinux.modelRootDirOf("E:/assets/result/resnet", " se_attn "));
        Assert.assertEquals(resnet + "_se", TFLiteManagerLinux.modelRootDirOf("E:/assets/result/resnet/", "se"));
    }

    /** config.properties に app.model.dir がある。
     * Python (A002_create_resnet.py) も同じ設定に保存するので、場所がずれない。
     * テストはモジュールのフォルダ (tool) で動くので、設定ファイルは 1 つ上から探す */
    @Test
    public void configHasModelDirTest() throws Exception {
        File config = new File("app/src/main/assets/config.properties");
        if (!config.exists()) {
            config = new File("../app/src/main/assets/config.properties");
        }
        final Properties p = new Properties();
        try (InputStream is = new FileInputStream(config)) {
            p.load(is);
        }
        final String modelDir = p.getProperty(PropertyDefine.APP_MODEL_DIR);
        Assert.assertNotNull("config.properties に app.model.dir が無い", modelDir);
        Assert.assertFalse(modelDir.isBlank());
    }

    /** GPU 版のときだけ推論をまとめる。shogio.tf.merge で変えられる */
    @Test
    public void mergeEnabledTest() {
        final String oldExt = System.getProperty(TFLiteManagerLinux.PLATFORM_EXTENSION);
        final String oldMerge = System.getProperty(TFLiteManagerLinux.MERGE_PROPERTY);
        try {
            System.clearProperty(TFLiteManagerLinux.PLATFORM_EXTENSION);
            System.clearProperty(TFLiteManagerLinux.MERGE_PROPERTY);
            Assert.assertFalse(TFLiteManagerLinux.isGpuBuild());
            Assert.assertFalse(TFLiteManagerLinux.isMergeEnabled());
            System.setProperty(TFLiteManagerLinux.PLATFORM_EXTENSION, "-gpu");
            Assert.assertTrue(TFLiteManagerLinux.isGpuBuild());
            Assert.assertTrue(TFLiteManagerLinux.isMergeEnabled());
            System.setProperty(TFLiteManagerLinux.MERGE_PROPERTY, "false");
            Assert.assertFalse(TFLiteManagerLinux.isMergeEnabled());
            System.clearProperty(TFLiteManagerLinux.PLATFORM_EXTENSION);
            System.setProperty(TFLiteManagerLinux.MERGE_PROPERTY, "true");
            Assert.assertTrue(TFLiteManagerLinux.isMergeEnabled());
        } finally {
            restore(TFLiteManagerLinux.PLATFORM_EXTENSION, oldExt);
            restore(TFLiteManagerLinux.MERGE_PROPERTY, oldMerge);
        }
    }

    /** システムプロパティを元に戻す
     * @param key 名前
     * @param value 元の値 (null は無かった)
     */
    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /** 推論に渡す局面数は、決まった大きさに切り上げる (大きさの種類を少なくして、準備のやり直しを減らす) */
    @Test
    public void paddedBatchTest() {
        Assert.assertEquals(16, TFLiteManagerLinux.paddedBatch(1));
        Assert.assertEquals(16, TFLiteManagerLinux.paddedBatch(16));
        Assert.assertEquals(32, TFLiteManagerLinux.paddedBatch(17));
        Assert.assertEquals(128, TFLiteManagerLinux.paddedBatch(100));
        Assert.assertEquals(256, TFLiteManagerLinux.paddedBatch(256));
        Assert.assertEquals(384, TFLiteManagerLinux.paddedBatch(257));
        Assert.assertEquals(1024, TFLiteManagerLinux.paddedBatch(1024));
        java.util.Set<Integer> sizes = new java.util.TreeSet<>();
        for (int n = 1; n <= TFLiteManagerLinux.MAX_BATCH_GPU; n++) {
            int p = TFLiteManagerLinux.paddedBatch(n);
            Assert.assertTrue(n + " -> " + p, (n <= p) && (p <= TFLiteManagerLinux.MAX_BATCH_GPU));
            sizes.add(p);
        }
        Assert.assertEquals(11, sizes.size());  // 16, 32, 64, 128, 256, 384, ..., 1024
    }

    /** システムプロパティ shogio.model.kind を渡すと、config.properties の app.model.kind より優先する */
    @Test
    public void modelKindPropertyTest() {
        final String old = System.getProperty(TFLiteManagerLinux.MODEL_KIND_PROPERTY);
        try {
            System.clearProperty(TFLiteManagerLinux.MODEL_KIND_PROPERTY);
            Assert.assertEquals("se_attn", TFLiteManagerLinux.modelKind("se_attn"));
            System.setProperty(TFLiteManagerLinux.MODEL_KIND_PROPERTY, "resnet");
            Assert.assertEquals("resnet", TFLiteManagerLinux.modelKind("se_attn"));
        } finally {
            if (old == null) {
                System.clearProperty(TFLiteManagerLinux.MODEL_KIND_PROPERTY);
            } else {
                System.setProperty(TFLiteManagerLinux.MODEL_KIND_PROPERTY, old);
            }
        }
    }

    /** 一時フォルダ */
    @org.junit.Rule
    public final org.junit.rules.TemporaryFolder folder = new org.junit.rules.TemporaryFolder();

    /** 対局に使う model: 勝率の model より古い Policy は使わない
     * @throws java.io.IOException ファイルを作れない場合 */
    @Test
    public void playModelDirTest() throws java.io.IOException {
        final java.io.File root = folder.getRoot();
        final java.io.File value = folder.newFolder(TFLiteManagerLinux.SAVED_MODEL_NAME);
        final java.io.File valueFile = new java.io.File(value, "saved_model.pb");
        org.junit.Assert.assertTrue(valueFile.createNewFile() && valueFile.setLastModified(2_000_000));
        org.junit.Assert.assertEquals(value, TFLiteManagerLinux.playModelDirOf(root));
        final java.io.File policy = folder.newFolder(TFLiteManagerLinux.POLICY_MODEL_NAME);
        org.junit.Assert.assertEquals(value, TFLiteManagerLinux.playModelDirOf(root));  // 中身が無い
        final java.io.File policyFile = new java.io.File(policy, "saved_model.pb");
        org.junit.Assert.assertTrue(policyFile.createNewFile() && policyFile.setLastModified(3_000_000));
        org.junit.Assert.assertEquals(policy, TFLiteManagerLinux.playModelDirOf(root));
        org.junit.Assert.assertTrue(valueFile.setLastModified(4_000_000));  // 勝率の model を学習し直した
        org.junit.Assert.assertEquals(value, TFLiteManagerLinux.playModelDirOf(root));
    }

    /** 対局の前に準備する大きさ: 推論に渡すことがある局面数が全部入っている */
    @Test
    public void paddedSizesTest() {
        org.junit.Assert.assertEquals(java.util.List.of(16, 32, 64, 128, 256, 384, 512), TFLiteManagerLinux.paddedSizes(512));
    }

    /** 王手のチャネルを足す前の model に渡す入力は、王手のチャネルだけが抜けている */
    @Test
    public void removeCheckTest() {
        final float[] input = new float[com.github.tand0.shogio.util.InputGen.INPUT_SIZE];
        for (int i = 0; i < input.length; i++) {
            input[i] = i;
        }
        final float[] old = TFLiteManagerLinux.removeCheck(input);
        Assert.assertEquals(81 * 44, old.length);
        for (int p = 0; p < 81; p++) {
            for (int c = 0; c < 44; c++) {
                Assert.assertEquals(p * 46 + ((c < 42) ? c : c + 2), old[p * 44 + c], 0f);
            }
        }
    }
}
