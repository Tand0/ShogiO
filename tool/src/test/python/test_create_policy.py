"""A004_create_policy.py (Policy の学習と変換) のテスト。

小さい model と作り物の局面で、勝率の重みが変わらないこと、学習が進むこと、
SavedModel と tflite が Keras と同じ値を返すことを確かめる。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_create_policy.py
"""
import os
import pathlib
import sys

import numpy as np
import pytest
import tensorflow as tf

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create as base  # noqa: E402  (main/python を sys.path に足してから読み込む)
import A003_create_resnet_se_attn as se_attn  # noqa: E402
import A004_create_policy as policy  # noqa: E402

CHANNELS = 46


def build_small(input_shape, num_classes):
    """テスト用の小さい model (残差ブロック 4 個、8 チャネル)。"""
    return se_attn.build_regression(input_shape, num_classes, attn_layers=1, blocks=4, filters=8)


@pytest.fixture(name="parts")
def fixture_parts():
    """勝率の model と、分けた 2 つの部分。"""
    value_model = build_small((9, 9, CHANNELS), 1)
    lower, head = policy.build_policy(value_model)
    return value_model, lower, head


def records(count: int) -> np.ndarray:
    """指し手が 1 マス目の駒の番号だけで決まる、作り物の局面。"""
    rng = np.random.default_rng(3)
    data = np.zeros(count, policy.TRAIN_DTYPE)
    data["koma"] = rng.integers(0, 29, (count, 81))
    data["hand"] = rng.integers(0, 3, (count, 14))
    data["check"] = rng.integers(0, 3, (count, 2))
    data["danger"] = rng.integers(0, 19, (count, 162))
    data["move"] = data["koma"][:, 0] % 2
    return data


def test_record_size():
    """1 局面の大きさは A008PolicyWrite と同じ。"""
    assert policy.TRAIN_DTYPE.itemsize == base.INPUT_BYTES + 4 == 263
    assert policy.VAL_DTYPE.itemsize == 263 + 2 + 1200


def test_check_format(tmp_path):
    """形の印が無いか違えば、読まずに止める。印の中身は A008PolicyWrite.format() と同じ。"""
    assert policy.FORMAT_TEXT == "input=uint8 train=263 val=1465"
    with pytest.raises(ValueError):
        policy.check_format(str(tmp_path))
    path = tmp_path / policy.FORMAT_NAME
    path.write_text("input=float16 train=423 val=1625\n", encoding="utf-8")
    with pytest.raises(ValueError):
        policy.check_format(str(tmp_path))
    path.write_text(policy.FORMAT_TEXT + "\n", encoding="utf-8")
    policy.check_format(str(tmp_path))


def test_decode():
    """駒は 1 マスに 1 つ、持ち駒は最大の枚数で割って全部のマスに入る。"""
    data = records(2)
    x = policy.decode(data["koma"], data["hand"], data["check"], data["danger"]).numpy()
    assert x.shape == (2, 9, 9, CHANNELS)
    flat = x.reshape(2, 81, CHANNELS)
    for p in range(81):
        koma = data["koma"][1, p]
        assert flat[1, p, :28].sum() == (koma > 0)
        if koma > 0:
            assert flat[1, p, koma - 1] == 1
    assert np.allclose(flat[1, :, 28:42], data["hand"][1] / np.array(base.HAND_MAX))
    # 王手は全部のマスに 数 x 0.5、ピンの印がある駒のマスには 0.25 を足す
    koma = data["koma"][1].copy()
    pinned = int(np.nonzero((0 < koma) & (koma <= 14))[0][0])  # 先手の駒
    koma[pinned] += base.PACKED_PIN
    pins = policy.decode(koma[None], data["hand"][1:], data["check"][1:], data["danger"][1:]).numpy().reshape(81, CHANNELS)
    assert np.array_equal(pins[:, :42], flat[1, :, :42])  # 駒の番号は変わらない
    expected = np.tile(data["check"][1] * 0.5, (81, 1))
    assert np.array_equal(flat[1, :, 42:44], expected)
    expected[pinned, 0] += 0.25
    assert np.array_equal(pins[:, 42:44], expected)
    # 前の形 (0.1 倍を float16 で書いていた) と、ビット単位で同じ値になる
    old = (data["danger"][1].astype(np.float32) * np.float32(0.1)).astype(np.float16).astype(np.float32)
    assert np.array_equal(flat[1, :, 44:], old.reshape(81, 2))


def test_legal_rank():
    """合法手だけの中の順位を求める。余り (-1) は数えない。"""
    logits = np.array([[5.0, 1.0, 3.0, 9.0]])
    legal = np.array([[0, 1, 2, -1]], np.int16)
    assert policy.legal_rank(logits, np.array([0]), legal).tolist() == [1]
    assert policy.legal_rank(logits, np.array([1]), legal).tolist() == [3]


def test_learning_rate():
    """上げてから下げる。"""
    rates = [policy.learning_rate(s, 1000) for s in (1, 100, 500, 1000)]
    assert rates[0] < rates[1] > rates[2] > rates[3] > 0


def test_train_keeps_value(parts):
    """学習しても勝率は変わらず、Policy の損失は下がる。"""
    value_model, lower, head = parts
    before = [w.copy() for w in value_model.get_weights()]
    data = records(512)

    def loss():
        logits = head(lower(policy.decode(data["koma"], data["hand"], data["check"], data["danger"]), training=False)[1], training=False)
        return float(tf.reduce_mean(tf.nn.sparse_softmax_cross_entropy_with_logits(data["move"].astype(np.int32), logits)))
    first = loss()
    policy.train(lower, head, data, epochs=30, batch_size=64)
    assert loss() < first * 0.5
    for a, b in zip(before, value_model.get_weights()):
        assert np.array_equal(a, b)
    with pytest.raises(ValueError):
        policy.train(lower, head, data[:10], epochs=1, batch_size=64)


def test_export(parts, tmp_path):
    """SavedModel と tflite は、Keras の model と同じ値を返す (GPU は計算の順番などで 0.0001 くらいずれる)。"""
    value_model, lower, head = parts
    data = records(policy.POLICY_ROWS + 6)
    x = policy.decode(data["koma"], data["hand"], data["check"], data["danger"])
    value, feature = lower(x, training=False)
    logits = head(feature, training=False).numpy()
    path = str(tmp_path / policy.SAVED_MODEL_NAME)
    policy.save_play_model(lower, head, path, CHANNELS)
    out = tf.saved_model.load(path).signatures["serving_default"](x)
    assert np.allclose(out["value"].numpy(), value.numpy(), atol=1e-3)
    assert out["policy"].shape == (policy.POLICY_ROWS, 81 * policy.MOVE_KINDS)
    assert np.allclose(out["policy"].numpy(), logits[:policy.POLICY_ROWS], atol=1e-2)
    #
    for name, size in ((policy.TFLITE_NAME, base.INFERENCE_BATCH_SIZE), (policy.LARGE_TFLITE_NAME, 16)):
        tflite = str(tmp_path / name)
        policy.convert_policy(value_model, head, tflite, build_small, CHANNELS, size)
        interpreter = base.Interpreter(model_path=tflite)
        interpreter.allocate_tensors()
        interpreter.set_tensor(interpreter.get_input_details()[0]["index"], x.numpy()[:size])
        interpreter.invoke()
        # 勝率と Policy を一緒に出力する (順番は決まっていないので、大きさで見分ける)
        results = {r.size: r for r in (interpreter.get_tensor(d["index"]) for d in interpreter.get_output_details())}
        assert len(results) == 2
        assert np.allclose(results[size].ravel(), value.numpy()[:size].ravel(), atol=1e-3)
        assert np.allclose(results[logits[:size].size], logits[:size], atol=1e-2)


def test_is_up_to_date(tmp_path):
    """作るファイルが足りないか、元のファイルの方が新しければ、作り直す。"""
    paths = [str(tmp_path / name) for name in ("a", "b", "source")]
    for i, path in enumerate(paths):
        pathlib.Path(path).touch()
        os.utime(path, (100 - i, 100 - i))
    assert policy.is_up_to_date(paths[:2], paths[2:])
    os.utime(paths[2], (200, 200))
    assert not policy.is_up_to_date(paths[:2], paths[2:])
    assert not policy.is_up_to_date(paths[:1] + ["none"], paths[2:])
