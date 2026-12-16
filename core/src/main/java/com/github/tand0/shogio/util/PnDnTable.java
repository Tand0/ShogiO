package com.github.tand0.shogio.util;

import java.util.List;
import java.util.Locale;

/** PnDn 値を保持する */
public class PnDnTable extends AbstractTable {
	/** 証明数・反証数の 1 つ目 (or = 0 のときの証明数。配列をやめて、添字の計算と範囲の確認を省く) */
	private int pnDn0;

	/** 証明数・反証数の 2 つ目 (or = 1 のときの証明数) */
	private int pnDn1;

	/** 拡張フラグ */
	public boolean expandFlag = false;

	/** 子局面のキャッシュ (探索エンジンの高速化用) */
	private PnDnTable[] childCache = null;

	/** childCache を作った時の or 値 */
	private int childCacheOr = -1;

	/**
	 * 子局面のキャッシュを取得する
	 * @param or 0: OR ノード、 1: AND ノード
	 * @return キャッシュ。無い場合(または or が異なる場合)は null
	 */
	public PnDnTable[] getChildCache(int or) {
		return (childCacheOr == or) ? childCache : null;
	}

	/**
	 * 子局面のキャッシュを設定する
	 * @param or 0: OR ノード、 1: AND ノード
	 * @param childCache 子局面のキャッシュ
	 */
	public void setChildCache(int or, PnDnTable[] childCache) {
		this.childCacheOr = or;
		this.childCache = childCache;
	}

	/**
	 * コンストラクタ
	 * @param addTable 局面テーブル
	 * @param wait Pn と Dn の初期値 (重みづけ)
	 */
	public PnDnTable(Table addTable, int wait) {
		super(addTable);
		this.pnDn0 = wait; // 重みづけ
		this.pnDn1 = wait; // 重みづけ
	}

	/** Pn の取得。
	 * Pn値が 0 のとき、or条件:詰み, and条件:不詰み。
	 * Pn値が Integer.MAX_VALUE のとき、or条件:不詰み, and条件:詰み。
	 * @param or 0: OR ノード、 1: AND ノード
	 * @return Pn
	 */
	public int getPn(int or) {
		return (or == 0) ? pnDn0 : pnDn1;
	}

	/**
	 * Dn の取得。
	 * Dn値が 0 のとき、or条件:不詰み, and条件:詰み。
	 * Dn値が Integer.MAX_VALUE のとき、or条件:詰み, and条件:不詰み。
	 * @param or 0: OR ノード、 1: AND ノード
	 * @return Dn
	 */
	public int getDn(int or) {
		return (or == 0) ? pnDn1 : pnDn0;
	}

	/**
	 * Pn の設定。
	 * Pn値が 0 のとき、or条件:詰み, and条件:不詰み。
	 * Pn値が Integer.MAX_VALUE のとき、or条件:不詰み, and条件:詰み。
	 * @param or 0: OR ノード、 1: AND ノード
	 * @param pn Pn
	 */
	public void setPn(int or, int pn) {
		if (or == 0) {
			pnDn0 = pn;
		} else {
			pnDn1 = pn;
		}
	}

	/**
	 * Dn の設定。
	 * Dn値が 0 のとき、or条件:不詰み, and条件:詰み。
	 * Dn値が Integer.MAX_VALUE のとき、or条件:詰み, and条件:不詰み。
	 * @param or 0: OR ノード、 1: AND ノード
	 * @param dn Dn
	 */
	public void setDn(int or, int dn) {
		if (or == 0) {
			pnDn1 = dn;
		} else {
			pnDn0 = dn;
		}
	}

	/**
	 * 枝が展開されていない場合 True
	 * @return True: 展開されていない, False: 展開されている
	 */
	public boolean isNotExpand() {
		return !expandFlag;
		//return pnDnTableList != null;
	}

	/**
	 * 開いたことを示す
	 */
	public void setExpand() {
		expandFlag = true;
	}

	/**
	 * 最小の Pn を設定する
	 * @param pnDnTableList 子局面のリスト
	 * @param or 0: OR ノード、 1: AND ノード
	 */
	public void setPnMin(List<PnDnTable> pnDnTableList, int or) {
		int minValue = Integer.MAX_VALUE;
		for (PnDnTable x : pnDnTableList) {
			int value = x.getPn(or);
			if (value < minValue) {
				minValue = value;
				if (minValue == 0) {
					break;
				}
			}
		}
		this.setPn(or, minValue);
	}

	/**
	 * Dn の合計を設定する (Integer.MAX_VALUE を含む場合は Integer.MAX_VALUE)
	 * @param pnDnTableList 子局面のリスト
	 * @param or 0: OR ノード、 1: AND ノード
	 */
	public void setDnSum(List<PnDnTable> pnDnTableList, int or) {
		int sum = 0;
		for (PnDnTable x : pnDnTableList) {
			int dn = x.getDn(or);
			if (dn == Integer.MAX_VALUE) {
				sum = Integer.MAX_VALUE;
				break;
			}
			sum += dn;
		}
		this.setDn(or, sum);
	}

	/** 同じ局面か？
	 * @param x 比較対象 (AbstractTable または Table)
	 * @return true:同じ、 false:同じでない
	 */
	@Override
	public boolean equals(Object x) {
        return switch (x) {
            case AbstractTable addTable -> table.equals(addTable.table);
            case Table ignored -> table.equals(x);
            case null, default -> false;
        };
    }

	/**
	 * テーブルの表示 (Pn 値と Dn 値を付ける)
	 * @param oldTable 移動前の局面テーブル
	 * @return 表示用の手
	 */
	@Override
	public String display(Table oldTable) {
		return super.display(oldTable) +
				String.format(Locale.getDefault(),
						" pn[0]:%d dn[1]:%d", pnDn0, pnDn1);
	}
}