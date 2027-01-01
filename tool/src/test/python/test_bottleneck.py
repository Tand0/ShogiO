"""A001_create_bottleneck.py (残差ブロックを Bottleneck に替えた model) のテスト。学習はしない。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_bottleneck.py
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
import A001_create_bottleneck as bottleneck  # noqa: E402
import A003_create_resnet_se_attn as se_attn  # noqa: E402

# テストでは小さい入力と少ないブロックにする
INPUT_SHAPE = (9, 9, 8)
BUILDERS = [functools.partial(bottleneck.build_bottleneck_regression, convs=convs, blocks=2) for convs in (1, 2)]


def sample_input(batch: int = 2) -> np.ndarray:
    """決まった乱数の入力を作る。"""
    return np.random.default_rng(1).random((batch,) + INPUT_SHAPE, dtype=np.float32)


def conv_weights(model) -> int:
    """model の中の畳み込みの重みの数。"""
    return sum(int(np.prod(layer.kernel.shape)) for layer in model.layers if type(layer).__name__ == "Conv2D")


@pytest.mark.parametrize("convs", [1, 2])
def test_structure(convs):
    """幹は 128 チャネル、3x3 は 64 チャネルで、ブロックの数を決めた数にすると、畳み込みの計算量が今の model と近い。"""
    small = bottleneck.build_bottleneck_regression(INPUT_SHAPE, 1, convs=convs, blocks=2)
    kernels = [tuple(layer.kernel.shape) for layer in small.layers if type(layer).__name__ == "Conv2D"]
    assert kernels.count((3, 3, 64, 64)) == 2 * convs
    assert kernels.count((1, 1, 64, 128)) == 2
    assert "MultiHeadAttention" in {type(layer).__name__ for layer in small.layers}
    full = bottleneck.build_bottleneck_regression(INPUT_SHAPE, 1, convs=convs)
    now = se_attn.build_se_attn_regression(INPUT_SHAPE, 1)
    assert conv_weights(full) == pytest.approx(conv_weights(now), rel=0.1)


@pytest.mark.parametrize("build_fn", BUILDERS)
def test_save_and_load(build_fn, tmp_path):
    """出力は 0 から 1 の勝率で、model.keras に保存して読み込むと、同じ値を返す。"""
    model = build_fn(input_shape=INPUT_SHAPE, num_classes=1)
    path = str(tmp_path / "model.keras")
    model.save(path)
    loaded = tf.keras.models.load_model(path, safe_mode=False)
    x = sample_input()
    y = model(x, training=False).numpy()
    assert y.shape == (2, 1)
    assert np.all((0.0 <= y) & (y <= 1.0))
    np.testing.assert_allclose(y, loaded(x, training=False).numpy(), atol=1e-6)


@pytest.mark.parametrize("build_fn", BUILDERS)
def test_rebuild_and_convert(build_fn, tmp_path):
    """mixed_float16 の重みを float32 の model に移し、LiteRT の標準の演算だけで tflite に変換できる。"""
    old_policy = tf.keras.mixed_precision.global_policy()
    tf.keras.mixed_precision.set_global_policy("mixed_float16")
    try:
        mixed = build_fn(input_shape=INPUT_SHAPE, num_classes=1)
    finally:
        tf.keras.mixed_precision.set_global_policy(old_policy)
    model = A001_create.rebuild_with_policy(mixed, "float32", INPUT_SHAPE, build_fn)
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


def test_args_and_result_dir():
    """引数で形とブロックの数を選び、結果は形とブロックの数ごとに別のフォルダに置く。"""
    assert bottleneck.parse_args(["x"]) == (1, 14)
    assert bottleneck.parse_args(["x", "2"]) == (2, 8)
    assert bottleneck.parse_args(["x", "2", "10"]) == (2, 10)
    for wrong in (["x", "3"], ["x", "1", "0"]):
        with pytest.raises(ValueError):
            bottleneck.parse_args(wrong)
    assert bottleneck.result_dir_of("/mnt/e/r/resnet", 2, 8) == "/mnt/e/r/resnet_bottleneck2x8"


def test_main_does_not_copy_assets(monkeypatch):
    """main() は、アプリの assets の model を上書きしない。"""
    called = {}
    monkeypatch.setattr(A001_create, "main", lambda **kwargs: called.update(kwargs))
    monkeypatch.setattr(sys, "argv", ["x", "2"])
    bottleneck.main()
    assert called["copy_assets"] is False
    assert called["result_dir"].endswith("_bottleneck2x8")
