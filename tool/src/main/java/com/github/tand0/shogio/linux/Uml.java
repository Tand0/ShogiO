package com.github.tand0.shogio.linux;

import net.sourceforge.plantuml.GeneratedImage;
import net.sourceforge.plantuml.SourceFileReader;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * 説明用の図 (PlantUML の .puml) を PNG にする。
 * PNG は .puml と同じフォルダに、同じ名前 (拡張子だけ .png) で置く。
 * <p>
 * 使い方 (引数を省略すると doc/第二版/plantuml):
 * <pre>
 *   ./gradlew :tool:uml
 *   ./gradlew :tool:uml -PumlDir=フォルダ
 * </pre>
 */
public class Uml {

    /** 引数を省略したときのフォルダ (プロジェクトのフォルダからの相対パス) */
    public static final String DEFAULT_DIR = "doc/第二版/plantuml";

    /** .puml の文字コード */
    public static final String CHARSET = "UTF-8";

    /** メイン部分
     * @param args 0 番目に .puml のあるフォルダ (省略可)
     * @throws IOException 読み書きできない場合
     */
    public static void main(String[] args) throws IOException {
        // 画面のない環境 (WSL や Gradle の子プロセス) でも動くようにする
        System.setProperty("java.awt.headless", "true");
        final File dir = (args.length > 0) ? new File(args[0]) : findDefaultDir(new File("."));
        final int errors = new Uml().run(dir);
        if (errors != 0) {
            System.exit(1);
        }
    }

    /** カレントフォルダから上にたどって、DEFAULT_DIR を探す
     * (Gradle から動かすとカレントフォルダが tool になるため)
     * @param start 探し始めるフォルダ
     * @return 見つかったフォルダ。見つからなければ start からの DEFAULT_DIR
     */
    static File findDefaultDir(File start) {
        for (File f = start.getAbsoluteFile(); f != null; f = f.getParentFile()) {
            final File dir = new File(f, DEFAULT_DIR);
            if (dir.isDirectory()) {
                return dir;
            }
        }
        return new File(start, DEFAULT_DIR);
    }

    /** フォルダの .puml を、名前の順にすべて PNG にする
     * @param dir .puml のあるフォルダ
     * @return 失敗した .puml の数
     * @throws IOException フォルダが無い場合、または読み書きできない場合
     */
    public int run(File dir) throws IOException {
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".puml"));
        if (files == null) {
            throw new IOException("フォルダがありません: " + dir.getAbsolutePath());
        }
        Arrays.sort(files);
        int errors = 0;
        for (File file : files) {
            if (!toPng(file)) {
                errors++;
            }
        }
        System.out.println("done: " + files.length + " files, " + errors + " errors, dir=" + dir.getAbsolutePath());
        return errors;
    }

    /** 1 つの .puml を PNG にする
     * @param file .puml
     * @return 成功したら true (文法の誤りがあれば false。その場合もエラーの画像はできる)
     * @throws IOException 読み書きできない場合
     */
    public boolean toPng(File file) throws IOException {
        // false: @startuml の後ろに書いた名前があればその名前、なければ .puml と同じ名前にする
        final SourceFileReader reader = new SourceFileReader(false, file, file.getAbsoluteFile().getParentFile(), CHARSET);
        final List<GeneratedImage> images = reader.getGeneratedImages();
        if (images.isEmpty()) {
            System.out.println("NG " + file.getName() + " : @startuml が見つかりません");
            return false;
        }
        boolean ok = true;
        for (GeneratedImage image : images) {
            if (image.lineErrorRaw() != -1) {
                System.out.println("NG " + file.getName() + " : " + image.lineErrorRaw() + " 行目に誤りがあります");
                ok = false;
            } else {
                System.out.println("OK " + file.getName() + " -> " + image.getPngFile().getName());
            }
        }
        return ok;
    }
}
