package com.github.tand0.shogio.fight;

import com.github.tand0.shogio.tool.MyPropertiesAccess;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/** 「名前=値」の形の引数 */
final class FightArgs {
    /** やねうら王の実行ファイルの既定値 */
    static final String DEFAULT_ENGINE =
            "D:/gitwork/YaneuraOu/YaneuraOu_NNUE_halfkp_256x2_32_32-V900Git_AVXVNNI.exe";

    /** 対局の記録を置くフォルダの既定値 (プロジェクトのルートから。git には入らない) */
    static final String DEFAULT_OUT = "tool/build/fight/match";

    /** 名前と値 */
    private final Map<String, String> map = new TreeMap<>();

    /**
     * 引数を解析する
     * @param arg 「名前=値」の形の引数
     * @param defaults 使える名前と既定値
     */
    FightArgs(String[] arg, Map<String, String> defaults) {
        map.putAll(defaults);
        for (String a : arg) {
            final int pos = a.indexOf('=');
            if (pos <= 0) {
                throw new IllegalArgumentException("名前=値 の形で指定してください: " + a);
            }
            final String key = a.substring(0, pos).trim();
            if (!defaults.containsKey(key)) {
                throw new IllegalArgumentException("知らない引数です: " + key + " (使えるもの: " + defaults.keySet() + ")");
            }
            map.put(key, a.substring(pos + 1).trim());
        }
    }

    /** 文字列の値
     * @param key 名前
     * @return 値
     */
    String text(String key) {
        return map.get(key);
    }

    /** 数の値
     * @param key 名前
     * @return 値
     */
    int number(String key) {
        return Integer.parseInt(map.get(key));
    }

    /** ファイルの値 (D:/ の形は、WSL では /mnt/d/ にする)
     * @param key 名前
     * @return 絶対パスのファイル
     */
    File file(String key) {
        return new File(MyPropertiesAccess.toLocalPath(map.get(key))).getAbsoluteFile();
    }
}
