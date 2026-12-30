package com.github.tand0.shogio.tool;

import java.io.IOException;

/**
 * WSL で Policy の学習 (tool/src/run_policy.sh から A004_create_policy.py) を動かす。
 * 今の model と学習データの両方より新しい Policy があれば、Python 側が学習を飛ばす。
 */
public class A009RunPolicy {
    /**
     * メイン処理
     * @param ignoredArg arg (使わない)
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws IOException {
        A007RunPython.runScript("./run_policy.sh", null);
    }
}
