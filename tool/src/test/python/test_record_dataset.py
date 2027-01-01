"""A001_create.py の、A006DBWrite の固定長レコードを読む部分のテスト。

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
import A001_create  # noqa: E402  (main/python を sys.path に足してから読み込む)
import eval_sections  # noqa: E402

CHANNEL = 46
RECORD_BYTES = 81 + 14 + 2 + 81 * 2 + 8
HAND_MAX = [18, 4, 4, 4, 4, 2, 2] * 2


def make_records(start: int, n: int):
    """テスト用のレコードを作る (Java と同じ little endian。入力は詰めた形、教師信号と重みは float32)。

    入力は、make_parse_batch() とは別のやり方で、詰めた形と戻した形の両方を作る。
    教師信号は float32 でしか正確に表せない値にする。
    """
    x = np.zeros((n, 9, 9, CHANNEL), dtype=np.float32)
    y = (np.arange(start, start + n, dtype=np.float32) / 100.0 + 1e-5)[:, None]
    w = np.full(n, 0.5, dtype=np.float32)
    raw = b""
    for i in range(n):
        random = np.random.default_rng(start + i)
        koma = random.integers(0, 29, 81)
        hand = [int(random.integers(0, m + 1)) for m in HAND_MAX]
        check = [int(c) for c in random.integers(0, 3, 2)]
        pin = random.integers(0, 2, 81) * (koma != 0)
        danger = random.integers(0, 19, (81, 2))
        for p in range(81):
            square = x[i, p // 9, p % 9]
            if koma[p] != 0:
                square[koma[p] - 1] = 1.0
            for c, (count, limit) in enumerate(zip(hand, HAND_MAX)):
                square[28 + c] = np.float16(np.float32(count) / np.float32(limit))
            for side in range(2):
                square[42 + side] = check[side] * 0.5
                if pin[p] and (koma[p] > 14) == (side == 1):
                    square[42 + side] += 0.25
                square[44 + side] = np.float16(np.float32(danger[p, side]) * np.float32(0.1))
        raw += (koma + pin * 32).astype("u1").tobytes() + bytes(hand) + bytes(check) + danger.astype("u1").tobytes()
        raw += np.array([y[i, 0], w[i]], dtype="<f4").tobytes()
    return x, y, w, raw


@pytest.fixture
def bin_dir(tmp_path, monkeypatch):
    """bin フォルダを作り、to_bin_pass() がそこを返すようにする。"""
    d = tmp_path / "bin_mytable_test"
    d.mkdir()
    monkeypatch.setattr(A001_create, "to_bin_pass", lambda app_name: str(d))
    return d


def test_load_count(bin_dir):
    (bin_dir / "count.json").write_text(json.dumps(
        {"record_bytes": RECORD_BYTES, "input_dtype": "uint8", "channel_max": CHANNEL, "train": 5, "val": 2}))
    assert A001_create.load_count("app.db.test", CHANNEL)["train"] == 5
    with pytest.raises(ValueError):
        A001_create.load_count("app.db.test", CHANNEL + 1)


def test_load_count_old_format(bin_dir):
    """入力が float32 の古い形式は、作り直すように例外にする。"""
    (bin_dir / "count.json").write_text(json.dumps(
        {"record_bytes": 9 * 9 * CHANNEL * 4 + 8, "channel_max": CHANNEL, "train": 5, "val": 2}))
    with pytest.raises(ValueError, match="A006DBWrite"):
        A001_create.load_count("app.db.test", CHANNEL)


def test_parse_batch_channel():
    """詰めた形を戻した後のチャネル数と違えば例外にする。"""
    with pytest.raises(ValueError, match="Channel count"):
        A001_create.make_parse_batch(CHANNEL + 1)


def test_input_bytes():
    """入力の大きさは、A006DBWrite.INPUT_BYTES と同じ。"""
    assert A001_create.INPUT_BYTES == RECORD_BYTES - 8
    assert A001_create.INPUT_CHANNELS == CHANNEL


def test_load_count_missing(bin_dir):
    with pytest.raises(FileNotFoundError):
        A001_create.load_count("app.db.test", CHANNEL)


def test_record_dataset(bin_dir):
    x0, y0, w0, raw0 = make_records(0, 5)
    x1, y1, w1, raw1 = make_records(5, 3)
    x2, y2, w2, raw2 = make_records(100, 2)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    (bin_dir / "train_0000001.gz").write_bytes(gzip.compress(raw1))
    (bin_dir / "val_0000000.gz").write_bytes(gzip.compress(raw2))
    parse = A001_create.make_parse_batch(CHANNEL)
    #
    # 推定用は毎回同じ順番
    dataset = A001_create.record_dataset("app.db.test", A001_create.SPLIT_VALIDATION, RECORD_BYTES)
    xs, ys, ws = next(iter(dataset.batch(10).map(parse)))
    np.testing.assert_array_equal(xs.numpy(), x2)
    np.testing.assert_array_equal(ys.numpy(), y2)
    np.testing.assert_array_equal(ws.numpy(), w2)
    #
    # 学習用は 2 つのファイルの全レコード (順番は問わない)
    xs, ys, ws = next(iter(A001_create.record_dataset(
        "app.db.test", A001_create.SPLIT_TRAINING, RECORD_BYTES, shuffle_files=True).batch(100).map(parse)))
    assert xs.shape == (8, 9, 9, CHANNEL)
    order = np.argsort(ys.numpy()[:, 0])
    np.testing.assert_array_equal(xs.numpy()[order], np.concatenate([x0, x1]))
    np.testing.assert_array_equal(ys.numpy()[order], np.concatenate([y0, y1]))
    #
    # 両方
    n = sum(1 for _ in A001_create.record_dataset("app.db.test", A001_create.SPLIT_ALL, RECORD_BYTES))
    assert n == 10


def test_record_dataset_empty(bin_dir):
    assert sum(1 for _ in A001_create.record_dataset("app.db.test", A001_create.SPLIT_VALIDATION, RECORD_BYTES)) == 0


def test_record_dataset_chunk(bin_dir):
    """chunk を指定すると、同じファイルの続いた chunk 局面が 1 つの要素になり、端数は使わない。"""
    _, y0, _, raw0 = make_records(0, 10)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    chunks = list(A001_create.record_dataset("app.db.test", A001_create.SPLIT_TRAINING, RECORD_BYTES, chunk=4))
    assert len(chunks) == 2  # 10 局面 = 4 + 4 + 端数 2
    parse = A001_create.make_parse_batch(CHANNEL)
    for i, c in enumerate(chunks):
        assert c.shape == (4,)
        _, ys, _ = parse(c)
        np.testing.assert_array_equal(ys.numpy(), y0[i * 4:(i + 1) * 4])


def write_count(bin_dir, **override):
    """count.json を書く。override で一部の値を変えられる。"""
    count = {"record_bytes": RECORD_BYTES, "input_dtype": "uint8", "channel_max": CHANNEL, "train": 5, "val": 2}
    count.update(override)
    (bin_dir / "count.json").write_text(json.dumps(count))
    return count


def test_load_count_all(bin_dir):
    """count.json の中身をそのまま返す。"""
    count = write_count(bin_dir, train=123, val=45)
    assert A001_create.load_count("app.db.test", CHANNEL) == count


def test_load_count_channel(bin_dir):
    """チャネル数が app.channel.max と違うときは、分かるメッセージで例外にする。"""
    write_count(bin_dir)
    with pytest.raises(ValueError, match="Channel count"):
        A001_create.load_count("app.db.test", CHANNEL + 1)


def test_load_count_record_bytes(bin_dir):
    """input_dtype が正しくても、レコードの大きさが違えば例外にする。"""
    write_count(bin_dir, record_bytes=RECORD_BYTES + 4)
    with pytest.raises(ValueError, match="Record format"):
        A001_create.load_count("app.db.test", CHANNEL)


def test_load_count_dtype(bin_dir):
    """レコードの大きさが合っていても、input_dtype が違えば例外にする。"""
    write_count(bin_dir, input_dtype="float32")
    with pytest.raises(ValueError, match="Record format"):
        A001_create.load_count("app.db.test", CHANNEL)


def test_load_count_missing_message(bin_dir):
    """count.json が無いときは、A006DBWrite を実行するように伝える。"""
    with pytest.raises(FileNotFoundError, match="A006DBWrite"):
        A001_create.load_count("app.db.test", CHANNEL)


def test_record_dataset_bad_split(bin_dir):
    """split が不正なら例外にする。"""
    with pytest.raises(ValueError, match="split"):
        A001_create.record_dataset("app.db.test", "test", RECORD_BYTES)


def test_record_dataset_same_order(bin_dir):
    """shuffle_files が False なら、ファイルが複数あっても毎回同じ順番で全レコードを読む。"""
    for i in range(3):
        _, _, _, raw = make_records(i * 10, 4)
        (bin_dir / f"val_{i:07d}.gz").write_bytes(gzip.compress(raw))
    parse = A001_create.make_parse_batch(CHANNEL)

    def read():
        dataset = A001_create.record_dataset("app.db.test", A001_create.SPLIT_VALIDATION, RECORD_BYTES)
        return np.concatenate([y.numpy()[:, 0] for _, y, _ in dataset.batch(5).map(parse)])

    first = read()
    np.testing.assert_array_equal(first, read())
    assert len(first) == 12
    expected = np.concatenate([make_records(i * 10, 4)[1][:, 0] for i in range(3)])
    np.testing.assert_array_equal(np.sort(first), np.sort(expected))


def test_record_dataset_all_contents(bin_dir):
    """SPLIT_ALL は、学習用と推定用の両方のレコードを読む。"""
    _, y0, _, raw0 = make_records(0, 3)
    _, y1, _, raw1 = make_records(50, 2)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    (bin_dir / "val_0000000.gz").write_bytes(gzip.compress(raw1))
    parse = A001_create.make_parse_batch(CHANNEL)
    dataset = A001_create.record_dataset("app.db.test", A001_create.SPLIT_ALL, RECORD_BYTES)
    _, ys, _ = next(iter(dataset.batch(10).map(parse)))
    np.testing.assert_array_equal(np.sort(ys.numpy()[:, 0]), np.sort(np.concatenate([y0, y1])[:, 0]))


def test_record_dataset_ignore_other_files(bin_dir):
    """train_*.gz と val_*.gz 以外のファイル (count.json など) は読まない。"""
    _, _, _, raw = make_records(0, 3)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw))
    (bin_dir / "other_0000000.gz").write_bytes(gzip.compress(raw))
    (bin_dir / "train_0000001.zip").write_bytes(gzip.compress(raw))
    write_count(bin_dir)
    n = sum(1 for _ in A001_create.record_dataset("app.db.test", A001_create.SPLIT_ALL, RECORD_BYTES))
    assert n == 3


def test_record_dataset_chunk_per_file(bin_dir):
    """chunk はファイルをまたがない (ファイルごとに端数を捨てる)。"""
    for i in range(2):
        _, _, _, raw = make_records(i * 10, 6)
        (bin_dir / f"train_{i:07d}.gz").write_bytes(gzip.compress(raw))
    chunks = list(A001_create.record_dataset("app.db.test", A001_create.SPLIT_TRAINING, RECORD_BYTES, chunk=4))
    assert len(chunks) == 2  # 6 局面 = 4 + 端数 2 が 2 ファイル分 (12 局面でも 3 つにはならない)
    parse = A001_create.make_parse_batch(CHANNEL)
    for c in chunks:
        _, ys, _ = parse(c)
        start = float(ys.numpy()[0, 0])
        # 1 つの chunk の中は、同じファイルの続いた 4 局面
        np.testing.assert_allclose(ys.numpy()[:, 0], start + np.arange(4) / 100.0, rtol=1e-6)


def test_training_dataset(bin_dir):
    """かたまりで混ぜたバッチが、正しい形の (入力, 教師信号, 重み) になり、元の局面と一致する。"""
    x0, y0, w0, raw0 = make_records(0, 64)
    x1, y1, w1, raw1 = make_records(64, 64)
    (bin_dir / "train_0000000.gz").write_bytes(gzip.compress(raw0))
    (bin_dir / "train_0000001.gz").write_bytes(gzip.compress(raw1))
    parse = A001_create.make_parse_batch(CHANNEL)
    dataset = A001_create.training_dataset(["app.db.test"], [1.0], RECORD_BYTES, batch_size=16,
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
    monkeypatch.setattr(A001_create, "to_bin_pass",
                        lambda app_name: str(other if app_name == "app.db.other" else bin_dir))
    parse = A001_create.make_parse_batch(CHANNEL)
    dataset = A001_create.training_dataset(["app.db.test", "app.db.other"], [0.25, 0.75], RECORD_BYTES,
                                 batch_size=32, buffer_size=64, parse_batch=parse, chunk=8)
    ys = np.concatenate([y.numpy()[:, 0] for _, y, _ in dataset.take(100)])
    other_rate = float(np.mean(ys >= 10.0))  # app.db.other の教師信号は 10.0 以上
    assert 0.65 < other_rate < 0.85


def test_training_dataset_bad_batch(bin_dir):
    with pytest.raises(ValueError):
        A001_create.training_dataset(["app.db.test"], [1.0], RECORD_BYTES, batch_size=30,
                           buffer_size=64, parse_batch=A001_create.make_parse_batch(CHANNEL), chunk=8)


def test_training_mix_without_middle():
    """中盤の局面が無ければ、これまでと同じ割合と局面数になる。"""
    weights, size = A001_create.training_mix(300, 1000, 0, remain_rate=0.2, middle_rate=0.1)
    np.testing.assert_allclose(weights, [0.6, 0.4, 0.0, 0.0])
    assert size == 500


def test_training_mix_with_middle():
    """中盤の局面は全体の middle_rate になり、total と remain の割合の比と、使う数は変わらない。"""
    weights, size = A001_create.training_mix(300, 1000, 50, remain_rate=0.2, middle_rate=0.1)
    np.testing.assert_allclose(weights, [0.54, 0.36, 0.1, 0.0])
    assert size == 555  # total 300 + remain 200 + 中盤 55
    np.testing.assert_allclose(size * weights[0], 300, atol=1)


def test_training_mix_with_overlook():
    """見誤りやすい局面を足しても、total と remain を使う数は変わらない。"""
    weights, size = A001_create.training_mix(300, 1000, 50, remain_rate=0.2, middle_rate=0.1,
                                             train_overlook=70, overlook_rate=0.1)
    np.testing.assert_allclose(weights, [0.48, 0.32, 0.1, 0.1])
    assert size == 625
    np.testing.assert_allclose(size * weights[0], 300, atol=1)
    with pytest.raises(ValueError, match="overlook_rate"):
        A001_create.training_mix(300, 1000, 50, middle_rate=0.5, train_overlook=70, overlook_rate=0.5)


def test_training_mix_bad_rate():
    """割合が 1 以上なら例外にする。"""
    with pytest.raises(ValueError, match="middle_rate"):
        A001_create.training_mix(300, 1000, 50, middle_rate=1.0)


def test_load_count_optional(bin_dir, monkeypatch):
    """学習データや設定が無ければ 0 件、あれば load_count() と同じ。"""
    monkeypatch.setattr(A001_create, "get_prop", {"app.db.test": "test.db"}.get)
    assert A001_create.load_count_optional("app.db.test", CHANNEL)["train"] == 0
    count = write_count(bin_dir, train=9)
    assert A001_create.load_count_optional("app.db.test", CHANNEL) == count
    assert A001_create.load_count_optional("app.db.nothing", CHANNEL)["train"] == 0


def test_eval_sections_expand():
    """分析用の、詰めた入力を戻す処理も、同じ値になる。"""
    x, _, _, raw = make_records(0, 20)
    records = np.frombuffer(raw, np.uint8).reshape(-1, eval_sections.RECORD)
    assert eval_sections.INPUT == A001_create.INPUT_BYTES
    np.testing.assert_array_equal(eval_sections.expand(records), x)
