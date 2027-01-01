"""model の誤差を、手数 (序盤・中盤・終盤) と、駒を取り合っているかの区分ごとに測る。

  1. prepare: 検証用のファイル (bin_mytable_total と bin_mytable_remain の val_*.gz) の並び順どおりに、
     手数・勝ち負けの数 (ValMeta が DB から作った一覧と、入力のハッシュ値で突き合わせる) と、
     取り合いの判定 (board_sections.py) を npz に保存する
  2. predict(): 同じ並び順で model の出力を求める
  3. table(): 区分ごとの表を作る

区分 (手数は初期局面が 0):  序盤 0～40 手、中盤 41～100 手、終盤 101 手～
実行方法: wsl -e .venv/bin/python tool/src/main/python/eval_sections.py --model /mnt/e/.../model.keras
"""
import argparse
import glob
import gzip
import os
from concurrent.futures import ProcessPoolExecutor

import numpy as np

import board_sections

WORK_DIR = "/mnt/e/assets/compare_20261221"
RESULT_DIR = "/mnt/e/assets/result"
RECORD, INPUT = 267, 259  # A006DBWrite の 1 レコードと、その中の入力の大きさ (バイト)
FULL_INPUT = 9 * 9 * 46 * 2  # 戻した入力 (float16) の大きさ (バイト)
HAND_MAX = [18, 4, 4, 4, 4, 2, 2] * 2  # 持ち駒の最大枚数 (InputGen が割っている数)
VAL_FILES = {"total": 1, "remain": 4}  # 使う検証用ファイルの数 (中の順番はばらばらなので、先頭のファイルだけで偏らない)
# 区分の名前と手数の範囲 (opening=序盤、middle=中盤、endgame=終盤)
PHASES = [("opening", 0, 40), ("middle", 41, 100), ("endgame", 101, 9999)]


def val_files(name):
    """検証用のファイル名 (name は total、remain、holdout)。"""
    if name == "holdout":
        return [f"{WORK_DIR}/holdout2021/val_0000000.gz"]
    return sorted(glob.glob(f"{RESULT_DIR}/bin_mytable_{name}/val_*.gz"))[:VAL_FILES[name]]


def expand(raw):
    """A006DBWrite の詰めた入力を、InputGen と同じ形に戻す (A001_create.make_parse_batch() と同じ値)。

    Args:
        raw: レコード (局面数, INPUT 以上) の uint8。

    Returns:
        (局面数, 9, 9, 46) の float16。
    """
    n = len(raw)
    x = np.zeros((n, 81, 46), dtype="<f2")
    koma = raw[:, :81] % 32
    pin = raw[:, :81] // 32  # ピンされた駒
    i, p = np.nonzero(koma)
    x[i, p, koma[i, p] - 1] = 1
    x[:, :, 28:42] = (raw[:, 81:95].astype(np.float32) / np.array(HAND_MAX, np.float32))[:, None, :]
    x[:, :, 42:44] = raw[:, None, 95:97] * 0.5
    x[:, :, 42] += pin * (koma <= 14) * 0.25
    x[:, :, 43] += pin * (koma > 14) * 0.25
    x[:, :, 44:] = raw[:, 97:INPUT].reshape(n, 81, 2).astype(np.float32) * np.float32(0.1)
    return x.reshape(n, 9, 9, 46)


def _multipliers():
    s, out = 1, []
    for _ in range(FULL_INPUT // 8):
        s = (s * 6364136223846793005 + 1442695040888963407) & (2 ** 64 - 1)
        out.append(s | 1)
    return np.array(out, dtype=np.uint64)


def _scan(path):
    """1 ファイルの (ハッシュ, 教師信号, 重み, 手番側の得, 相手側の得, 検算の不一致数)。"""
    mul, parts = _multipliers(), []
    with gzip.open(path) as f:
        while data := f.read(RECORD * 2048):
            raw = np.frombuffer(data, np.uint8).reshape(-1, RECORD)
            x = expand(raw)
            w = np.frombuffer(x.tobytes(), "<u8").reshape(len(raw), -1)
            h = ((w ^ (w >> np.uint64(29))) * mul).sum(axis=1, dtype=np.uint64)
            tail = np.frombuffer(raw[:, INPUT:].tobytes(), "<f4").reshape(-1, 2)
            mine, theirs, bad = board_sections.exchange_gains(x)
            parts.append((h, tail[:, 0], tail[:, 1], mine, theirs, np.full(len(raw), bad / len(raw))))
    return [np.concatenate(p) for p in zip(*parts)]


def prepare(name):
    """区分の情報を作って npz に保存する (もうあれば読むだけ)。"""
    path = f"{WORK_DIR}/meta/sections_{name}.npz"
    if os.path.exists(path):
        return dict(np.load(path))
    with ProcessPoolExecutor(4) as ex:
        cols = [np.concatenate(p) for p in zip(*ex.map(_scan, val_files(name)))]
    h, y, w, mine, theirs, bad = cols
    if name == "holdout":
        m = np.fromfile(f"{WORK_DIR}/holdout2021/meta.bin",
                        dtype=[("game", "<i4"), ("turn", "<i4"), ("max", "<i4"), ("db", "<i4"),
                               ("win", "<i8"), ("los", "<i8"), ("side", "<i8")])
        assert len(m) == len(h)
        out = {k: m[k] for k in m.dtype.names}
    else:
        m = np.fromfile(f"{WORK_DIR}/meta/{name}.bin", dtype="<i8").reshape(-1, 5)
        key = m[:, 0].astype(np.uint64)
        order = np.argsort(key)
        at = order[np.minimum(np.searchsorted(key[order], h), len(key) - 1)]
        assert (key[at] == h).all(), "一覧に無い局面があります"
        out = {"turn": m[at, 1], "max": m[at, 2], "win": m[at, 3], "los": m[at, 4]}
    out.update(y=y, w=w, contested=np.maximum(mine, theirs) >= board_sections.CONTESTED_GAIN)
    print(f"{name}: {len(h):,} positions, attack check mismatches {bad.sum():.0f}")
    np.savez(path, **out)
    return out


def predict(model, name, batch=4096):
    """検証用のファイルの並び順で、model の value の出力を求める。"""
    import tensorflow as tf

    import A001_create as base
    parse = base.make_parse_batch(46)
    ds = tf.data.FixedLengthRecordDataset(val_files(name), RECORD, compression_type="GZIP", buffer_size=1 << 20)
    ds = ds.batch(batch).map(parse, num_parallel_calls=4).prefetch(4)

    @tf.function(reduce_retracing=True)
    def run(x):
        out = model(x, training=False)
        return out[0] if isinstance(out, (list, tuple)) else out
    return np.concatenate([run(x).numpy()[:, 0] for x, _, _ in ds])


def bce(p, y):
    p = np.clip(p, 1e-6, 1 - 1e-6)
    return -(y * np.log(p) + (1 - y) * np.log(1 - p))


def metrics(p, m, sel):
    """選んだ局面の指標。z は、実際の勝敗 (手番側が勝ち越していれば 1)。"""
    p, y = p[sel].astype(np.float64), m["y"][sel].astype(np.float64)
    win, los = m["win"][sel], m["los"][sel]
    r = {"n": int(sel.sum())}
    if r["n"] < 100:
        return r
    err = p - y
    r["mse"] = float((err ** 2).mean())
    r["mae"] = float(np.abs(err).mean())
    r["kl"] = float((bce(p, y) - bce(y, y)).mean())            # 教師信号そのもののあいまいさを引いた損失
    r["var"] = float(y.var())                                   # いつも平均を答えたときの二乗誤差
    # 出力 0.05 刻みの区間の中の、教師信号のばらつき (同じ出力の局面をまとめても残る誤差 = ばらつきの目安)
    b = np.minimum((p * 20).astype(int), 19)
    cnt = np.maximum(np.bincount(b, minlength=20), 1)
    mean = np.bincount(b, y, 20) / cnt
    r["noise"] = float(((y - mean[b]) ** 2).mean())
    r["calib"] = float((np.abs(np.bincount(b, p, 20) / cnt - mean) * cnt).sum() / r["n"])
    one = win != los
    z = (win > los)[one]
    q = p[one]
    r["acc"] = float(((q > 0.5) == z).mean())                   # 勝った側を当てた割合
    good = q >= 0.7                                             # 良いと言った局面で、実際に勝った割合
    r["good_n"], r["good_p"] = int(good.sum()), float(q[good].mean()) if good.any() else np.nan
    r["good_win"] = float(z[good].mean()) if good.any() else np.nan
    return r


def sections(m):
    """(区分の名前, 選ぶ局面) の一覧。"""
    out = [("all", np.ones(len(m["y"]), bool))]
    for name, lo, hi in PHASES:
        t = (m["turn"] >= lo) & (m["turn"] <= hi)
        out += [(f"{name} quiet", t & ~m["contested"]), (f"{name} exchange", t & m["contested"])]
    return out


def table(p, m, title):
    """区分ごとの表を出力する。"""
    print(f"\n[{title}]")
    print(f"{'section':<16} {'n':>8} mse    var     noise     r2     mae    kl     calib   acc     good(>=.7): n / mean output / actual win rate")
    rows = {}
    for name, sel in sections(m):
        r = rows[name] = metrics(p, m, sel)
        if "mse" in r:
            print(f"{name:<16} {r['n']:>8,} {r['mse']:.4f} {r['var']:.4f}  {r['noise']:.4f}    {1 - r['mse'] / r['var']:+.3f} "
                  f"{r['mae']:.4f} {r['kl']:.4f} {r['calib']:.4f}  {r['acc']:.3f}   {r['good_n']:>7,} {r['good_p']:.3f} {r['good_win']:.3f}")
    return rows


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", default=f"{RESULT_DIR}/resnet/model.keras")
    args = parser.parse_args()
    metas = {n: prepare(n) for n in ("total", "remain", "holdout")}
    import tensorflow as tf
    for gpu in tf.config.list_physical_devices("GPU"):
        tf.config.experimental.set_memory_growth(gpu, True)
    model = tf.keras.models.load_model(args.model, compile=False, safe_mode=False)
    for name, m in metas.items():
        p = predict(model, name)
        np.save(f"{WORK_DIR}/meta/pred_current_{name}.npy", p)
        table(p, m, f"{name} / {args.model}")


if __name__ == "__main__":
    main()
