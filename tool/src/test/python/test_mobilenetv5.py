"""A001_create_mobilenetv5.py (畳み込みの一部を軽くした model) のテスト。学習はしない。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_mobilenetv5.py
"""
import functools
import pathlib
import sys

import numpy as np
import pytest
import tensorflow as tf

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create  # noqa: E402  (main/python を sys.path に足してから読み込む)
import A001_create_mobilenetv5 as mobile  # noqa: E402
import A003_create_resnet_se_attn as se_attn  # noqa: E402

# テストでは小さい入力と少ないブロックにする
INPUT_SHAPE = (9, 9, 8)
BUILD_FN = functools.partial(mobile.build_mobile_net_v5_regression, blocks=2)


def sample_input(batch: int = 2) -> np.ndarray:
    """決まった乱数の入力を作る。"""
    return np.random.default_rng(1).random((batch,) + INPUT_SHAPE, dtype=np.float32)


def count_layers(model, name: str) -> int:
    """model の中の、名前が name の種類の層の数。"""
    return sum(type(layer).__name__ == name for layer in model.layers)


def test_structure():
    """今の model と同じ SE と Transformer があり、ブロックごとに Depthwise が 1 つあって、重みは少ない。"""
    model = BUILD_FN(input_shape=INPUT_SHAPE, num_classes=1)
    now = se_attn.build_regression(INPUT_SHAPE, 1, blocks=2)
    assert count_layers(model, "DepthwiseConv2D") == 2
    assert count_layers(now, "DepthwiseConv2D") == 0
    for name in ("MultiHeadAttention", "PositionEmbedding", "GlobalAveragePooling2D", "Multiply"):
        assert count_layers(model, name) == count_layers(now, name) > 0
    assert model.count_params() < now.count_params()


def test_save_and_load(tmp_path):
    """出力は 0 から 1 の勝率で、model.keras に保存して読み込むと、同じ値を返す。"""
    model = BUILD_FN(input_shape=INPUT_SHAPE, num_classes=1)
    path = str(tmp_path / "model.keras")
    model.save(path)
    loaded = tf.keras.models.load_model(path, safe_mode=False)
    x = sample_input()
    y = model(x, training=False).numpy()
    assert y.shape == (2, 1)
    assert np.all((0.0 <= y) & (y <= 1.0))
    np.testing.assert_allclose(y, loaded(x, training=False).numpy(), atol=1e-6)


def test_rebuild_and_convert(tmp_path):
    """mixed_float16 の重みを float32 の model に移し、LiteRT の標準の演算だけで tflite に変換できる。"""
    old_policy = tf.keras.mixed_precision.global_policy()
    tf.keras.mixed_precision.set_global_policy("mixed_float16")
    try:
        mixed = BUILD_FN(input_shape=INPUT_SHAPE, num_classes=1)
    finally:
        tf.keras.mixed_precision.set_global_policy(old_policy)
    model = A001_create.rebuild_with_policy(mixed, "float32", INPUT_SHAPE, BUILD_FN)
    x = sample_input(1)
    expected = model(x, training=False).numpy()
    assert np.max(np.abs(mixed(x, training=False).numpy().astype(np.float32) - expected)) < 0.01
    single = str(tmp_path / "model.tflite")
    batch = str(tmp_path / "model_batch.tflite")
    A001_create.export_android_models(model, INPUT_SHAPE, single, batch)
    interpreter = tf.lite.Interpreter(model_path=single)
    interpreter.allocate_tensors()
    interpreter.set_tensor(interpreter.get_input_details()[0]["index"], x)
    interpreter.invoke()
    y = interpreter.get_tensor(interpreter.get_output_details()[0]["index"])
    np.testing.assert_allclose(expected, y, atol=0.02)
    assert pathlib.Path(batch).exists()


def test_blocks_and_result_dir():
    """引数でブロックの数を選び、結果はブロックの数ごとに別のフォルダに置く。"""
    assert mobile.parse_blocks(["x"]) == mobile.MOBILE_BLOCKS
    assert mobile.parse_blocks(["x", "18"]) == 18
    with pytest.raises(ValueError):
        mobile.parse_blocks(["x", "0"])
    assert mobile.result_dir_of("/mnt/e/r/resnet", 14) == "/mnt/e/r/resnet_mobile14"


def test_main_does_not_copy_assets(monkeypatch):
    """main() は、アプリの assets の model を上書きしない。"""
    called = {}
    monkeypatch.setattr(A001_create, "main", lambda **kwargs: called.update(kwargs))
    monkeypatch.setattr(sys, "argv", ["x", "12"])
    mobile.main()
    assert called["copy_assets"] is False
    assert called["result_dir"].endswith("_mobile12")
