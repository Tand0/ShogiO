"""A003_create_resnet_se_attn.py (SE と Transformer の model) のテスト。

学習はしない。model を作り、保存して読み込めること、
mixed_float16 から float32 に作り直せること、LiteRT の標準の演算だけで tflite に変換できることを確かめる。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_resnet_se_attn.py
"""
import pathlib
import sys

import numpy as np
import pytest
import tensorflow as tf

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create  # noqa: E402  (main/python を sys.path に足してから読み込む)
import A003_create_resnet_se_attn as se_attn  # noqa: E402

# テストでは小さい入力にする (本番は app.channel.max)
INPUT_SHAPE = (9, 9, 8)

BUILDERS = [se_attn.build_se_regression, se_attn.build_se_attn_regression]


def sample_input(batch: int = 2) -> np.ndarray:
    """決まった乱数の入力を作る。"""
    return np.random.default_rng(1).random((batch,) + INPUT_SHAPE, dtype=np.float32)


@pytest.mark.parametrize("build_fn", BUILDERS)
def test_output_shape(build_fn):
    """出力は (バッチ, 1) の 0 から 1 の勝率。"""
    model = build_fn(input_shape=INPUT_SHAPE, num_classes=1)
    y = model(sample_input(), training=False).numpy()
    assert y.shape == (2, 1)
    assert np.all((0.0 <= y) & (y <= 1.0))


def test_attention_is_added():
    """se_attn には MultiHeadAttention と位置の埋め込みがあり、se には無い。SE はどちらにもある。"""
    se = se_attn.build_se_regression(input_shape=INPUT_SHAPE, num_classes=1)
    sa = se_attn.build_se_attn_regression(input_shape=INPUT_SHAPE, num_classes=1)

    def names(model):
        return {type(layer).__name__ for layer in model.layers}
    assert "MultiHeadAttention" not in names(se)
    assert {"MultiHeadAttention", "PositionEmbedding"} <= names(sa)
    for model in (se, sa):
        assert "GlobalAveragePooling2D" in names(model)
        assert "Multiply" in names(model)
    assert se.count_params() < sa.count_params()


@pytest.mark.parametrize("build_fn", BUILDERS)
def test_save_and_load(build_fn, tmp_path):
    """model.keras に保存して読み込むと、同じ値を返す (位置の埋め込みも読み込める)。"""
    model = build_fn(input_shape=INPUT_SHAPE, num_classes=1)
    path = str(tmp_path / "model.keras")
    model.save(path)
    loaded = tf.keras.models.load_model(path, safe_mode=False)
    x = sample_input()
    np.testing.assert_allclose(model(x, training=False).numpy(), loaded(x, training=False).numpy(), atol=1e-6)


@pytest.mark.parametrize("build_fn", BUILDERS)
def test_rebuild_with_policy(build_fn):
    """mixed_float16 で作った model の重みを、float32 の model に移せる (Android 用に変換する前に行う)。"""
    old_policy = tf.keras.mixed_precision.global_policy()
    tf.keras.mixed_precision.set_global_policy("mixed_float16")
    try:
        mixed = build_fn(input_shape=INPUT_SHAPE, num_classes=1)
    finally:
        tf.keras.mixed_precision.set_global_policy(old_policy)
    float_model = A001_create.rebuild_with_policy(mixed, "float32", INPUT_SHAPE, build_fn)
    x = sample_input()
    diff = np.max(np.abs(mixed(x, training=False).numpy().astype(np.float32)
                         - float_model(x, training=False).numpy()))
    assert diff < 0.01


@pytest.mark.parametrize("build_fn", BUILDERS)
def test_convert_to_tflite(build_fn, tmp_path):
    """LiteRT の標準の演算だけ (SELECT_TF_OPS なし) で、1 局面ずつとまとめて推論する tflite に変換できる。"""
    model = build_fn(input_shape=INPUT_SHAPE, num_classes=1)
    single = str(tmp_path / "model.tflite")
    batch = str(tmp_path / "model_batch.tflite")
    A001_create.export_android_models(model, INPUT_SHAPE, single, batch)
    x = sample_input(1)
    interpreter = tf.lite.Interpreter(model_path=single)
    interpreter.allocate_tensors()
    interpreter.set_tensor(interpreter.get_input_details()[0]["index"], x)
    interpreter.invoke()
    y = interpreter.get_tensor(interpreter.get_output_details()[0]["index"])
    # 重みを float16 で保存するので、少しずれる
    np.testing.assert_allclose(model(x, training=False).numpy(), y, atol=0.02)
    assert pathlib.Path(batch).exists()


def test_kind_and_result_dir():
    """引数で種類を選び、結果は今の ResNet のフォルダの横に置く。"""
    assert se_attn.parse_kind(["x"]) == se_attn.KIND_SE_ATTN
    assert se_attn.parse_kind(["x", "se"]) == se_attn.KIND_SE
    with pytest.raises(ValueError):
        se_attn.parse_kind(["x", "transformer"])
    assert se_attn.result_dir_of("/mnt/e/assets/result/resnet", "se_attn") == "/mnt/e/assets/result/resnet_se_attn"
    assert se_attn.result_dir_of("/mnt/e/assets/result/resnet/", "se") == "/mnt/e/assets/result/resnet_se"


def test_model_kind_and_dir():
    """app.model.kind で選べる種類と、種類ごとの置き場 (Java の TFLiteManagerLinux.modelRootDirOf() と同じ決まり)。"""
    assert A001_create.model_kind() in A001_create.MODEL_KINDS
    assert A001_create.model_dir_of("/mnt/e/r/resnet", "resnet") == "/mnt/e/r/resnet"
    assert A001_create.model_dir_of("/mnt/e/r/resnet", "se") == "/mnt/e/r/resnet_se"
    assert A001_create.model_dir_of("/mnt/e/r/resnet/", "se_attn") == "/mnt/e/r/resnet_se_attn"
    assert se_attn.KINDS == (A001_create.MODEL_KIND_SE, A001_create.MODEL_KIND_SE_ATTN)
