package com.github.tand0.shogio.tool;


import java.io.File;
import java.io.IOException;
import java.util.Map;

/**
 * WSL で Python の学習 (tool/src/run_create.sh から A001_create.py) を動かす。
 * <p>
 * 学習率を指定すると、環境変数 {@value #LEARNING_RATE_ENV} で Python に渡す
 * (Windows の環境変数は、WSLENV に名前を書いたものだけが WSL に渡る)。
 */
public class A007RunPython {
    /** 学習率を Python に渡す環境変数の名前 (A001_create.py が読む) */
    public static final String LEARNING_RATE_ENV = "SHOGIO_LEARNING_RATE";

    /**
     * メイン処理 (学習率は Python の既定値)
     * @param ignoredArg arg (使わない)
     * @throws IOException IO Exception
     */
    public static void main(String[] ignoredArg) throws IOException {
        run(null);
    }

    /**
     * 学習を動かす
     * @param learningRate 学習率 (null の場合は Python の既定値)
     * @throws IOException IO Exception
     */
    public static void run(String learningRate) throws IOException {
        runScript("./run_create.sh", learningRate);
    }

    /**
     * WSL でシェルスクリプトを動かす
     * @param script スクリプト (tool/src から見た名前)
     * @param learningRate 学習率 (null の場合は渡さない)
     * @throws IOException IO Exception
     */
    static void runScript(String script, String learningRate) throws IOException {
        File file = new File(".").getAbsoluteFile();
        file = new File(file, "tool/src");
        System.out.println(file);
        // インスタンス化
        ProcessBuilder pb = new ProcessBuilder(
                //"cmd.exe", "/c", "start",
                // A007RunPython.class.getName(),  // window title
                "wsl.exe", "-e", "bash", script);
        if (learningRate != null) {
            setLearningRate(pb.environment(), learningRate);
            System.out.println("learning rate=" + learningRate);
        }
        //
        // 標準エラー(stderr)を標準出力(stdout)に合流させる
        pb.redirectErrorStream(true);
        //
        // 標準出力(stdout)を出力する
        pb.inheritIO();
        // カレントフォルダを設定（Windows側のパスをFileオブジェクトで指定）
        pb.directory(file);
        try {
            // プロセスの開始
            Process process = pb.start();
            int exitCode = process.waitFor();
            Thread.sleep(1000);
            System.out.println("exit_code: " + exitCode);
        } catch (IOException | InterruptedException e) {
            System.out.println(e.getMessage());
        }
    }

    /**
     * 学習率を環境変数に入れ、WSL に渡るように WSLENV に名前を足す
     * @param env 子プロセスの環境変数
     * @param learningRate 学習率
     */
    static void setLearningRate(Map<String, String> env, String learningRate) {
        env.put(LEARNING_RATE_ENV, learningRate);
        final String wslEnv = env.get("WSLENV");
        if ((wslEnv == null) || wslEnv.isEmpty()) {
            env.put("WSLENV", LEARNING_RATE_ENV);
        } else if (!(":" + wslEnv + ":").contains(":" + LEARNING_RATE_ENV + ":")) {
            env.put("WSLENV", wslEnv + ":" + LEARNING_RATE_ENV);
        }
    }
}
