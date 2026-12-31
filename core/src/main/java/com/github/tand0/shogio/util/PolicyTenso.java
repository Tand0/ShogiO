package com.github.tand0.shogio.util;

import java.util.List;

/** 勝率と一緒に、Policy (指し手の確率分布) も求められる推論のインタフェース */
public interface PolicyTenso extends TensoInterface {

    /** 1 回にまとめて展開する局面の数の標準値 */
    int DEFAULT_LEAVES = 8;

    /** 1 局面の推論の結果
     * @param value 先手勝率 (取得できない場合は null)
     * @param policy MoveLabel の番号ごとの、確率にする前の値 (Policy を頼んでいない場合や、取得できない場合は null)
     */
    record Out(Float value, float[] policy) {
    }

    /** Policy を求められるモデルか
     * @return true: 求められる
     */
    boolean hasPolicy();

    /** Policy を先に求めて、勝率を推論する手を減らした方が速いか。
     * 端末は 1 局面ごとの推論が遅いので、減らした方が速い。
     * PC の GPU は 1 回ごとの待ち時間が長いので、2 回に分けずに、全部の手を 1 回で推論した方が速い
     * @return true: 先に Policy を求める。false: Policy と、全部の手の勝率を 1 回で求める
     */
    default boolean isPolicyFirst() {
        return false;
    }

    /** Policy を頼んだ局面の勝率も、一緒に求まるか (一緒に求まるなら、その局面の勝率を別に頼まなくてよい)
     * @return true: 一緒に求まる
     */
    default boolean isValueWithPolicy() {
        return true;
    }

    /** 勝率と Policy をまとめて求めるときに、1 回に頼むと速い局面の数。
     * 探索は、この数の局面を選んでから推論を頼む
     * @return 局面の数
     */
    default int leaves() {
        return DEFAULT_LEAVES;
    }

    /** まとめて推論する
     * @param policyTables Policy を求める局面 (勝率も一緒に求まることがある)
     * @param tables 勝率だけを求める局面
     * @return policyTables、tables の順に並べた結果
     */
    List<Out> runPolicyBatch(List<Table> policyTables, List<Table> tables);
}
