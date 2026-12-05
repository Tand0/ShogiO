package com.github.tand0.shogio.tool;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/**
 * 全てをいっきにやる
 */
public class A000All {
    /**
     * メイン処理
     * @param arg arg
     * @throws SQLException SQL Exception
     * @throws IOException IO Exception
     * @throws InterruptedException 割り込まれた場合
     */
    public static void main(String[] arg) throws SQLException,IOException, InterruptedException {
        System.setOut(
                new PrintStream(
                        new FileOutputStream(FileDescriptor.out),
                        true, StandardCharsets.UTF_8));
        //
        System.out.println(A001DBCreate.class.getName());
        A001DBCreate.main(arg);
        //
        System.out.println(A002DBSmall.class.getName());
        A002DBSmall.main(arg);
        //
        //
        System.out.println(A004DBBadMove.class.getName());
        A004DBBadMove.main(arg);
        //
        System.out.println(A005DBDivide.class.getName());
        A005DBDivide.main(arg);
        //
        System.out.println(A006bDBSearch.class.getName());
        A006bDBSearch.main(arg);
        //
        System.out.println(A007DBWrite.class.getName());
        A007DBWrite.main(arg);
        //
        System.out.println(A008RunPython.class.getName());
        A008RunPython.main(arg);
    }
}
