package com.github.tand0.shogio;

import java.util.ArrayList;
import java.util.List;

/**
 * オープンソースソフトウェアのライセンスの 1 件 (OssLicenseActivity が表示する)。
 * 一覧は assets/oss/licenses.tsv に書く
 *
 * @param name 名前
 * @param modules モジュール (例: com.google.guava:guava, failureaccess)
 * @param license ライセンスの名前
 * @param file ライセンス本文のファイル (assets/oss の下。無ければ空文字列)
 * @param url URL
 */
public record OssLicense(String name, String modules, String license, String file, String url) {

    /** 一覧のファイル (assets の下) */
    public static final String LIST = "oss/licenses.tsv";

    /** ライセンス本文のフォルダ (assets の下) */
    public static final String DIR = "oss/";

    /**
     * 一覧のファイルを読む。
     * 1 行に 1 件、タブ区切りで「名前、モジュール、ライセンスの名前、ライセンス本文のファイル、URL」。
     * 空の行と # で始まる行は読み飛ばす。列が足りない行も読み飛ばす
     * @param text 一覧のファイルの中身
     * @return 一覧 (書いてある順)
     */
    public static List<OssLicense> parse(String text) {
        final List<OssLicense> list = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            final String[] c = line.split("\t", -1);
            if (c.length < 5) {
                continue;
            }
            list.add(new OssLicense(c[0].trim(), c[1].trim(), c[2].trim(), c[3].trim(), c[4].trim()));
        }
        return list;
    }

    /**
     * ライセンス本文のファイルがあるか
     * @return あれば true
     */
    public boolean hasFile() {
        return !file.isEmpty();
    }
}
