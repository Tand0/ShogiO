package com.github.tand0.shogio.util;

import static com.github.tand0.shogio.util.TableDefine.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 盤面のテスト
 */
public class TableTest {

    /** コンストラクタ */
    public TableTest() {
    }

    /**
     * equalsTableOnlyTest のテスト
     */
    @Test
    public void equalsTableOnlyTest() {
        Table table = new Table(null, 0);
        //
        // おなじなのだから同じになる
        Assert.assertTrue(table.equalsTableOnly(table));
        //
        // 違うものは違う
        Table tableNext = new Table(table, Table.changeTeStringToInt("+2726FU"));
        Assert.assertFalse(table.equalsTableOnly(tableNext));
        //
        table = new Table(null, 0);
        table.setKoma(pNull,0);
        table.setTegoma(pL, 0, 1);
        //
        tableNext = new Table(null, 0);
        tableNext.setKoma(pNull,0);
        tableNext.setTegoma(pL, 1, 1);
        //
        // おなじなのだから同じになる
        Assert.assertTrue(table.equalsTableOnly(tableNext));
        //
        //
        // 違うものは違う
        tableNext.setSide(1);
        Assert.assertFalse(table.equalsTableOnly(tableNext));
    }
    /** sfen のテスト
     * @throws IOException exception
     */
    @Test
    public void runFileDbStreamTest() throws IOException {
        String baseString = """
sfen l4g1nl/1r1sg1k2/p3sp1p1/2p1p1p1p/1p1R5/2P1PP1PP/PPN3P2/1b2G1SK1/L4G1NL b BN2Ps 41
B*6f 5c4d 0 0 10
N*4e 8h7g+ 0 0 2
""";
        String fileName = "aaa." + EXTENSION_DB;
        boolean learn = false;
        int rate = 0;
        try (InputStream is = new ByteArrayInputStream(
                baseString.getBytes(StandardCharsets.UTF_8))) {
            List<DatabaseTable> eval = new ArrayList<>();
            boolean result = runFile(fileName, is, eval, learn, rate);
            Assert.assertEquals(5, eval.size());
            Assert.assertFalse(result);
        }
    }
    /** 基本盤面の確認
     * ｘ軸が反転している場合は、飛車角が反転するので検知できる
     */
    @Test
    public void p18Test() {
        String sfen = "sfen lnsgkgsnl/1r5b1/9/9/9/9/9/1B5R1/LNSGKGSNL b 18P";
        Table table = new Table(sfen); // sfenで初期盤面を再現
        Assert.assertEquals(18, table.getTegoma(pP, 0));
        Assert.assertEquals(0 , table.getTegoma(pP, 1));
        Assert.assertEquals(18, table.getTegomaNum(0));
        Assert.assertEquals(0 , table.getTegomaNum(1));
        //
        sfen = "sfen lnsgkgsnl/1r5b1/9/9/9/9/9/1B5R1/LNSGKGSNL b 18p";
        table = new Table(sfen); // sfenで初期盤面を再現
        Assert.assertEquals(0 , table.getTegoma(pP, 0));
        Assert.assertEquals(18, table.getTegoma(pP, 1));
        Assert.assertEquals(0 , table.getTegomaNum(0));
        Assert.assertEquals(18, table.getTegomaNum(1));
    }
    /** 基本盤面の確認
     * ｘ軸が反転している場合は、飛車角が反転するので検知できる
     */
    @Test
    public void baseTest() {
        String sfen = "sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b -";
        Table sfenOnly = new Table(sfen); // sfenで初期盤面を再現
        Table baseOnly = new Table(null, 0); // 初期盤面
        Assert.assertEquals(sfenOnly,baseOnly); // 初期盤面が同じこと！
    }
    /** 持ちコマのチェック */
    @Test
    public void baseMochiTest() {
        String sfen = "sfen lnsgkgsnl/1r5b1/1pppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b P 1048";
        Table sfenOnly = new Table(sfen);
        Assert.assertEquals(0, sfenOnly.getSide()); // 先手番
        Assert.assertEquals(1, sfenOnly.getTegoma(pP, 0)); // 先手歩１枚
        //
        sfen = "sfen 1nsgkgsnl/1r5b1/2ppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL w 2PL";
        Assert.assertEquals(0, sfenOnly.getSide()); // 後手番
        sfenOnly = new Table(sfen);
        Assert.assertEquals(2, sfenOnly.getTegoma(pP, 0)); // 先手歩2枚
        Assert.assertEquals(1, sfenOnly.getTegoma(pL, 0)); // 桂馬１枚
        //
    }
    
    /**エラーが出たパターン
     */
    @Test
    public void baseMyTest() {
        String sfen = "sfen lr3g1nl/3sg1kb1/p3sp1p1/2p1p1p1p/3S5/PBP2PP1P/1P2P2P1/L+p1RG1SK1/5G1NL b N2Pn 45";
        Table sfenOnly = new Table(sfen); // sfenで初期盤面を再現
        Assert.assertEquals(0, sfenOnly.getSide());
        Assert.assertEquals(1, sfenOnly.getTegoma(pN, 0));
        Assert.assertEquals(2, sfenOnly.getTegoma(pP, 0));
    }
    
    /** 移動のテスト。飛車先の歩を前進させて２枚の歩を取る
      */
    @Test
    public void baseMoveTest() {
        Table only = new Table(null, 0);
        int csa = Table.changeTeStringToInt("+2726FU");
        int usi = only.changeUsiTeToInt("2g2f");
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("-4132KI");
        usi = only.changeUsiTeToInt("4a3b"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("+2625FU");
        usi = only.changeUsiTeToInt("2f2e"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("-3242KI");
        usi = only.changeUsiTeToInt("3b4b"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("+2524FU");
        usi = only.changeUsiTeToInt("2e2d"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("-4232KI");
        usi = only.changeUsiTeToInt("4b3b"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("+2423TO");
        usi = only.changeUsiTeToInt("2d2c+"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("-3242KI");
        usi = only.changeUsiTeToInt("3b4b"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        csa =  Table.changeTeStringToInt("+2333TO");
        usi = only.changeUsiTeToInt("2c3c"); // 1a 2b 3c 4d 5e 6f 7g 8h 9i
        Assert.assertEquals(csa,usi);
        only = new Table(only,csa);
        //
        // 先手に歩が２枚持ちコマに入っていたらOK
        Assert.assertEquals(2, only.getTegoma(pP,0));
        //
    }
    /** 先手のコマの移動が正しいか確認する */
    @Test
    public void komaSenteTest() {
        TableTest.find(pP, 9 - 1, 4 - 1,"+9493TO","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pP, 5 - 1, 5 - 1,"+5554FU","+1112OU","+1121OU","+1122OU");
        TableTest.find(pP, 5 - 1, 4 - 1,"+5453TO","+1112OU","+1121OU","+1122OU");
        TableTest.find(pP, 5 - 1, 3 - 1,"+5352TO","+1112OU","+1121OU","+1122OU");
        TableTest.find(pP, 5 - 1, 2 - 1,"+5251TO","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pL, 5 - 1, 2 - 1,"+5251NY","+1112OU","+1121OU","+1122OU");
        TableTest.find(pL, 5 - 1, 3 - 1,"+5351NY","+5352KY","+5352NY","+1112OU","+1121OU","+1122OU");
        TableTest.find(pL, 5 - 1, 4 - 1,"+5451NY","+5452KY","+5452NY","+5453KY","+5453NY","+1112OU","+1121OU","+1122OU");
        TableTest.find(pL, 5 - 1, 9 - 1,"+5951NY","+5952KY","+5952NY","+5953NY","+5953KY","+5954KY","+5955KY","+5956KY","+5957KY","+5958KY","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pN, 5 - 1, 3 - 1,"+5341NK","+5361NK","+1112OU","+1121OU","+1122OU");
        TableTest.find(pN, 5 - 1, 4 - 1,"+5442NK","+5462NK","+1112OU","+1121OU","+1122OU");
        TableTest.find(pN, 5 - 1, 5 - 1,"+5543KE","+5543NK","+5563KE","+5563NK","+1112OU","+1121OU","+1122OU");
        TableTest.find(pN, 5 - 1, 6 - 1,"+5644KE","+5664KE","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pS, 5 - 1, 2 - 1,"+5241GI","+5241NG","+5243GI","+5243NG","+5251GI","+5251NG","+5261GI","+5261NG","+5263GI","+5263NG","+1112OU","+1121OU","+1122OU");
        TableTest.find(pS, 5 - 1, 3 - 1,"+5342GI","+5342NG","+5344GI","+5344NG","+5352GI","+5352NG","+5362GI","+5362NG","+5364GI","+5364NG","+1112OU","+1121OU","+1122OU");
        TableTest.find(pS, 5 - 1, 4 - 1,"+5443GI","+5443NG","+5445GI","+5453GI","+5453NG","+5463GI","+5463NG","+5465GI","+1112OU","+1121OU","+1122OU");
        TableTest.find(pS, 5 - 1, 5 - 1,"+5544GI","+5546GI","+5554GI","+5564GI","+5566GI","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pG, 5 - 1, 2 - 1,"+5241KI","+5242KI","+5251KI","+5253KI","+5261KI","+5262KI","+1112OU","+1121OU","+1122OU");
        TableTest.find(pG, 5 - 1, 3 - 1,"+5342KI","+5343KI","+5352KI","+5354KI","+5362KI","+5363KI","+1112OU","+1121OU","+1122OU");
        TableTest.find(pG, 5 - 1, 4 - 1,"+5443KI","+5444KI","+5453KI","+5455KI","+5463KI","+5464KI","+1112OU","+1121OU","+1122OU");
        TableTest.find(pG, 5 - 1, 5 - 1,"+5544KI","+5545KI","+5554KI","+5556KI","+5564KI","+5565KI","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pB, 5 - 1, 2 - 1,"+5216UM","+5225UM","+5234UM","+5241UM","+5243UM","+5261UM","+5263UM","+5274UM","+5285UM","+5296UM","+1112OU","+1121OU","+1122OU");
        TableTest.find(pB, 5 - 1, 3 - 1,"+5317UM","+5326UM","+5331UM","+5335UM","+5342UM","+5344UM","+5362UM","+5364UM","+5371UM","+5375UM","+5386UM","+5397UM","+1112OU","+1121OU","+1122OU");
        TableTest.find(pB, 5 - 1, 4 - 1,"+5418KA","+5421UM","+5427KA","+5432UM","+5436KA","+5443UM","+5445KA","+5463UM","+5465KA","+5472UM","+5476KA","+5481UM","+5487KA","+5498KA","+1112OU","+1121OU","+1122OU");
        // TableTest.find(pB, 5 - 1, 5 - 1,"+5519KA","+5522UM","+5528KA","+5533UM","+5537KA","+5544KA","+5546KA","+5564KA","+5566KA","+5573UM","+5577KA","+5582UM","+5591UM","+5588KA","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pR, 5 - 1, 2 - 1,"+5212RY","+5222RY","+5232RY","+5242RY","+5251RY","+5253RY","+5254RY","+5255RY","+5256RY","+5257RY","+5258RY","+5259RY","+5262RY","+5272RY","+5282RY","+5292RY","+1112OU","+1121OU","+1122OU");
        TableTest.find(pR, 5 - 1, 3 - 1,"+5313RY","+5323RY","+5333RY","+5343RY","+5351RY","+5352RY","+5354RY","+5355RY","+5356RY","+5357RY","+5358RY","+5359RY","+5363RY","+5373RY","+5383RY","+5393RY","+1112OU","+1121OU","+1122OU");
        TableTest.find(pR, 5 - 1, 4 - 1,"+5414HI","+5424HI","+5434HI","+5444HI","+5451RY","+5452RY","+5453RY","+5455HI","+5456HI","+5457HI","+5458HI","+5459HI","+5464HI","+5474HI","+5484HI","+5494HI","+1112OU","+1121OU","+1122OU");
        TableTest.find(pR, 5 - 1, 5 - 1,"+5515HI","+5525HI","+5535HI","+5545HI","+5551RY","+5552RY","+5553RY","+5554HI","+5556HI","+5557HI","+5558HI","+5559HI","+5565HI","+5575HI","+5585HI","+5595HI","+1112OU","+1121OU","+1122OU");
        //
        TableTest.find(pK, 5 - 1, 3 - 1,"+5342OU","+5343OU","+5344OU","+5352OU","+5354OU","+5362OU","+5363OU","+5364OU");
        //
        TableTest.find(Table.addNariKoma(pP), 5 - 1, 3 - 1,"+5342TO","+5343TO","+5352TO","+5354TO","+5362TO","+5363TO","+1112OU","+1121OU","+1122OU");
        TableTest.find(Table.addNariKoma(pN), 5 - 1, 3 - 1,"+5342NK","+5343NK","+5352NK","+5354NK","+5362NK","+5363NK","+1112OU","+1121OU","+1122OU");
        TableTest.find(Table.addNariKoma(pL), 5 - 1, 3 - 1,"+5342NY","+5343NY","+5352NY","+5354NY","+5362NY","+5363NY","+1112OU","+1121OU","+1122OU");
        TableTest.find(Table.addNariKoma(pS), 5 - 1, 3 - 1,"+5342NG","+5343NG","+5352NG","+5354NG","+5362NG","+5363NG","+1112OU","+1121OU","+1122OU");
        TableTest.find(Table.addNariKoma(pB), 5 - 1, 3 - 1,"+5317UM","+5326UM","+5331UM","+5335UM","+5342UM","+5343UM","+5344UM","+5352UM","+5354UM","+5362UM","+5363UM","+5364UM","+5371UM","+5375UM","+5386UM","+5397UM","+1112OU","+1121OU","+1122OU");
        TableTest.find(Table.addNariKoma(pR), 5 - 1, 3 - 1,"+5313RY","+5323RY","+5333RY","+5342RY","+5343RY","+5344RY","+5351RY","+5352RY","+5354RY","+5355RY","+5356RY","+5357RY","+5358RY","+5359RY","+5362RY","+5363RY","+5364RY","+5373RY","+5383RY","+5393RY","+1112OU","+1121OU","+1122OU");
    }

    /** 後手のコマの移動が正しいか確認する */
    @Test
    public void komaGoteTest() {
        //
        TableTest.find(pp, 9 - 1, 6 - 1,"-9697TO","-9989OU","-9988OU","-9998OU");
        TableTest.find(pp, 7 - 1, 6 - 1,"-7677TO","-9989OU","-9988OU","-9998OU");
        TableTest.find(pp, 7 - 1, 7 - 1,"-7778TO","-9989OU","-9988OU","-9998OU");
        TableTest.find(pp, 7 - 1, 8 - 1,"-7879TO","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(Table.addNariKoma(pp), 5 - 1, 7 - 1,"-5747TO","-5748TO","-5756TO","-5758TO","-5767TO","-5768TO","-9989OU","-9988OU","-9998OU");
        TableTest.find(Table.addNariKoma(pn), 5 - 1, 7 - 1,"-5747NK","-5748NK","-5756NK","-5758NK","-5767NK","-5768NK","-9989OU","-9988OU","-9998OU");
        TableTest.find(Table.addNariKoma(pl), 5 - 1, 7 - 1,"-5747NY","-5748NY","-5756NY","-5758NY","-5767NY","-5768NY","-9989OU","-9988OU","-9998OU");
        TableTest.find(Table.addNariKoma(ps), 5 - 1, 7 - 1,"-5747NG","-5748NG","-5756NG","-5758NG","-5767NG","-5768NG","-9989OU","-9988OU","-9998OU");
        TableTest.find(Table.addNariKoma(pb), 5 - 1, 7 - 1,"-5713UM","-5724UM","-5735UM","-5739UM","-5746UM","-5747UM","-5748UM","-5756UM","-5758UM","-5766UM","-5767UM","-5768UM","-5775UM","-5779UM","-5784UM","-5793UM","-9989OU","-9988OU","-9998OU");
        TableTest.find(Table.addNariKoma(pr), 5 - 1, 7 - 1,"-5717RY","-5727RY","-5737RY","-5746RY","-5747RY","-5748RY","-5751RY","-5752RY","-5753RY","-5754RY","-5755RY","-5756RY","-5758RY","-5759RY","-5766RY","-5767RY","-5768RY","-5777RY","-5787RY","-5797RY","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(pp, 5 - 1, 5 - 1,"-5556FU","-9989OU","-9988OU","-9998OU");
        TableTest.find(pp, 5 - 1, 6 - 1,"-5657TO","-9989OU","-9988OU","-9998OU");
        TableTest.find(pp, 5 - 1, 7 - 1,"-5758TO","-9989OU","-9988OU","-9998OU");
        TableTest.find(pp, 5 - 1, 8 - 1,"-5859TO","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(pl, 5 - 1, 7 - 1,"-5758KY","-5758NY","-5759NY","-9989OU","-9988OU","-9998OU");
        TableTest.find(pl, 5 - 1, 6 - 1,"-5657KY","-5657NY","-5658KY","-5658NY","-5659NY","-9989OU","-9988OU","-9998OU");
        TableTest.find(pl, 5 - 1, 5 - 1,"-5556KY","-5557KY","-5557NY","-5558KY","-5558NY","-5559NY","-9989OU","-9988OU","-9998OU");
        TableTest.find(pl, 5 - 1, 0    ,"-5152KY","-5153KY","-5154KY","-5155KY","-5156KY","-5157KY","-5157NY","-5158KY","-5158NY","-5159NY","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(pn, 5 - 1, 7 - 1,"-5749NK","-5769NK","-9989OU","-9988OU","-9998OU");
        TableTest.find(pn, 5 - 1, 6 - 1,"-5648NK","-5668NK","-9989OU","-9988OU","-9998OU");
        TableTest.find(pn, 5 - 1, 5 - 1,"-5547KE","-5547NK","-5567KE","-5567NK","-9989OU","-9988OU","-9998OU");
        TableTest.find(pn, 5 - 1, 4 - 1,"-5446KE","-5466KE","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(ps, 5 - 1, 8 - 1,"-5847GI","-5847NG","-5849GI","-5849NG","-5859GI","-5859NG","-5867GI","-5867NG","-5869GI","-5869NG","-9989OU","-9988OU","-9998OU");
        TableTest.find(ps, 5 - 1, 7 - 1,"-5746GI","-5746NG","-5748GI","-5748NG","-5758GI","-5758NG","-5766GI","-5766NG","-5768GI","-5768NG","-9989OU","-9988OU","-9998OU");
        TableTest.find(ps, 5 - 1, 6 - 1,"-5645GI","-5647GI","-5647NG","-5657GI","-5657NG","-5665GI","-5667GI","-5667NG","-9989OU","-9988OU","-9998OU");
        TableTest.find(ps, 5 - 1, 5 - 1,"-5544GI","-5546GI","-5556GI","-5564GI","-5566GI","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(pg, 5 - 1, 8 - 1,"-5848KI","-5849KI","-5857KI","-5859KI","-5868KI","-5869KI","-9989OU","-9988OU","-9998OU");
        TableTest.find(pg, 5 - 1, 5 - 1,"-5545KI","-5546KI","-5554KI","-5556KI","-5565KI","-5566KI","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(pb, 5 - 1, 8 - 1,"-5814UM","-5825UM","-5836UM","-5847UM","-5849UM","-5867UM","-5869UM","-5876UM","-5885UM","-5894UM","-9989OU","-9988OU","-9998OU");
        TableTest.find(pb, 5 - 1, 7 - 1,"-5713UM","-5724UM","-5735UM","-5739UM","-5746UM","-5748UM","-5766UM","-5768UM","-5775UM","-5779UM","-5784UM","-5793UM","-9989OU","-9988OU","-9998OU");
        TableTest.find(pb, 5 - 1, 6 - 1,"-5612KA","-5623KA","-5629UM","-5634KA","-5638UM","-5645KA","-5647UM","-5665KA","-5667UM","-5674KA","-5678UM","-5683KA","-5689UM","-5692KA","-9989OU","-9988OU","-9998OU");
        // TableTest.find(pb, 5 - 1, 5 - 1,"-5519UM","-5522KA","-5528UM","-5533KA","-5537UM","-5544KA","-5546KA","-5564KA","-5566KA","-5573KA","-5577UM","-5582KA","-5588UM","-5591KA","-9989OU","-9988OU","-9998OU");
        //
        TableTest.find(pr, 5 - 1, 8 - 1,"-5818RY","-5828RY","-5838RY","-5848RY","-5851RY","-5852RY","-5853RY","-5854RY","-5855RY","-5856RY","-5857RY","-5859RY","-5868RY","-5878RY","-5888RY","-5898RY","-9989OU","-9988OU","-9998OU");
        TableTest.find(pr, 5 - 1, 7 - 1,"-5717RY","-5727RY","-5737RY","-5747RY","-5751RY","-5752RY","-5753RY","-5754RY","-5755RY","-5756RY","-5758RY","-5759RY","-5767RY","-5777RY","-5787RY","-5797RY","-9989OU","-9988OU","-9998OU");
        TableTest.find(pr, 5 - 1, 6 - 1,"-5616HI","-5626HI","-5636HI","-5646HI","-5651HI","-5652HI","-5653HI","-5654HI","-5655HI","-5657RY","-5658RY","-5659RY","-5666HI","-5676HI","-5686HI","-5696HI","-9989OU","-9988OU","-9998OU");
        TableTest.find(pr, 5 - 1, 5 - 1,"-5515HI","-5525HI","-5535HI","-5545HI","-5551HI","-5552HI","-5553HI","-5554HI","-5556HI","-5557RY","-5558RY","-5559RY","-5565HI","-5575HI","-5585HI","-5595HI","-9989OU","-9988OU","-9998OU");
    }

    /** 王が８方向に動くことができるか */
    @Test
    public void komaGotePkTest() {
        //
        TableTest.find(pK, 4 - 1, 7 - 1,"+4736OU","+4737OU","+4738OU","+4746OU","+4748OU","+4756OU","+4757OU","+4758OU");
        //
        TableTest.find(pK, 5 - 1, 7 - 1,"+5746OU","+5747OU","+5748OU","+5756OU","+5758OU","+5766OU","+5767OU","+5768OU");
        //
        TableTest.find(pk, 5 - 1, 7 - 1,"-5746OU","-5747OU","-5748OU","-5756OU","-5758OU","-5766OU","-5767OU","-5768OU");
    }


    /**
     *  該当の設定があるか確認する
     * @param koma コマ
     * @param x コマの x
     * @param y コマの y
     * @param teStrings 移動先のリスト
     */
    private static void find(byte koma,int x,int y,String... teStrings) {

        // 初期情報を作成する
        Table now = new Table(null, 0);
        System.out.println(now);
        now.clearForCSAProtocol();// 盤面を全消しする
        if (Table.getKomaOnly(koma) != TableDefine.pK) {
            now.setTegoma(koma, 1, Math.max(0, now.getTegoma(koma, 1) - 1)); // 後手から１枚とって
        }
        now.setKoma(koma, x + y*B_MAX); // 盤面に置く
        // System.out.println(b);
        if (Table.isSideKoma(koma) != 0) {
            now.setSide(1);//後手
            // 先手にコマを寄せる
            now.setTegoma(pP, 0, now.getTegoma(pP,1));
            now.setTegoma(pL, 0, now.getTegoma(pL,1));
            now.setTegoma(pN, 0, now.getTegoma(pN,1));
            now.setTegoma(pS, 0, now.getTegoma(pS,1));
            now.setTegoma(pG, 0, now.getTegoma(pG,1));
            now.setTegoma(pB, 0, now.getTegoma(pB,1));
            now.setTegoma(pR, 0, now.getTegoma(pR,1));
            //
            now.setTegoma(pP, 1, 0);
            now.setTegoma(pL, 1, 0);
            now.setTegoma(pN, 1, 0);
            now.setTegoma(pS, 1, 0);
            now.setTegoma(pG, 1, 0);
            now.setTegoma(pB, 1, 0);
            now.setTegoma(pR, 1, 0);

        }
        now.endForCSAProtocol(); // 王がいなかったら適当に置く
        System.out.println(now); // 準備完了
        //
        //
        List<AbstractTable> child = now.createChild();
        // System.out.println(b);
        for (AbstractTable newTable : child) {
            int te = now.getNewTe(newTable.table);
            boolean flag = false;
            for (String teString : teStrings) {
                int target = Table.changeTeStringToInt(teString);
                if (te == target) {
                    flag = true;
                    break;
                }
            }
            if (!flag) {
                String teString = Table.changeTeIntToString(te);
                Assert.fail("NG key=" + Table.getKomaToString(koma)
                                + " x=" + (x+1) + " y=" + (y+1)
                                + " te=" + teString);
            }
        }
        if (teStrings.length != child.size()) {
            Assert.fail("NG key=" + Table.getKomaToString(koma)
                            + " x=" + (x+1) + " y=" + (y+1)
                            + " size=" + child.size() + " sum=" + teStrings.length);
        }
    }

    /** 初手で何を指せるかの確認 */
    @Test
    public void startTest() {

        for (int i = 0 ; i < 100 ; i++) {
            // 繰り返して問題ないか確認する(パラレル化対策)
            //
            Table table = new Table(null, 0);
            //
            // 先手
            List<AbstractTable> child = table.createChild();
            Assert.assertEquals(30, child.size()); // 30局面
            //
            // 後手
            table = new Table(table,Table.changeTeStringToInt("+7776FU"));
            child = table.createChild();
            Assert.assertEquals(30, child.size());
            //
            table.setSide(0); // 強制的に先手に戻す
            child = table.createChild();
            Assert.assertEquals(36, child.size());
        }
    }

    /** 文字の手から手に変更することのテスト */
    @Test
    public void changeTeStringToIntTest() {
        String moveString;
        int move;
        String result;
        //
        moveString = "+2315FU";
        move = Table.changeTeStringToInt(moveString);
        System.out.printf("0x%08x%n", move);
        result = Table.changeTeIntToString(move);
        Assert.assertEquals(moveString,result);
        //
        moveString = "-2345OU";
        move = Table.changeTeStringToInt(moveString);
        System.out.printf("0x%08x%n", move);
        result = Table.changeTeIntToString(move);
        Assert.assertEquals(moveString,result);
        //
        moveString = "-0067KI";
        move = Table.changeTeStringToInt(moveString);
        System.out.printf("0x%08x%n", move);
        result = Table.changeTeIntToString(move);
        Assert.assertEquals(moveString,result);
    }

    /** 子作りのテスト */
    @Test
    public void createNextListTest() {
        // 初期情報を作成する
        Table table = new Table(null, 0);
        System.out.println(table);
        //
        List<AbstractTable> child;
        child = table.createChild();
        Assert.assertEquals(30, child.size()); // 初期盤面の合法手
        //
        int te = Table.changeTeStringToInt("+7776FU");
        Table next = new Table(table,te);
        System.out.println(next);
        child = next.createChild();
        Assert.assertEquals(30, child.size()); // 初期盤面の合法手
        //
        System.out.println("testCreateNextList end");
    }

    /**
     * 打ち歩詰めテスト
     * @throws IOException IO Exception
     */
    @Test
    public void fuMateTest() throws IOException {
        File dir = new File(".").getAbsoluteFile();
        dir = new File(dir, "src/test/assets/mate");
        File[] files = dir.listFiles();
        Assert.assertNotNull(files);
        for (File file : files) {
            System.out.println("f=" + file.getAbsolutePath());
            List<DatabaseTable> eval = new ArrayList<>();
            try (FileInputStream fr = new FileInputStream(file)) {
                boolean result = runFile(file.getAbsolutePath(), fr, eval, false, 0);
                Assert.assertTrue(result);
            }
            if (eval.isEmpty()) {
                Assert.fail("can not get table");
            }
            //
            Table table = eval.getFirst().table;
            //
            // 普通に詰んでいるかチェック
            List<AbstractTable> child = table.createChild(); // 合法手の取得
            Assert.assertTrue(child.isEmpty());
            //
            // 自分の王の位置を特定する
            long[] memento = table.createUndo();
            AllBitboard all = new AllBitboard(table);
            //
            // 王手かどうかチェック
            Assert.assertTrue(TableTestHelper.checkSelfMate(table, table.getSide(), all));
            //
            // 打ち歩詰めチェック
            Assert.assertTrue(table.checkFuMate(memento, all));
            table.setUndo(memento);
        }
    }

    /**
     * 指せるかのテスト
     * @throws IOException IO Exception
     */
    @Test
    public void mateTest() throws IOException {
        File dir = new File(".").getAbsoluteFile();
        File file = new File(dir, "src/test/assets/mate_engine/test_07_tume.csa");
        Table table = getTableFromFile(file);
        List<AbstractTable> tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("+3113UM"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("-2113KE"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        Assert.assertEquals(1, tables.size());
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("+0021KA"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("-1222OU"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        Assert.assertEquals(1, tables.size());
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("+2132UM"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("-2232OU"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        Assert.assertEquals(2, tables.size());
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("+0031KI"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("-3222OU"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        Assert.assertEquals(1, tables.size());
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("+4142RY"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("-0032FU"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        Assert.assertEquals(7, tables.size());
        //
        tables = table.createChild();
        table = new Table(table, Table.changeTeStringToInt("+4232RY"));
        Assert.assertTrue(tables.contains(new AbstractTable(table)));
        //
        tables = table.createChild();
        Assert.assertEquals(0, tables.size());
    }

    /**
     * 打ち歩詰めテスト
     * @throws IOException IO Exception
     */
    @Test
    public void fuNotMateTest() throws IOException {
        File dir = new File(".").getAbsoluteFile();
        dir = new File(dir, "src/test/assets/mate_not");
        File[] files = dir.listFiles();
        Assert.assertNotNull(files);
        for (File file : files) {
            Table table = getTableFromFile(file);
            List<AbstractTable> childTableList = table.createChild(); // 合法手の取得
            //
            if (file.getName().contains("112不詰み_竜で防ぐ.csa")) {
                Assert.assertEquals(3, childTableList.size());
            }
            Assert.assertFalse(childTableList.isEmpty());
            //
            //
            // 自分の王の位置を特定する
            int side = table.getSide();
            //
            long[] memento = table.createUndo();
            AllBitboard all = new AllBitboard(table);
            //
            // 王手かどうかチェック
            Assert.assertTrue(TableTestHelper.checkSelfMate(table, side, all));
            //
            // 打ち歩詰めでないことチェック
            Assert.assertFalse(table.checkFuMate(memento, all));
            table.setUndo(memento);
        }
    }

    /**
     * テーブルの取得
     * @param file ファイル名
     * @return テーブル
     * @throws IOException ファイル例外
     */
    public Table getTableFromFile(File file) throws IOException {
        List<DatabaseTable> fileTable = new ArrayList<>();
        try (FileInputStream fr = new FileInputStream(file)) {
            boolean result = runFile(file.getAbsolutePath(), fr, fileTable, false, 0);
            Assert.assertTrue(result);
        }
        if (fileTable.isEmpty()) {
            Assert.fail("can not get table");
        }
        System.out.println("f=" + file.getAbsolutePath());
        //
        // 普通に不詰みがチェックできるか？
        return fileTable.getFirst().table;
    }

    /**
     * 反転させて問題ないか？
     */
    @Test
    public void flipTest() {
        Table table = new Table(null, 0);
        Assert.assertEquals(table, table.flippingVertical().flippingVertical());
        Assert.assertEquals(table, table.flippingHorizontal().flippingHorizontal());
        Assert.assertEquals(table, table
                .flippingVertical().flippingHorizontal()
                .flippingVertical().flippingHorizontal());
        //
        table = new Table(table,Table.changeTeStringToInt("+7776FU"));
        Assert.assertEquals(table, table.flippingVertical().flippingVertical());
        Assert.assertEquals(table, table.flippingHorizontal().flippingHorizontal());
        Assert.assertEquals(table, table
                .flippingVertical().flippingHorizontal()
                .flippingVertical().flippingHorizontal());
        //
        table = new Table(table,Table.changeTeStringToInt("-3334FU"));
        Assert.assertEquals(table, table.flippingVertical().flippingVertical());
        Assert.assertEquals(table, table.flippingHorizontal().flippingHorizontal());
        Assert.assertEquals(table, table
                .flippingVertical().flippingHorizontal()
                .flippingVertical().flippingHorizontal());
        //
        table = new Table(table,Table.changeTeStringToInt("+8822KA"));
        Assert.assertEquals(table, table.flippingVertical().flippingVertical());
        Assert.assertEquals(table, table.flippingHorizontal().flippingHorizontal());
        Assert.assertEquals(table, table
                .flippingVertical().flippingHorizontal()
                .flippingVertical().flippingHorizontal());
    }

    /**
     * 手番の設定が反映されるか？
     */
    @Test
    public void turnSetAndGetTest() {
        Table table = new Table(null, 0);
        table.setSide(0);
        Assert.assertEquals(0, table.getSide());

        table.setSide(1);
        Assert.assertEquals(1, table.getSide());
    }

    /**
     * コマの設定が反映されるか？
     */
    @Test
    public void setKomaAndGetKomaTest() {
        Table table = new Table(null, 0);

        byte koma = pP; // 歩
        table.setKoma(koma, 3 + 4*B_MAX);

        Assert.assertEquals(koma, table.getKoma(3 + 4*B_MAX));
    }

    /**
     * クローンが生成できるか？
     */
    @Test
    public void cloneCreatesIndependentCopyTest() {
        Table table = new Table(null, 0);
        table.setKoma(pP, 1 + B_MAX);

        Table cloned = table.clone();

        Assert.assertEquals(table, cloned);
        Assert.assertNotSame(table, cloned);

        // クローン側を変更しても元に影響しない
        cloned.setKoma(pNull, 1 + B_MAX);
        Assert.assertNotEquals(table, cloned);
    }

    /**
     * equals() のテスト
     */
    @Test
    public void equalsTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(null, 0);

        Assert.assertEquals(t1, t2);

        t1.setKoma(pP, 2 + 2*B_MAX);
        Assert.assertNotEquals(t1, t2);

        t2.setKoma(pP, 2 + 2*B_MAX);
        Assert.assertEquals(t1, t2);
    }

    /**
     * sfen の動作確認
     */
    @Test
    public void sfenConstructorBasicTest() {
        String sfen = "sfen lnsgk1snl/1r4gb1/p1ppppppp/9/1p5P1/2P6/PP1PPPP1P/1B5R1/LNSGKGSNL b - 1";
        Table table = new Table(sfen);

        // 先手番
        Assert.assertEquals(0, table.getSide());

        // 王の位置（初期配置）
        Assert.assertEquals(4, table.getSenteOu() % B_MAX);
        Assert.assertEquals(8, table.getSenteOu() / B_MAX);
    }

    /** compareTo のテスト */
    @Test
    public void compareToTest() {
        Table t1 = new Table(null, 0);
        Table t2 = new Table(null, 0);
        Assert.assertEquals(0,t1.compareTo(t2));
        //
        Table t0 = Table.createNullTable();
        Assert.assertNotEquals(0, t0.compareTo(t2));
        Assert.assertNotEquals(0, t2.compareTo(t0));
        Assert.assertTrue(t0.compareTo(t2) < 0);
        Assert.assertTrue(0 < t2.compareTo(t0));
    }

    /**
     * 入玉勝ちチェック
     */
    @Test
    public void isKingWinTest() {
        Table t1 = new Table(null, 0);
        AllBitboard all = new AllBitboard(t1);
        Assert.assertEquals(0, t1.isKingWin(t1.getSide(), all));
        Assert.assertNull(t1.getDeclaration());
    }

    /** 宣言の点数を変えられる局面の行を作る (敵陣に玉と小コマ 10 枚、持ち駒に飛 2 枚と歩)
     * @param side 手番 (0:先手, 1:後手)
     * @param point 点数 (20 以上)
     * @return CSA の局面の行
     */
    public static List<String> declarationPosition(int side, int point) {
        final String me = (side == 0) ? "+" : "-";
        final int fu = point - 20;
        final String golds = "+KI+KI+KI+KI * +GI+GI+GI+GI".replace("+", me);
        final String king = " *  *  *  * +OU *  *  *  * ".replace("+", me);
        final String knights = " *  * +KE *  *  * +KE *  * ".replace("+", me);
        final String empty = " *  *  *  *  *  *  *  *  * ";
        final String other = " *  *  *  *  *  *  *  * " + ((side == 0) ? "-OU" : "+OU");
        final String[] rows = (side == 0)
                ? new String[]{golds, king, knights, empty, other, empty, empty, empty, empty}
                : new String[]{empty, empty, empty, empty, other, empty, knights, king, golds};
        final List<String> lines = new ArrayList<>();
        for (int y = 0; y < rows.length; y++) {
            lines.add("P" + (y + 1) + rows[y]);
        }
        // 先手の持ち駒だけを書く (残りは後手の持ち駒になる)
        lines.add((side == 0)
                ? "P+00HI00HI" + "00FU".repeat(fu)
                : "P+00KA00KA00KE00KE00KY00KY00KY00KY" + "00FU".repeat(18 - fu));
        lines.add(me);
        return lines;
    }

    /** 24 点法: 先手も後手も 24 ～ 30 点は %HIKIWAKE、31 点以上は %KACHI。引き分けは後手の勝ちとして扱う */
    @Test
    public void declarationTest() {
        final int[] points = {23, 24, 30, 31};
        final String[] declarations = {null, "%HIKIWAKE", "%HIKIWAKE", "%KACHI"};
        final int[][] wins = {{0, -1, -1, 1}, {0, 1, 1, 1}};
        for (int side = 0; side <= 1; side++) {
            for (int i = 0; i < points.length; i++) {
                final Table t = Table.createNullTable();
                final List<String> lines = declarationPosition(side, points[i]);
                for (String line : lines.subList(0, lines.size() - 1)) {
                    TableDefine.readCsaPositionLine(t, line);
                }
                t.setSide(side);
                t.endForCSAProtocol();
                final String msg = "side=" + side + " point=" + points[i];
                assertEquals(msg, declarations[i], t.getDeclaration());
                assertEquals(msg, wins[side][i], t.isKingWin(side, new AllBitboard(t)));
                // 探索: 勝ちは元の局面を 1 つだけ、負けは空、宣言できないときは普通の合法手
                final List<AbstractTable> children = t.createChild();
                assertEquals(msg, wins[side][i] == 1, TableDefine.checkWinTeTableList(t, children));
                assertEquals(msg, wins[side][i] == -1, children.isEmpty());
            }
        }
    }

    /** コマ設定のテスト
     */
    @Test
    public void setKomaTest() {
        //
        byte[] keys = {
                pK,
                //
                pP,
                pL,
                pN,
                pS,
                pG,
                pB,
                pR,
                pK,
                //
                Table.addNariKoma(pP),
                Table.addNariKoma(pL),
                Table.addNariKoma(pN),
                Table.addNariKoma(pS),
                Table.addNariKoma(pB),
                Table.addNariKoma(pR),
                //
                pp,
                pl,
                pn,
                ps,
                pg,
                pb,
                pr,
                pk,
                //
                Table.addNariKoma(pp),
                Table.addNariKoma(pl),
                Table.addNariKoma(pn),
                Table.addNariKoma(ps),
                Table.addNariKoma(pb),
                Table.addNariKoma(pr)
        };
        Table table = Table.createNullTable();
        for (byte key : keys) {
            table.setKoma(key, 4 + 5*B_MAX);
            Assert.assertEquals(key, table.getKoma(4 + 5*B_MAX));
        }
        // 手番チェック
        table.setSide(0);
        Assert.assertEquals(0, table.getSide());
        table.setSide(1);
        Assert.assertEquals(1, table.getSide());

    }
    /** コマ設定のテスト
     */
    @Test
    public void getOutTest() {
        //
        for (int side = 0; side <= 1 ; side++) {
            Table table = Table.createNullTable();
            byte koma = (side==0) ? pK : pk;
            table.setKoma(koma,0);
            for (int i = 0; i < 81 - 1 ; i++) {
                int oldX = i % B_MAX;
                int oldY = i / B_MAX;
                int newX = (i+1) % B_MAX;
                int newY = (i+1) / B_MAX;
                //
                // 移動
                table.setSide(side);
                table.moveKoma(koma, oldX, oldY, newX, newY);
                table.setSide(side);
                //
                // 王の位置チェック
                int myOuX = table.getMyOu(side) % B_MAX;
                int myOuY = table.getMyOu(side) / B_MAX;
                Assert.assertEquals(newX, myOuX);
                Assert.assertEquals(newY, myOuY);
            }
        }
    }
    /** ビットボードのテスト
     */
    @Test
    public void bitboardTest() {
        Table table = new Table(null, 0);
        long[] bitBoard = new long[2];
        table.getBitboardWhite(bitBoard);
        Assert.assertEquals(0b111111111010000010111111111L, bitBoard[0]);
        Assert.assertEquals(0, bitBoard[1]);
        //
        table.getBitboardBlack(bitBoard);
        Assert.assertEquals(0b0111111111L << (9*6), bitBoard[0]);
        Assert.assertEquals(0b11111111101000001L, bitBoard[1]);
    }
    /** 手ごまのテスト
     */
    @Test
    public void tegomaTest() {
        Table table = new Table(null, 0);
        for (int i = 0; i <= 2; i++) {
            for (int side = 0; side <= 1; side++) {
                for (byte koma = pP ; koma < pK ; koma++) {
                    table.setTegoma(koma, side, i);
                    int pos = table.getTegoma(koma, side);
                    Assert.assertEquals(
                            "side=" + side + " koma=" + koma + " i=" + i,
                            i, pos);
                }
            }
        }
        for (int i = 0; i <= 18; i++) {
            for (int side = 0; side <= 1; side++) {
                byte koma = pP;
                table.setTegoma(koma, side, i);
                int pos = table.getTegoma(koma, side);
                Assert.assertEquals(
                        "side=" + side + " koma=" + koma + " i=" + i,
                        i, pos);
            }
        }
    }

    /**
     * ハッシュのイコールがちゃんと動くか？
     */
    @Test
    public void hashEqualsTest() {
        Table table = new Table(null, 0);
        List<AbstractTable> tableList1 = table.createChild();
        List<AbstractTable> tableList2 = table.createChild();
        Map<Table,PnDnTable> factory = new HashMap<>();
        for (AbstractTable addTable : tableList1) {
            PnDnTable pnDn = new PnDnTable(addTable.table, 1);
            factory.put(pnDn.table, pnDn);
        }
        for (AbstractTable addTable : tableList2) {
            PnDnTable pnDnTable = factory.get(addTable.table);
            Assert.assertNotNull(pnDnTable);
        }
    }

    /**
     * 打ち込みテスト
     */
    @Test
    public void beatTest() {
        Table table = new Table(null, 0);
        table.setTegoma(pP, 0,1);
        table.setTegoma(pP, 1,1);
        //
        table.setSide(0);
        findTe(table, "+0055FU", false); // ２歩はでない
        //
        table.setSide(1);
        findTe(table, "-0055FU", false); // ２歩はでない
        findTe(table, "-5162OU", true); // 王は移動できる
        //
        table.setKoma(pNull, 4 + 2*B_MAX);
        table.setKoma(pNull, 4 + 6*B_MAX);
        //
        //
        table.setSide(0);
        findTe(table, "+0055FU", true);
        table.setSide(1);
        findTe(table, "-0055FU", true);
        //
        table.setSide(0);
        table.moveKoma(TableDefine.pB,7,7, 2,2); // 王手をする
        findTe(table, "-5162OU", true); // 王は移動できる(王手時)
        findTe(table, "-5152OU", true); // 王は移動できる(王手時)
        findTe(table, "-8242HI", true); // 王は移動できる(王手時)
        findTe(table, "-4142KI", true); // 王は移動できる(王手時)
        findTe(table, "-3142GI", true); // 王は移動できる(王手時)
    }

    /**
     * 手があるか検索する
     * @param table 盤面
     * @param teString 存在する手
     * @param flag true:手がある, false:手がない
     */
    protected void findTe(Table table, String teString, boolean flag) {
        List<AbstractTable> list = table.createChild();
        int te = Table.changeTeStringToInt(teString);
        boolean result = false;
        for (AbstractTable addTable : list) {
            int newTe = table.getNewTe(addTable.table);
            if (te == newTe) {
                result = true;
                break;
            }
        }
        Assert.assertEquals(result, flag);
    }

    @Test
    public void fu18Test() {
        Table table = new Table(null,0);
        table.setTegoma(pP, 0, 18);
        Assert.assertEquals(18, table.getTegoma(pP, 0));
        Assert.assertEquals(0, table.getTegoma(pL, 0));
        Assert.assertEquals(0, table.getTegoma(pN, 0));
        Assert.assertEquals(0, table.getTegoma(pS, 0));
        Assert.assertEquals(0, table.getTegoma(pG, 0));
        Assert.assertEquals(0, table.getTegoma(pR, 0));
        Assert.assertEquals(0, table.getTegoma(pB, 0));
        Assert.assertEquals(0, table.getTegoma(pP, 1));
        Assert.assertEquals(0, table.getTegoma(pL, 1));
        Assert.assertEquals(0, table.getTegoma(pN, 1));
        Assert.assertEquals(0, table.getTegoma(pS, 1));
        Assert.assertEquals(0, table.getTegoma(pG, 1));
        Assert.assertEquals(0, table.getTegoma(pR, 1));
        Assert.assertEquals(0, table.getTegoma(pB, 1));
        //
        table = new Table(null,0);
        table.setTegoma(pP, 1, 18);
        Assert.assertEquals(0, table.getTegoma(pP, 0));
        Assert.assertEquals(0, table.getTegoma(pL, 0));
        Assert.assertEquals(0, table.getTegoma(pN, 0));
        Assert.assertEquals(0, table.getTegoma(pS, 0));
        Assert.assertEquals(0, table.getTegoma(pG, 0));
        Assert.assertEquals(0, table.getTegoma(pR, 0));
        Assert.assertEquals(0, table.getTegoma(pB, 0));
        Assert.assertEquals(18, table.getTegoma(pP, 1));
        Assert.assertEquals(0, table.getTegoma(pL, 1));
        Assert.assertEquals(0, table.getTegoma(pN, 1));
        Assert.assertEquals(0, table.getTegoma(pS, 1));
        Assert.assertEquals(0, table.getTegoma(pG, 1));
        Assert.assertEquals(0, table.getTegoma(pR, 1));
        Assert.assertEquals(0, table.getTegoma(pB, 1));

    }

    @Test
    public void iterateTegomaTest() {
        Table table = new Table(null,0);
        Assert.assertEquals(pK, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pNull, 1));
        //
        table.setTegoma(pR, 0, 1);
        Assert.assertEquals(pR, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pR, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pNull,1));
        //
        table.setTegoma(pR, 0, 1);
        Assert.assertEquals(pR, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pR, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pNull, 1));
        //
        table = new Table(null,0);
        table.setTegoma(pP, 0, 1);
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pNull, 1));
        //
        table.setTegoma(pP, 1, 1);
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 0));
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 1));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 1));
        //
        table = new Table(null,0);
        table.setTegoma(pP, 0, 16);
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pNull, 1));
        //
        table.setTegoma(pP, 1, 8);
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 0));
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 1));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 1));
        //
        table.setTegoma(pN, 0, 2);
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 0));
        Assert.assertEquals(pN, table.iterateTegoma(pP, 0));
        Assert.assertEquals(pK, table.iterateTegoma(pN, 0));
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 1));
        Assert.assertEquals(pK, table.iterateTegoma(pP, 1));
        //
        table.setTegoma(pN, 1, 4);
        Assert.assertEquals(pP, table.iterateTegoma(pNull, 1));
        Assert.assertEquals(pN, table.iterateTegoma(pP, 1));
        Assert.assertEquals(pK, table.iterateTegoma(pN, 1));
        Assert.assertEquals(pP, table.iterateTegoma(pNull,1));
        Assert.assertEquals(pN, table.iterateTegoma(pP, 1));
        Assert.assertEquals(pK, table.iterateTegoma(pN, 1));
        //
        for (int side = 0 ; side < 2 ; side++) {
            int sum = 0;
            for (byte koma = table.iterateTegoma(pNull, side);
                 koma < pK;
                 koma = table.iterateTegoma(koma, side)) {
                sum++;
            }
            Assert.assertEquals(2, sum);
        }
    }

    /** 新しい局面から新しい手を得る */
    @Test
    public void getNewTeTest() {
        int te;
        Table oldTable = new Table(null, 0);
        te = oldTable.getNewTe(oldTable);
        Assert.assertEquals(WIN, te);
        //
        te = Table.changeTeStringToInt("+7776FU");
        System.out.println(Table.changeTeIntToKangiString(te));
        Table newTable = new Table(oldTable, te);
        int newTe = oldTable.getNewTe(newTable);
        System.out.println(Table.changeTeIntToKangiString(newTe));
        Assert.assertEquals(te, newTe);
        //
        oldTable = newTable;
        te = Table.changeTeStringToInt("-3334FU");
        System.out.println(Table.changeTeIntToKangiString(te));
        newTable = new Table(oldTable, te);
        newTe = oldTable.getNewTe(newTable);
        System.out.println(Table.changeTeIntToKangiString(newTe));
        Assert.assertEquals(te, newTe);
        //
        oldTable = newTable;
        te = Table.changeTeStringToInt("+8822UM");
        System.out.println(Table.changeTeIntToKangiString(te));
        newTable = new Table(oldTable, te);
        newTe = oldTable.getNewTe(newTable);
        System.out.println(Table.changeTeIntToKangiString(newTe));
        Assert.assertEquals(te, newTe);
        //
        oldTable = newTable;
        te = Table.changeTeStringToInt("-1322GI");
        System.out.println(Table.changeTeIntToKangiString(te));
        newTable = new Table(oldTable, te);
        newTe = oldTable.getNewTe(newTable);
        System.out.println(Table.changeTeIntToKangiString(newTe));
        Assert.assertEquals(te, newTe);
        //
        oldTable = newTable;
        te = Table.changeTeStringToInt("+0033KA");
        System.out.println(Table.changeTeIntToKangiString(te));
        newTable = new Table(oldTable, te);
        newTe = oldTable.getNewTe(newTable);
        System.out.println(Table.changeTeIntToKangiString(newTe));
        Assert.assertEquals(te, newTe);
    }

    /** 局面に CSA 形式の手を順に指し、最後の手の漢字の表示を返す (合法手かは確かめない)
     * @param moves CSA 形式の手
     * @return 最後の手の表示
     */
    private static String lastKanji(String... moves) {
        Table table = new Table(null, 0);
        String text = "";
        for (String move : moves) {
            final Table next = new Table(table, Table.changeTeStringToInt(move));
            text = next.display(table);
            table = next;
        }
        return text;
    }

    /** 成った手は「桂成」、成っている駒を動かした手は「成桂」と書き分ける */
    @Test
    public void promotedKanjiTest() {
        Assert.assertEquals("成香", Table.getKomaToKanji(Table.addNariKoma(pL)));
        Assert.assertEquals("成桂", Table.getKomaToKanji(Table.addNariKoma(pN)));
        Assert.assertEquals("成銀", Table.getKomaToKanji(Table.addNariKoma(pS)));
        //
        Assert.assertEquals("先手▲７三桂成＿/+8973NK", lastKanji("+8973NK"));
        Assert.assertEquals("先手▲６三成桂＿/+7363NK", lastKanji("+8973NK", "-1314FU", "+7363NK"));
        Assert.assertEquals("先手▲２二角成＿/+8822UM", lastKanji("+8822UM"));
        Assert.assertEquals("先手▲１一馬＿/+2211UM", lastKanji("+8822UM", "-1314FU", "+2211UM"));
        Assert.assertEquals("後手△２七歩成＿/-2327TO", lastKanji("+7776FU", "-2327TO"));
        // 成らない手と打つ手は、今までどおり
        Assert.assertEquals("先手▲７七桂＿/+8977KE", lastKanji("+7776FU", "-1314FU", "+8977KE"));
        Assert.assertEquals("先手▲５五角打/+0055KA", lastKanji("+8822KA", "-1314FU", "+0055KA"));
        // 指す前の局面が分からないときは、駒の名前だけを書く
        Assert.assertEquals("先手▲７三成桂＿", Table.changeTeIntToKangiString(Table.changeTeStringToInt("+8973NK")));
    }

    /** 王手回避で歩が最奥段に入るときは必ず成る */
    @Test
    public void outeFuMustPromoteTest() {
        // 後手玉 8七, 後手歩 9八, 先手桂 9九 (8七の玉に王手), 先手玉 5九, 後手番
        Table table = new Table("sfen 9/9/9/9/9/9/1k7/p8/N3K4 w - 1");
        List<String> moves = table.createChild().stream()
                .map(t -> Table.changeTeIntToString(table.getNewTe(t.table)))
                .toList();
        Assert.assertTrue(moves.contains("-9899TO"));   // 歩成で桂を取る
        Assert.assertFalse(moves.contains("-9899FU"));  // 歩不成は反則
    }

    /** 王手回避で銀が敵陣に入るときは成り・成らずの両方を生成する */
    @Test
    public void outeGinBothPromoteTest() {
        // 後手玉 8七, 後手銀 8八, 先手桂 9九 (8七の玉に王手), 先手玉 5九, 後手番
        Table table = new Table("sfen 9/9/9/9/9/9/1k7/1s7/N3K4 w - 1");
        List<String> moves = table.createChild().stream()
                .map(t -> Table.changeTeIntToString(table.getNewTe(t.table)))
                .toList();
        Assert.assertTrue(moves.contains("-8899GI"));   // 銀不成で桂を取る
        Assert.assertTrue(moves.contains("-8899NG"));   // 銀成で桂を取る
    }

    // ---------------------------------------------------------------- 旧 TableMoveGenerationTest
    /*
     * 合法手生成 (Table.createChild) の回帰テスト。
     * 期待値は perft 値 (香の不成の許可と、打ち歩詰め判定の修正の後に採取し直した)。
     */

    /**
     * perft: depth 手先までの末端局面数と、末端局面ハッシュの合計
     * @return [0]=節点数, [1]=ハッシュ合計
     */
    static long[] perft(Table t, int depth) {
        long[] r = new long[2];
        for (AbstractTable a : t.createChild()) {
            if ((depth <= 1) || a.table.equals(t)) {
                r[0]++;
                r[1] += a.table.hashCode();
            } else {
                long[] s = perft(a.table, depth - 1);
                r[0] += s[0];
                r[1] += s[1];
            }
        }
        return r;
    }

    static Table randomPosition(long seed, int moves) {
        Random rand = new Random(seed);
        Table t = new Table(null, 0);
        for (int i = 0; i < moves; i++) {
            List<AbstractTable> c = t.createChild();
            if (c.size() <= 1) {
                break;
            }
            Table next = c.get(rand.nextInt(c.size())).table;
            if (next.equals(t)) {
                break;
            }
            t = next;
        }
        return t;
    }

    @Test
    public void perftInitTest() {
        Table init = new Table(null, 0);
        assertEquals(30, perft(init, 1)[0]);
        assertEquals(900, perft(init, 2)[0]);
        long[] p = perft(init, 3);
        assertEquals(25440, p[0]);
        assertEquals(-563883179142L, p[1]);
    }

    /** {シード, 節点数, ハッシュ合計}。局面は randomPosition(seed, 10 + seed * 4) */
    private static final long[][] PERFT2 = {
            {1L, 500L, -8973499308L},
            {2L, 839L, -15392732567L},
            {3L, 833L, -23704731195L},
            {4L, 783L, 28406851145L},
            {5L, 884L, -28957580219L},
            {6L, 899L, -43511477956L},
            {7L, 1116L, -67100221406L},
            {8L, 761L, -9557885701L},
            {9L, 868L, -48212000319L},
            {10L, 954L, 135685928375L},
            {11L, 1335L, -52337218722L},
            {12L, 1340L, 11912884270L},
            {13L, 1057L, -31929361742L},
            {14L, 1166L, 15339961797L},
            {15L, 2289L, -61488108532L},
            {16L, 985L, 34951760527L},
            {17L, 2237L, 149823232615L},
            {18L, 841L, -30549587387L},
            {19L, 2377L, 104179239397L},
            {20L, 2060L, 38666029193L},
            {21L, 1801L, -6015791194L},
            {22L, 1900L, -15250657979L},
            {23L, 1284L, 110234022187L},
            {24L, 1414L, -20691381794L},
            {25L, 35L, 3061559429L},
            {26L, 3276L, 82610095845L},
            {27L, 2271L, 9760251891L},
            {28L, 2853L, -1747673333L},
            {29L, 174L, 5322723948L},
            {30L, 2162L, -40853390136L},
            {31L, 1384L, 32191296219L},
            {32L, 129L, -10497561875L},  // 王手を受ける手の取りこぼしを直して 50 → 129 になった
            {33L, 3201L, 20491308073L},
            {34L, 2578L, -41470937986L},
            {35L, 5417L, 164888440461L},
            {36L, 2779L, -48485792171L},
            {37L, 39L, 4968141798L},
            {38L, 2101L, 2436965766L},
            {39L, 104L, 5939863461L},
            {40L, 2016L, -11674301347L},
    };

    @Test
    public void perftRandomTest() {
        for (long[] exp : PERFT2) {
            long seed = exp[0];
            long[] p = perft(randomPosition(seed, (int) (10 + seed * 4)), 2);
            assertEquals("seed=" + seed, exp[1], p[0]);
            assertEquals("seed=" + seed, exp[2], p[1]);
        }
    }

    /** iterate() を繰り返して作った手の列 (前の作り方)。勝ちのときは最後に WIN を入れる */
    private static List<Integer> iterateMoves(Table parent) {
        List<Integer> moves = new ArrayList<>();
        long[] undo = parent.createUndo();
        AllBitboard all = new AllBitboard(parent);
        Table target = parent.clone();
        int te = LOS;
        while (((te = target.iterate(te, undo, all)) != LOS) && (te != WIN)) {
            moves.add(te);
            target.setUndo(undo);
        }
        if (te == WIN) {
            moves.add(WIN);
        }
        return moves;
    }

    /** createChild() (全部の手をまとめて作る) の手の列 */
    private static List<Integer> createChildMoves(Table parent) {
        List<Integer> moves = new ArrayList<>();
        for (AbstractTable c : parent.createChild()) {
            moves.add(c.table.equals(parent) ? WIN : parent.getNewTe(c.table));
        }
        return moves;
    }

    /**
     * 全部の手をまとめて作る createChild() が、iterate() を繰り返したときと同じ手を同じ順番で作ること。
     * 王手の局面を多く通るように、王手を掛ける手を選びやすくしている
     */
    @Test
    public void createChildSameAsIterateTest() {
        int checked = 0;
        int oute = 0;
        for (long seed = 1; seed <= 80; seed++) {
            Random rand = new Random(seed);
            Table t = new Table(null, 0);
            for (int ply = 0; ply < 200; ply++) {
                assertEquals("seed=" + seed + " ply=" + ply + "\n" + t,
                        iterateMoves(t), createChildMoves(t));
                checked++;
                if (new AllBitboard(t).isKingAttacked(t.getSide())) {
                    oute++;
                }
                List<AbstractTable> c = t.createChild();
                if (c.isEmpty() || c.getFirst().table.equals(t)) {
                    break; // 詰み、または勝ち
                }
                Table next = c.get(rand.nextInt(c.size())).table;
                for (int k = 0; k < 4; k++) {
                    Table cand = c.get(rand.nextInt(c.size())).table;
                    if (new AllBitboard(cand).isKingAttacked(cand.getSide())) {
                        next = cand; // 王手を掛ける手を選ぶ
                        break;
                    }
                }
                t = next;
            }
        }
        assertTrue("局面数=" + checked, 5000 < checked);
        assertTrue("王手の局面数=" + oute, 500 < oute);
    }

    /**
     * 王手を掛けられて玉が逃げられる局面で、玉が逃げた先より前のマスへの「王手を防ぐ手」も作ること。
     * (iterate() は玉が逃げた先のマスを覚えたままにして、この手を取りこぼしていた)
     */
    @Test
    public void outeBlockAfterKingMovesTest() {
        Table t = randomPosition(32, 10 + 32 * 4);
        assertTrue(new AllBitboard(t).isKingAttacked(t.getSide()));
        assertEquals(createChildMoves(t), iterateMoves(t));
        assertEquals(129, perft(t, 2)[0]);
    }

    /** 生成された子局面で、指した側の玉に王手が掛かっていないこと (全利き計算で確認) */
    @Test
    public void noSelfCheckTest() {
        for (long seed = 1; seed <= 200; seed++) {
            Table t = randomPosition(seed, (int) (seed % 150));
            int side = t.getSide();
            for (AbstractTable c : t.createChild()) {
                if (c.table.equals(t)) {
                    continue; // 勝ち宣言
                }
                assertFalse("seed=" + seed + "\n" + c.table,
                        TableTestHelper.checkSelfMate(c.table, side, new AllBitboard(c.table)));
            }
        }
    }

    /**
     * isDiscoveredCheck() が全利き計算 (checkSelfMate) と一致すること。
     * 王手の掛かっていない局面から、玉以外の自コマを1枚取り除いて比較する。
     */
    @Test
    public void discoveredCheckEquivalenceTest() {
        int compared = 0;
        int discovered = 0;
        for (long seed = 1; seed <= 300; seed++) {
            Table t = randomPosition(seed, (int) (seed % 160));
            for (int side = 0; side <= 1; side++) {
                if (TableTestHelper.checkSelfMate(t, side, new AllBitboard(t))) {
                    continue; // 前提: 王手が掛かっていない
                }
                for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
                    byte koma = t.getKoma(pos);
                    if ((koma == TableDefine.pNull) || (Table.isSideKoma(koma) != side)
                            || (Table.getKomaOnly(koma) == TableDefine.pK)) {
                        continue;
                    }
                    Table work = t.clone();
                    work.setKoma(TableDefine.pNull, pos);
                    boolean expected = TableTestHelper.checkSelfMate(work, side, new AllBitboard(work));
                    boolean actual = work.isDiscoveredCheck(
                            side, pos % TableDefine.B_MAX, pos / TableDefine.B_MAX);
                    assertEquals("seed=" + seed + " side=" + side + " pos=" + pos + "\n" + t,
                            expected, actual);
                    compared++;
                    if (expected) {
                        discovered++;
                    }
                }
            }
        }
        // 比較が十分に行われ、空き王手のケースも含まれていること
        assertFalse(compared < 1000);
        assertFalse("空き王手のケースが含まれていない", discovered < 10);
    }

    /** 打ち歩詰めになる歩打ちは生成しない */
    @Test
    public void noFuMateDropTest() {
        // 後手玉 1一, 後手桂 2一, 後手香 2二 (玉の逃げ道なし), 先手香 1三 (1二に利く), 先手玉 5九, 先手の持ち駒 歩
        Table t = new Table("sfen 7nk/7l1/8L/9/9/9/9/9/4K4 b P 1");
        for (AbstractTable c : t.createChild()) {
            String te = Table.changeTeIntToString(t.getNewTe(c.table));
            assertNotEquals("打ち歩詰め " + te, "+0012FU", te);
        }
        // 玉の頭に打っても詰みでなければ打てる (香を外して 1二 の歩を玉で取れるようにする)
        Table t2 = new Table("sfen 7nk/7l1/9/9/9/9/9/9/4K4 b P 1");
        boolean found = false;
        for (AbstractTable c : t2.createChild()) {
            found |= "+0012FU".equals(Table.changeTeIntToString(t2.getNewTe(c.table)));
        }
        assertTrue("打ち歩詰めでない歩打ちが生成されない", found);
    }

    /** 合法手が複数ある場合に、指す前と同じ局面 (勝ち宣言) が混ざらない */
    @Test
    public void noSameTableChildTest() {
        for (long seed = 1; seed <= 300; seed++) {
            Table t = randomPosition(seed, (int) (seed % 150));
            List<AbstractTable> children = t.createChild();
            if (children.size() <= 1) {
                continue;
            }
            for (AbstractTable c : children) {
                assertNotEquals("seed=" + seed + "\n" + t, c.table, t);
            }
        }
    }

    // ---------------------------------------------------------------- 旧 FuMateUndoTest
    /*
     * 打ち歩詰め判定 (Table.checkFuMate) で、応手が自殺手だったときの局面の戻し方の確認。
     * <p>
     * 局面 (先手番、先手の持ち駒は歩):
     * 後手玉 5一、後手金 4一 (1一の先手飛車にピンされている)・6一、先手金 4三・6三。
     * 先手が 5二に歩を打つと、6一の金で取れるので打ち歩詰めではない (合法手)。
     * </p>
     */
    /** テストの局面 */
    static final String SFEN = "sfen 3gkg2R/9/3G1G3/9/9/9/9/9/4K4 b P 1";

    /** 歩を打つマス (5二): x は 9筋が 8、1筋が 0 */
    static final int DROP_X = 4;
    /** 歩を打つマス (5二) の y */
    static final int DROP_Y = 1;

    /** 5二に歩を打った子局面を作る
     * @return 歩を打った後の局面テーブル
     */
    static Table dropPawn() {
        Table t = new Table(SFEN);
        t.moveKoma(TableDefine.pP, TableDefine.BEAT, TableDefine.BEAT, DROP_X, DROP_Y);
        return t;
    }

    /** createChild に 5二歩打ちが含まれる (打ち歩詰めではないので合法手) */
    @Test
    public void dropIsLegalTest() {
        Table before = new Table(SFEN);
        Table expected = dropPawn();
        boolean found = false;
        for (AbstractTable child : before.createChild()) {
            if (child.table.equals(expected)) {
                found = true;
                break;
            }
        }
        assertTrue("5二歩打ちが合法手に含まれていない (打ち歩詰めと誤判定)", found);
    }

    /** 歩を打った後の局面の undo を渡せば、打ち歩詰めではないと判定される (正しい使い方) */
    @Test
    public void checkFuMateWithAfterUndoTest() {
        Table after = dropPawn();
        long[] undo = after.createUndo();
        assertFalse(after.checkFuMate(undo, new AllBitboard(after)));
    }

    // ---------------------------------------------------------------- 旧 TableDefineTest (手の変換)

    /** 入力を -3333FU,T12 としたとき、12秒になる */
    @Test
    public void changeTeStringToTimeTest() {
        Assert.assertEquals(
                12, Table.changeTeStringToTime("-3333FU,T12"));
    }

    /** 手の変更が正しく行えたか？ */
    @Test
    public void changeTeTest() {
        int te = Table.changeTeToInt(TableDefine.pP, 1, 2, 3, 4);
        Assert.assertEquals(TableDefine.pP,Table.changeTeToKoma(te));
        Assert.assertEquals(1,Table.changeTeToOldX(te));
        Assert.assertEquals(2,Table.changeTeToOldY(te));
        Assert.assertEquals(3,Table.changeTeToNewX(te));
        Assert.assertEquals(4,Table.changeTeToNewY(te));
    }

    /** 高速化の前に記録した regressionTest() の値 */
    private static final String GOLDEN_TABLE =
            "4c4a7922a31a222ab24d9bf48fcf6c0387b09809546e1cdf22c39fe3b5c77825";

    /**
     * 高速化の前後で、合法手の生成・ハッシュ・比較・反転の結果が変わらないことを確かめる
     * (乱数の種を固定した対局の局面で、高速化の前の実装で記録した値と比べる)
     */
    @Test
    public void regressionTest() {
        final List<Table> tables = RegressionHelper.randomTables(40, 120);
        final String actual = RegressionHelper.digest(out -> {
            out.writeInt(tables.size());
            Table prev = tables.getFirst();
            for (Table t : tables) {
                out.writeInt(t.hashCode());
                out.writeInt(Integer.signum(t.compareTo(prev)));
                out.writeBoolean(t.equals(prev));
                out.writeBoolean(t.equalsTableOnly(prev));
                final List<AbstractTable> children = t.createChild();
                out.writeInt(children.size());
                for (AbstractTable c : children) {
                    RegressionHelper.writeLongs(out, c.table.createUndo());
                    out.writeInt(c.table.hashCode());
                    out.writeInt(t.getNewTe(c.table));
                }
                RegressionHelper.writeLongs(out, t.flippingHorizontal().createUndo());
                RegressionHelper.writeLongs(out, t.flippingVertical().createUndo());
                out.writeInt(t.flippingHorizontal().hashCode());
                prev = t;
            }
        });
        assertEquals(GOLDEN_TABLE, actual);
    }
}
