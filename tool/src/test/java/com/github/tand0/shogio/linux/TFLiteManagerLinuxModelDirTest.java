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

    /** SavedModel のフォルダは、app.model.dir の下の model_saved_model */
    @Test
    public void testModelDirOf() {
        final String expected = new File(MyPropertiesAccess.toLocalPath("E:/assets/result/resnet"),
                "model_saved_model").toString();
        Assert.assertEquals(expected, TFLiteManagerLinux.modelDirOf("E:/assets/result/resnet"));
    }

    /** config.properties に app.model.dir がある。
     * Python (A002_create_resnet.py) も同じ設定に保存するので、場所がずれない。
     * テストはモジュールのフォルダ (tool) で動くので、設定ファイルは 1 つ上から探す */
    @Test
    public void testConfigHasModelDir() throws Exception {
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
    public void testMergeEnabled() {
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
    public void testPaddedBatch() {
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
}
