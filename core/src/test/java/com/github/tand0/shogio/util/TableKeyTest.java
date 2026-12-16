package com.github.tand0.shogio.util;


import org.junit.Assert;

import org.junit.Test;
/**
 * key値に対する評価
 */
public class TableKeyTest {

	/** コンストラクタ */
	public TableKeyTest() {
	}
	/** encode test
	 * 
	 */
	@Test
    public void pointTest() {
		Table only = new Table(null, 0); // デフォルト設定
		String q = (new TableKey(only)).toString(); // 16進出力
		Assert.assertEquals(64, q.length());
		//
		TableKey key = TableTestHelper.fromHex(q); // もじから復元
		Assert.assertEquals(q,key.toString()); // 動作確認
		//
	}
	
	
	/**
     * 単純にキーから盤面読みだしてあっているかを確認する
     */
    @Test
    public void firstTest() {
        System.out.println("test start!");
        Table oldTable = new Table(null, 0);
        TableKey key1 = new TableKey(oldTable);
        Table newTable = key1.createTable();
        TableKey key2 = new TableKey(newTable);
        //
        System.out.println(oldTable);
        System.out.println(newTable.toString());
        System.out.println(key1);
        System.out.println(key2);
        System.out.println("test old!");
        System.out.println(oldTable);
        System.out.println("test new!");
        System.out.println(newTable);
        //
        Assert.assertEquals(oldTable, newTable);
        Assert.assertEquals(key1, key2);
    }

	/** 持ちコマのテスト */
	@Test
    public void mochiKomaTest() {
		//
		for (int side = 0; side < 2 ; side++) {
	        Table only = new Table(null, 0);
	        TableKey key = new TableKey(only);
	        mochiGomaNext(key);
            for (int j = 0; j < TableDefine.B_MAX; j++) {
                for (int i = 0; i < TableDefine.B_MAX; i++) {
	                byte komaOnly = Table.getKomaOnly(only.getKoma(i + j*TableDefine.B_MAX));
	                if ((komaOnly == TableDefine.pK) || (komaOnly == TableDefine.pNull)) {
	                    continue;
	                }
	                only.setKoma(TableDefine.pNull, i + j*TableDefine.B_MAX);
	                only.setTegoma(komaOnly,  side, only.getTegoma(komaOnly, side) + 1);
	                //
	                key = new TableKey(only);
	                mochiGomaNext(key);
	                //
	            }
	        }
		}
	}
	
	/**
	 * 持ちコマの処理が TableKey で正常に動くのかを確認する
	 * @param key key value
	 */
	public void mochiGomaNext(TableKey key) {
		// 打ったあとにキー値を使って同じか確認する
		String keyString = key.toString(); // キーを文字にする
		TableKey tableKey = TableTestHelper.fromHex(keyString); // 文字からキーを作る
        // 同じキーのはずだから、同じキーになるはずだ
        Assert.assertEquals(keyString,tableKey.toString());
        //
        Table tableOnly = tableKey.createTable(); // キーから盤面を作る
        TableKey tableKey2 = new TableKey(tableOnly); // onlyからキーを作る
		Assert.assertEquals(tableKey.toString(),tableKey2.toString());		
	}

	/** 64文字の16進文字列を作るヘルパー */
	private String makeHex64(String base) {
		return base.repeat(64 / base.length());
	}

	/**
	 * toString() の 16 進文字列から元の主キーに戻せるか？
	 */
	@Test
	public void testConstructorFromString() {
		String hex = makeHex64(
						"8a67cc43e4556840" +
						"0000019af7863fef" +
						"1f29511010720ae0" +
						"a04e7c19a0dc5f8e");
		TableKey key = TableTestHelper.fromHex(hex);
		//
		Assert.assertEquals(4, key.getKey().length);
		Assert.assertEquals(hex, key.toString());
	}

	/** キーが正しく取れるか？
	 */
	@Test
	public void testConstructorFromLongArray() {
		long[] arr = {0x8a67cc43e64a7000L,
				0x00001d9af60f8e78L,
				0x24786ca00fd2aa40L,
				0xe3fa73e0cd783146L};
		TableKey key = new TableKey(arr);

		Assert.assertArrayEquals(arr, key.getKey());
	}

	/**
	 * キーが文字として処理されるか？
	 */
	@Test
	public void testToString() {
		long[] arr = {
				0x8a67ca03e6e56000L,
				0x0000119af0dc73ceL,
				0xf89009450003ea2aL,
				0xe139e0cd787f87c5L};
		TableKey key = new TableKey(arr);

		String s = key.toString();
		Assert.assertEquals(
				"8a67ca03e6e560000000119af0dc73cef89009450003ea2ae139e0cd787f87c5",
				s);
	}

	/** キー値が同一のとき、同一として処理されるか？
	 */
	@Test
	public void testEqualsAndHashCode() {
		long[] arr1 = {0x8a67cc43e64a7000L,
				0x00001d9af60f8e78L,
				0x24786ca00fd2aa40L,
				0xe3fa73e0cd783146L};
		long[] arr2 = {0x8a67cc43e64a7000L,
				0x00001d9af60f8e78L,
				0x24786ca00fd2aa40L,
				0xe3fa73e0cd783146L};
		long[] arr3 = {
				0x8a67ca03e6e56000L,
				0x0000119af0dc73ceL,
				0xf89009450003ea2aL,
				0xe139e0cd787f87c5L};

		TableKey k1 = new TableKey(arr1);
		TableKey k2 = new TableKey(arr2);
		TableKey k3 = new TableKey(arr3);

		Assert.assertEquals(k1, k2);
		Assert.assertEquals(k1.hashCode(), k2.hashCode());
		Assert.assertNotEquals(k1, k3);
	}

	/**
	 * キー値の compareTo() が正しく処理されるか？
	 */
	@Test
	public void testCompareTo() {
		TableKey k1 = new TableKey(new long[]{1, 2, 3, 4});
		TableKey k2 = new TableKey(new long[]{1, 2, 3, 5});
		TableKey k3 = new TableKey(new long[]{1, 2, 3, 4});

		Assert.assertTrue(k1.compareTo(k2) < 0);
		Assert.assertTrue(k2.compareTo(k1) > 0);
		Assert.assertEquals(0, k1.compareTo(k3));
	}

	/** bit 設定がうまくできるか？ */
	@Test
	public void testSetBitAndGetBit() {
		TableKey key = new TableKey(new long[4]);

		key.setBit(0); // 最初のビットを立てる
		Assert.assertEquals(1, key.getBit(0));

		key.setBit(63); // 64bit目
		Assert.assertEquals(1, key.getBit(63));
	}

	/** 手番の確認 */
	@Test
	public void testGetSetTeban() {
		Table table = new Table(null, 0);
		TableKey key = new TableKey(table);
		//
		// 先手が得られる
		Assert.assertEquals(0, key.getSide());
		//
		int csa = Table.changeTeStringToInt("+2726FU");
		table = new Table(table, csa); // 1手進める
		key = new TableKey(table);
		// 後手が得られる
		Assert.assertEquals(1, key.getSide());
	}

	/** 乱数の種を固定した対局で局面を集める (成った駒・持ち駒・後手番の局面も入る)
	 * @return 局面のリスト
	 */
	private static java.util.List<Table> randomTables() {
		java.util.List<Table> list = new java.util.ArrayList<>();
		for (int seed = 1; seed <= 150; seed++) {
			java.util.Random r = new java.util.Random(seed);
			Table t = new Table(null, 0);
			list.add(t);
			for (int ply = 0; ply < 160; ply++) {
				java.util.List<AbstractTable> ch = t.createChild();
				if (ch.isEmpty() || ch.getFirst().table.equals(t)) {
					break; // 詰み、または勝ち (玉を取れる・入玉宣言)
				}
				// 駒を取る手を選びやすくして、持ち駒の多い局面も作る
				Table next = ch.get(r.nextInt(ch.size())).table;
				for (int k = 0; k < 3; k++) {
					Table c = ch.get(r.nextInt(ch.size())).table;
					if (tegomaSum(c) > tegomaSum(t)) {
						next = c;
						break;
					}
				}
				t = next;
				list.add(t);
			}
		}
		return list;
	}

	/** 持ち駒の合計
	 * @param t 局面
	 * @return 両者の持ち駒の合計枚数
	 */
	private static int tegomaSum(Table t) {
		int sum = 0;
		for (byte k = TableDefine.pP; k <= TableDefine.pR; k++) {
			sum += t.getTegoma(k, 0) + t.getTegoma(k, 1);
		}
		return sum;
	}

	/** 局面の key 全部の SHA-256 (16 進数)
	 * @param tables 局面のリスト
	 * @return SHA-256
	 */
	private static String digest(java.util.List<Table> tables) throws Exception {
		java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
		for (Table t : tables) {
			md.update((new TableKey(t).toString() + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
		}
		return java.util.HexFormat.of().formatHex(md.digest());
	}

	/**
	 * 高速化の前後で key が変わらないことを確かめる (高速化の前の実装で記録した値)。
	 * key は DB の主キーなので、変わると作った DB が使えなくなる
	 */
	@Test
	public void testKeyRegression() throws Exception {
		java.util.List<Table> tables = randomTables();
		Assert.assertEquals(GOLDEN_COUNT, tables.size());
		Assert.assertEquals(GOLDEN_DIGEST, digest(tables));
	}

	/** 代表的な局面の key (高速化の前の実装で記録した値) */
	@Test
	public void testKeyGolden() {
		for (String[] g : GOLDEN_KEYS) {
			Table t = new Table(g[0]);
			Assert.assertEquals(g[0], g[1], new TableKey(t).toString());
		}
	}

	/** key から作った局面の key は元と同じ。局面の手番・盤・持ち駒も元と同じ */
	@Test
	public void testRoundTrip() {
		for (Table t : randomTables()) {
			TableKey key = new TableKey(t);
			Table back = key.createTable();
			Assert.assertEquals(key, new TableKey(back));
			Assert.assertEquals(t.getSide(), back.getSide());
			Assert.assertEquals(t.getSide(), key.getSide());
			for (int pos = 0; pos < TableDefine.B_MAX * TableDefine.B_MAX; pos++) {
				Assert.assertEquals("pos=" + pos, t.getKoma(pos), back.getKoma(pos));
			}
			for (int side = 0; side < 2; side++) {
				for (byte k = TableDefine.pP; k <= TableDefine.pR; k++) {
					Assert.assertEquals(t.getTegoma(k, side), back.getTegoma(k, side));
				}
			}
		}
	}

	/** 駒の数が多すぎる局面は例外になる */
	@Test(expected = UnsupportedOperationException.class)
	public void testTooManyPieces() {
		// 歩が 19 枚 (盤に 18 枚 + 先手の持ち駒 1 枚)
		new TableKey(new Table("sfen 4k4/9/ppppppppp/9/9/9/PPPPPPPPP/9/4K4 b P 1"));
	}

	/** testKeyRegression() の局面数 */
	private static final int GOLDEN_COUNT = 23574;

	/** testKeyRegression() の SHA-256 */
	private static final String GOLDEN_DIGEST =
			"e9be0fcc7e0544b62e696c9f5a53db4cdfeab978f4b45cea1dd3f4d73090d240";

	/** 代表的な局面と key */
	private static final String[][] GOLDEN_KEYS = {
			{"sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1", "30b9ff00666560000000019bdef76e3f07caaaa800000055554f81fb37bdeedc"},
			{"sfen lnsgkgsnl/1r5b1/ppppppppp/9/9/2P6/PP1PPPPPP/1B5R1/LNSGKGSNL w - 2", "b0b9ff00666560000000019bdef76e3f07caaaa80000022aa94f81fb37bdeedc"},
			{"sfen 8k/9/9/9/9/9/9/9/K8 b RBGSNLPrbgsnlp2g2s2n2l16p 1", "3340ffffbbbab800000000000000000000000000012eef7c000124b6edbbbbdf"},
			{"sfen 4k4/9/9/9/9/9/9/9/4K4 w 2R2B4G4S4N4L18P 1", "b0b8000000000000000000000000000000000000000000924b6ddb6eeeef7bff"},
			{"sfen l6nl/5+P1gk/2np1S3/p1p4Pp/3P2Sp1/1PPb2P1P/P5GS1/R8/LN4bKL w RGgsn5p 1", "aed6dc0fe68e4c000000019a06790072d2824b8848fe8ef0200fb3f0dcef02ee"},
			{"sfen +l+n+s1k1+s+n+l/1+r5+b1/+p+p+p+p+p+p+p+p+p/9/9/9/+P+P+P+P+P+P+P+P+P/1+B5+R1/+L+N+S1K1+S+N+L b 4G 1", "30b9ff00666507ffffffff9bc76e3f07caaaa800000055554f81fb378edceeee"},
	};
}
