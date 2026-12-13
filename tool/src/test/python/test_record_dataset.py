"""A001_create.py の、A005DBWrite の固定長レコードを読む部分のテスト。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_record_dataset.py
"""
import gzip
import json
import pathlib
import sys

import numpy as np
import pytest

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create as m  # noqa: E402  (main/python を sys.path に足してから読み込む)

CHANNEL = 3
RECORD_BYTES = 9 * 9 * CHANNEL * 2 + 8


def make_records(start: int, n: int):
    """テスト用のレコードを作る (Java と同じ little endian。入力は float16、教師信号と重みは float32)。

    入力は float16 で正確に表せる値 (2048 未満の整数) にする。教師信号は float32 でしか正確に表せない値にする。
    """
    x = ((np.arange(start, start + n)[:, None] * 9 * 9 * CHANNEL + np.arange(9 * 9 * CHANNEL)[None, :]) % 2048) \
        .astype(np.float32).reshape(n, 9, 9, CHANNEL)
    y = (np.arange(start, start + n, dtype=np.float32) / 100.0 + 1e-5)[:, None]
    w = np.full(n, 0.5, dtype=np.float32)
    raw = b"".join(
        x[i].reshape(-1).astype("<f2").tobytes() + np.array([y[i, 0], w[i]], dtype="<f4").tobytes()
        for i in range(n))
    return x, y, w, raw


@pytest.fixture
def bin_dir(tmp_path, monkeypatch):
    """bin フォルダを作り、to_bin_pass() がそこを返すようにする。"""
    d = tmp_path / "bin_mytable_test"
    d.mkdir()
    monkeypatch.setattr(m, "to_bin_pass", lambda app_name: str(d))
    return d


def test_load_count(bin_dir):
    (bin_dir / "count.json").write_text(json.dumps(
        {"record_bytes": RECORD_BYTES, "input_dtype": "float16", "channel_max": CHANNEL, "train": 5, "val": 2}))
    assert m.load_count("app.db.test", CHANNEL)["train"] == 5
    with pytest.raises(ValueError):
        m.load_count("app.db.test", CHANNEL + 1)


def test_load_count_old_format(bin_dir):
    """入力が float32 の古い形式は、作り直すように例外にする。"""
    (bin_dir / "count.json").write_text(json.dumps(
        {"record_bytes": 9 * 9 * CHANNEL * 4 + 8, "channel_max": CHANNEL, "train": 5, "val": 2}))
    with pytest.raises(ValueError, match="A005DBWrite"):
        m.load_count("app.db.test", CHANNEL)


def test_load_count_missing(bin_dir):
    with pytest.raises(FileNotFoundError):
        m.load_count("app.db.test", CHANNEL)


def test_record_dataset(bin_dir):
    x0, y0, w0, raw0 = make_records(0, 5)
    x1, y1, w1, raw1 = make_records(5, 3)
    x2, y2, w2, raw2 = make_records(100, 2)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    (bin_dir / "train_0000001.gz").write_bytes(gzip.compress(raw1))
    (bin_dir / "val_0000000.gz").write_bytes(gzip.compress(raw2))
    parse = m.make_parse_batch(CHANNEL)
    #
    # 推定用は毎回同じ順番
    xs, ys, ws = next(iter(m.record_dataset("app.db.test", m.SPLIT_VALIDATION, RECORD_BYTES).batch(10).map(parse)))
    np.testing.assert_array_equal(xs.numpy(), x2)
    np.testing.assert_array_equal(ys.numpy(), y2)
    np.testing.assert_array_equal(ws.numpy(), w2)
    #
    # 学習用は 2 つのファイルの全レコード (順番は問わない)
    xs, ys, ws = next(iter(m.record_dataset(
        "app.db.test", m.SPLIT_TRAINING, RECORD_BYTES, shuffle_files=True).batch(100).map(parse)))
    assert xs.shape == (8, 9, 9, CHANNEL)
    order = np.argsort(ys.numpy()[:, 0])
    np.testing.assert_array_equal(xs.numpy()[order], np.concatenate([x0, x1]))
    np.testing.assert_array_equal(ys.numpy()[order], np.concatenate([y0, y1]))
    #
    # 両方
    n = sum(1 for _ in m.record_dataset("app.db.test", m.SPLIT_ALL, RECORD_BYTES))
    assert n == 10


def test_record_dataset_empty(bin_dir):
    assert sum(1 for _ in m.record_dataset("app.db.test", m.SPLIT_VALIDATION, RECORD_BYTES)) == 0


def test_record_dataset_chunk(bin_dir):
    """chunk を指定すると、同じファイルの続いた chunk 局面が 1 つの要素になり、端数は使わない。"""
    _, y0, _, raw0 = make_records(0, 10)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    chunks = list(m.record_dataset("app.db.test", m.SPLIT_TRAINING, RECORD_BYTES, chunk=4))
    assert len(chunks) == 2  # 10 局面 = 4 + 4 + 端数 2
    parse = m.make_parse_batch(CHANNEL)
    for i, c in enumerate(chunks):
        assert c.shape == (4,)
        _, ys, _ = parse(c)
        np.testing.assert_array_equal(ys.numpy(), y0[i * 4:(i + 1) * 4])


def test_training_dataset(bin_dir):
    """かたまりで混ぜたバッチが、正しい形の (入力, 教師信号, 重み) になり、元の局面と一致する。"""
    x0, y0, w0, raw0 = make_records(0, 64)
    x1, y1, w1, raw1 = make_records(64, 64)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    (bin_dir / "train_0000001.gz").write_bytes(gzip.compress(raw1))
    parse = m.make_parse_batch(CHANNEL)
    dataset = m.training_dataset(["app.db.test"], [1.0], RECORD_BYTES, batch_size=16,
                                 buffer_size=32, parse_batch=parse, chunk=4)
    x_all = np.concatenate([x0, x1])
    y_all = np.concatenate([y0, y1])
    seen = []
    for xs, ys, ws in dataset.take(8):  # 128 局面 = 全部を 1 回分
        assert xs.shape == (16, 9, 9, CHANNEL)
        assert ys.shape == (16, 1)
        assert ws.shape == (16,)
        idx = np.rint((ys.numpy()[:, 0] - 1e-5) * 100).astype(int)
        np.testing.assert_array_equal(xs.numpy(), x_all[idx])  # 入力と教師信号の組がずれていない
        np.testing.assert_allclose(ys.numpy(), y_all[idx])
        seen.extend(idx.tolist())
    # 無限に繰り返すので、最初の 128 局面は全局面を 1 回ずつ含む
    assert sorted(seen) == list(range(128))


def test_training_dataset_mix(bin_dir, tmp_path, monkeypatch):
    """2 つの app_name を weights の割合で混ぜる。"""
    other = tmp_path / "bin_mytable_other"
    other.mkdir()
    _, _, _, raw0 = make_records(0, 400)
    _, _, _, raw1 = make_records(1000, 400)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    (other / "train_0000000.gz").write_bytes(gzip.compress(raw1))
    monkeypatch.setattr(m, "to_bin_pass", lambda app_name: str(other if app_name == "app.db.other" else bin_dir))
    parse = m.make_parse_batch(CHANNEL)
    dataset = m.training_dataset(["app.db.test", "app.db.other"], [0.25, 0.75], RECORD_BYTES,
                                 batch_size=32, buffer_size=64, parse_batch=parse, chunk=8)
    ys = np.concatenate([y.numpy()[:, 0] for _, y, _ in dataset.take(100)])
    other_rate = float(np.mean(ys >= 10.0))  # app.db.other の教師信号は 10.0 以上
    assert 0.65 < other_rate < 0.85


def test_training_dataset_bad_batch(bin_dir):
    with pytest.raises(ValueError):
        m.training_dataset(["app.db.test"], [1.0], RECORD_BYTES, batch_size=30,
                           buffer_size=64, parse_batch=m.make_parse_batch(CHANNEL), chunk=8)
