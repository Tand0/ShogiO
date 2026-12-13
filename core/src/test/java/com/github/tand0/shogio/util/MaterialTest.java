package com.github.tand0.shogio.util;

import org.junit.Assert;
import org.junit.Test;

/** 駒の損得のテスト */
public class MaterialTest {
    /** 初期局面は駒の損得が無い */
    @Test
    public void initialTest() {
        Table table = new Table(null, 0);
        Assert.assertEquals(0, Material.score(table));
        Assert.assertEquals(0.5, Material.senteRate(table), 1e-9);
    }

    /** 後手の飛車を先手の持ち駒にした局面は、先手が飛車 2 枚分 (盤上の飛車が無くなり、持ち駒が増える) 得 */
    @Test
    public void rookTest() {
        Table table = new Table("sfen lnsgkgsnl/7b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b R 1");
        Assert.assertEquals(2 * Material.value(TableDefine.pR), Material.score(table));
        Assert.assertTrue(0.5 < Material.senteRate(table));
        // 手番が変わっても先手から見た値は同じ
        Table gote = new Table("sfen lnsgkgsnl/7b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL w R 1");
        Assert.assertEquals(Material.score(table), Material.score(gote));
    }

    /** 駒を取ると損得が変わり、成り駒は元の駒より価値が高い */
    @Test
    public void captureTest() {
        Table table = new Table(null, 0);
        table = new Table(table, Table.changeTeStringToInt("+7776FU"));
        table = new Table(table, Table.changeTeStringToInt("-3334FU"));
        // 角交換 (先手が角を取って馬になる)
        table = new Table(table, Table.changeTeStringToInt("+8822UM"));
        // 先手: 角を 1 枚持ち駒にして、盤上の角が馬になった。後手: 角が無くなった
        final int expected = Material.value(TableDefine.pB)          // 持ち駒の角
                + (Material.value((byte) (TableDefine.pB + TableDefine.pK)) - Material.value(TableDefine.pB)) // 角→馬
                + Material.value(TableDefine.pB);                    // 後手の角が無くなった
        Assert.assertEquals(expected, Material.score(table));
    }

}
