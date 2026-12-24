"""検証用の局面を「駒を取り合っている・いない」に分ける (numpy だけで計算する)。

レコードの入力 (N, 9, 9, 44) は手番側にそろえてあり、添字は [局面, x, y, チャネル]。自分の駒は y が減る向きに進む。
駒の種類ごとの利きから、一番価値の低い駒で取る 1 回の交換の得を近似で求める (取り返しの続きは読まない):
  得 = 取る駒の価値 - (取り返される場合は、取る側の一番安い駒の価値)
この得が CONTESTED_GAIN 以上の取りが、手番側か相手側のどちらかにあれば「取り合い」とする
(歩だけの当たりは含めない)。
"""
import numpy as np

# 駒の価値 (Material.java と同じ)。並びは InputGen のチャネルの順
# 歩 香 桂 銀 金 角 飛 王 と 成香 成桂 成銀 馬 竜
VALUE = np.array([1, 4, 4, 6, 7, 9, 11, 0, 7, 7, 7, 7, 12, 14], dtype=np.int16)

# 取り合いとみなす得 (香・桂 1 枚以上)
CONTESTED_GAIN = 3

_GOLD = [(-1, -1), (0, -1), (1, -1), (-1, 0), (1, 0), (0, 1)]
_DIAG = [(-1, -1), (1, -1), (-1, 1), (1, 1)]
_CROSS = [(0, -1), (0, 1), (-1, 0), (1, 0)]
# 1 マスだけ動く利き
_STEP = {0: [(0, -1)], 2: [(-1, -2), (1, -2)], 3: [(0, -1)] + _DIAG, 4: _GOLD, 7: _DIAG + _CROSS,
         8: _GOLD, 9: _GOLD, 10: _GOLD, 11: _GOLD, 12: _CROSS, 13: _DIAG}
# 遠くまで動く利き
_SLIDE = {1: [(0, -1)], 5: _DIAG, 6: _CROSS, 12: _DIAG, 13: _CROSS}


def _shift(a, dx, dy):
    """(N, 9, 9) を (dx, dy) だけずらす (盤の外に出た分は消す)。"""
    out = np.zeros_like(a)
    sx, tx = slice(max(0, -dx), 9 - max(0, dx)), slice(max(0, dx), 9 - max(0, -dx))
    sy, ty = slice(max(0, -dy), 9 - max(0, dy)), slice(max(0, dy), 9 - max(0, -dy))
    out[:, tx, ty] = a[:, sx, sy]
    return out


def attacks(pieces, empty, sign):
    """利きの数と、利かせている駒のうち一番安い駒の価値を求める。

    Args:
        pieces: 片方の駒 (N, 9, 9, 14) の bool。
        empty: 駒の無いマス (N, 9, 9) の bool (InputGen と同じで、玉は利きを通す)。
        sign: 自分は 1、相手は -1 (進む向き)。
    Returns:
        利きの数 (N, 9, 9)、一番安い駒の価値 (N, 9, 9)。利きが無いマスと、玉だけの利きは 99。
    """
    count = np.zeros(empty.shape, dtype=np.int8)
    cheapest = np.full(empty.shape, 99, dtype=np.int16)
    for kind in range(14):
        p = pieces[..., kind]
        if not p.any():
            continue
        value = VALUE[kind] if kind != 7 else 99
        for table, steps in ((_STEP, 1), (_SLIDE, 8)):
            for dx, dy in table.get(kind, ()):
                now = p
                for _ in range(steps):
                    now = _shift(now, dx, dy * sign)
                    if not now.any():
                        break
                    count += now
                    cheapest[now] = np.minimum(cheapest[now], value)
                    now = now & empty
    return count, cheapest


def _best_gain(victim, attack_count, attack_cheapest, defend_count):
    """1 回の交換で一番得をする取りの、得の大きさ。取る駒が無ければ 0。"""
    # 利きが無ければ取れない。玉で取れるのは、取り返されないときだけ (cheapest が 99 なので得が負になる)
    gain = victim - np.where(defend_count > 0, attack_cheapest, 0)
    gain = np.where((victim > 0) & (attack_count > 0), gain, 0)
    return gain.reshape(len(gain), -1).max(axis=1)


def exchange_gains(x):
    """手番側の取りの得と、相手側の取りの得 (手番側が受けなければ取られる) を求める。

    Args:
        x: 入力 (N, 9, 9, 44)。
    Returns:
        (手番側の得, 相手側の得, 利きの数の検算が合わなかった局面数)。
    """
    own, opp = x[..., 0:14] > 0.5, x[..., 14:28] > 0.5
    kings = own[..., 7] | opp[..., 7]
    empty = ~(own.any(axis=3) | opp.any(axis=3)) | kings
    own_n, own_c = attacks(own, empty, 1)
    opp_n, opp_c = attacks(opp, empty, -1)
    bad = ((np.rint(x[..., 42].astype(np.float32) * 10) != own_n)
           | (np.rint(x[..., 43].astype(np.float32) * 10) != opp_n)).any(axis=(1, 2))
    mine = _best_gain(opp.astype(np.int16) @ VALUE, own_n, own_c, opp_n)
    theirs = _best_gain(own.astype(np.int16) @ VALUE, opp_n, opp_c, own_n)
    return mine, theirs, int(bad.sum())


def is_contested(x):
    """駒を取り合っている局面か (N,) の bool。"""
    mine, theirs, _ = exchange_gains(x)
    return np.maximum(mine, theirs) >= CONTESTED_GAIN
