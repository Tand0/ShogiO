package com.github.tand0.shogio;

import android.app.Application;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** メインアプリケーション */
public class MainApplication extends Application {

    /** プロパティの位置 */
    private static final String PROPERTIES = "config.properties";

    /** プロパティ */
    protected Properties properties = new Properties();

    /** プロパティの stream を取る
     *
     * @return プロパティファイルの入力ストリーム
     * @throws IOException ファイルの読み込みに失敗した場合
     */
    protected InputStream getPropertiesStream() throws IOException{
        return this.getAssets().open(PROPERTIES);
    }
    /** コンストラクタ */
    public MainApplication() {
    }
    /** アプリケーションの生成
     * プロパティファイルを読み込む (読み込めない場合は空のまま)
     */
    @Override
    public void onCreate() {
        super.onCreate();
        try (InputStream is = getPropertiesStream()) {
            properties.load(is); // Propertiesに読み込む
        } catch (IOException e) {
            // EMPTY
        }
    }
    /**
     * プロパティの取得
     * @param key プロパティの名前 (PropertyDefine の値)
     * @param defaultValue デフォルト値
     * @return プロパティの値 (無い場合はデフォルト値)
     */
    public String getString(String key, String defaultValue) {
        if (properties == null) {
            return defaultValue;
        }
        return properties.getProperty(key, defaultValue);
    }

    /**
     * プロパティの取得 (数値)
     * @param key プロパティの名前 (PropertyDefine の値)
     * @param defaultValue デフォルト値
     * @return プロパティの値 (無い場合や数値でない場合はデフォルト値)
     */
    public int getInt(String key, int defaultValue) {
        String string =  getString(key, "" + defaultValue);
        int result;
        try {
            result = Integer.parseInt(string);
        } catch (NumberFormatException e) {
            result = defaultValue;
        }
        return result;
    }

}
