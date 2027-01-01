"""今の model に Policy (指し手の確率分布) の出力を足して学習し、対局用の SavedModel と Android 用の tflite を作る。

A007RunPython で勝率の model を学習した後に、A009RunPolicy から呼ばれる。
学習データは、A008PolicyWrite が棋譜から作った bin_policy フォルダ (レートの高い側の指し手を手本にする)。

model の構造:
  勝率の model の下の部分 (最後の POLICY_BLOCKS 個の残差ブロックより前。重みは変えない)
  -> 上の部分 (最後の POLICY_BLOCKS 個の残差ブロックと Transformer) の複製。重みは Policy のために学習し直す
  -> 3x3 の畳み込み (POLICY_FILTERS チャネル)、BN、ReLU -> 1x1 の畳み込み (27 チャネル) -> 81 マス x 27 通りの値
勝率を出す部分には触らないので、勝率は元の model と変わらない。

app.model.kind で選んだ model の置き場 (model.keras のフォルダ) に、次のファイルを作る。
  - policy_saved_model   : 勝率と Policy の両方を出力する SavedModel (PC の対局用。TFLiteManagerLinux.playModelDir())
  - model_policy.tflite  : 勝率と Policy の両方を出力する Android 用の model。app の assets にもコピーする
  - model_policy_large.tflite : 上と同じ重みで、1 回に LARGE_BATCH_SIZE 局面を受け取るもの (Android の GPU 用)。これも assets にコピーする
  - model_policy.keras   : 学習した Policy (最後に保存する。これが model.keras と学習データより新しければ、学習を飛ばす)

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A004_create_policy.py
"""
import glob
import math
import os
import pathlib
import time

import numpy as np
import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models
from tensorflow.python.framework.convert_to_constants import convert_variables_to_constants_v2

import A001_create as base
import A002_create_resnet as resnet
import A003_create_resnet_se_attn as se_attn

# 学習データのフォルダの名前 (A008PolicyWrite.BIN_DIR)
BIN_DIR = "bin_policy"

# 作るファイルの名前
KERAS_NAME = "model_policy.keras"
SAVED_MODEL_NAME = "policy_saved_model"
TFLITE_NAME = "model_policy.tflite"

# 1 回に受け取る局面を増やした、Android の GPU 用の model
LARGE_TFLITE_NAME = "model_policy_large.tflite"

# LARGE_TFLITE_NAME が 1 回に受け取る局面の数。端末の GPU は 1 回ごとに局面の数によらない時間がかかるので、まとめるほど速い
# (Pixel Tablet では、128 にしても 64 より速くならなかった)
LARGE_BATCH_SIZE = 64

# 1 マスあたりの動き方の数 (Java の MoveLabel.KINDS)
MOVE_KINDS = 27

# 複製して学習し直す、上の残差ブロックの数
POLICY_BLOCKS = 3

# Policy の出力の前の畳み込みのチャネル数
POLICY_FILTERS = 64

# PC の対局用の model が、1 回の推論で Policy を計算する局面数 (入力の先頭から。TFLiteManagerLinux.POLICY_ROWS)。
# 端末の LARGE_BATCH_SIZE と同じ数にする
POLICY_ROWS = 64

BATCH_SIZE = 1024
EPOCHS = 5
LEARNING_RATE = 1e-3
WEIGHT_DECAY = 1e-4

# 1 番目の候補が手本と一致した割合 (%) がこれより低ければ、学習に失敗したとみなして保存しない
# (2026-12-29 の学習では 43.1%)
MIN_TOP1 = 35.0

# 1 局面の形 (A008PolicyWrite のクラスの説明を参照)
INPUT_FIELDS = [("koma", "u1", (81,)), ("hand", "u1", (14,)), ("check", "u1", (2,)),
                ("danger", "u1", (162,)), ("move", "<i2"), ("turn", "<i2")]
TRAIN_DTYPE = np.dtype(INPUT_FIELDS)
VAL_DTYPE = np.dtype(INPUT_FIELDS + [("legal_count", "<i2"), ("legal", "<i2", (600,))])

# 1 局面の形を書いたファイル (A008PolicyWrite.FORMAT_FILE) と、その中身 (A008PolicyWrite.format())
FORMAT_NAME = "format.txt"
FORMAT_TEXT = f"input=uint8 train={TRAIN_DTYPE.itemsize} val={VAL_DTYPE.itemsize}"


@tf.function
def decode(koma, hand, check, danger):
    """詰めて書いた局面を、model の入力 (InputGen と同じ形) に戻す。

    Args:
        koma: マスごとの駒の番号 (バッチ, 81)。0 は駒なし。ピンされた駒は PACKED_PIN を足してある。
        hand: 持ち駒の枚数 (バッチ, 14)。
        check: 王手をかけている駒の数 (バッチ, 2)。
        danger: 利きの数 (バッチ, 162)。

    Returns:
        (バッチ, 9, 9, 46) の入力。
    """
    size = tf.shape(koma)[0]
    koma, checks = base.check_planes(tf.cast(koma, tf.int32), check)
    x = tf.one_hot(koma, base.KOMA_KINDS + 1)[:, :, 1:]
    hands = tf.cast(hand, tf.float32) / tf.constant(base.HAND_MAX, tf.float32)
    hands = tf.tile(hands[:, None, :], [1, 81, 1])
    dangers = tf.reshape(tf.gather(base.DANGER_TABLE, tf.cast(danger, tf.int32)), [size, 81, 2])
    return tf.reshape(tf.concat([x, hands, checks, dangers], -1), [size, 9, 9, base.INPUT_CHANNELS])


def check_format(bin_dir: str) -> None:
    """学習データの 1 局面の形が、このスクリプトで読む形と同じか確かめる (違うまま読むと、中身がずれる)。

    Args:
        bin_dir: 学習データのフォルダ。

    Raises:
        ValueError: 形が違う、または形が分からない場合。
    """
    path = pathlib.Path(bin_dir, FORMAT_NAME)
    text = path.read_text(encoding="utf-8").strip() if path.exists() else "(none)"
    if text != FORMAT_TEXT:
        raise ValueError(f"Run A008 again: {path}, expected '{FORMAT_TEXT}', got '{text}'")


def build_policy(value_model: models.Model) -> tuple[models.Model, models.Model]:
    """勝率の model を、下の部分と Policy の部分に分ける。

    Args:
        value_model: 勝率の model (A002 か A003 で作ったもの)。重みを変えないように、全部の層を学習しない設定にする。

    Returns:
        (入力から [勝率, 途中の特徴] を求める model, 途中の特徴から Policy を求める model)。
        Policy の部分の上の残差ブロックの重みは、勝率の model と同じ値で始まる。

    Raises:
        ValueError: 知らない構造の model の場合。
    """
    value_heads = [layer for layer in value_model.layers if isinstance(layer, layers.Conv2D)
                   and layer.kernel_size == (1, 1) and layer.filters == base.VALUE_HEAD_CHANNELS]
    # 残差ブロックの最後の足し算 (Transformer の足し算は (バッチ, 81, チャネル) なので入らない)
    adds = [layer for layer in value_model.layers if isinstance(layer, layers.Add) and len(layer.output.shape) == 4]
    if len(value_heads) != 1 or len(adds) <= POLICY_BLOCKS:
        raise ValueError(f"Unknown model structure: value heads={len(value_heads)}, blocks={len(adds)}")
    last = adds[-POLICY_BLOCKS - 1].output
    middle = [layer for layer in value_model.layers if isinstance(layer, layers.ReLU) and layer.input is last]
    if len(middle) != 1:
        raise ValueError(f"Unknown model structure: ReLU after the block={len(middle)}")
    value_model.trainable = False
    lower = models.Model(value_model.input, [value_model.output, middle[0].output])
    #
    upper = models.Model(middle[0].output, value_heads[0].input)
    top = models.clone_model(upper)
    top.set_weights(upper.get_weights())
    for layer in top.layers:
        layer.trainable = True
    top.trainable = True
    #
    inputs = tf.keras.Input(middle[0].output.shape[1:], dtype=middle[0].output.dtype)
    x = layers.Conv2D(POLICY_FILTERS, 3, padding='same', use_bias=False, kernel_initializer='he_normal')(top(inputs))
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    x = layers.Flatten()(layers.Conv2D(MOVE_KINDS, 1)(x))
    return lower, models.Model(inputs, layers.Activation('linear', dtype='float32')(x))


def learning_rate(step: int, steps: int) -> float:
    """学習率。最初の 1 割 (多くても 500 回) で上げて、cos の形で 1/100 まで下げる。

    Args:
        step: 何回目の更新か (1 から)。
        steps: 更新の回数。

    Returns:
        学習率。
    """
    warm = max(1, min(500, steps // 10))
    cosine = 0.5 * (1 + math.cos(math.pi * min(step / steps, 1)))
    return LEARNING_RATE * min(step / warm, 1) * (0.01 + 0.99 * cosine)


def legal_rank(logits: np.ndarray, move: np.ndarray, legal: np.ndarray) -> np.ndarray:
    """手本の手が、合法手の中で何番目の候補かを求める。

    Args:
        logits: Policy の値 (局面数, 2187)。
        move: 手本の手の番号 (局面数,)。
        legal: 合法手の番号 (局面数, 600)。余りは -1。

    Returns:
        順位 (1 から)。
    """
    legal = legal.astype(np.int64)
    scores = np.where(legal >= 0, np.take_along_axis(logits, np.maximum(legal, 0), 1), -np.inf)
    answer = np.take_along_axis(logits, move.astype(np.int64)[:, None], 1)
    return 1 + (scores > answer).sum(1)


def evaluate(lower: models.Model, head: models.Model, val: np.ndarray) -> dict:
    """確認用の局面で、手本の手が何番目の候補に入るかを調べる。

    Args:
        lower: 下の部分。
        head: Policy の部分。
        val: 確認用の局面 (VAL_DTYPE)。

    Returns:
        上位 1、3、20 手に入った割合 (%) と、中盤 (31～60 手目) で 1 番目だった割合 (%)。
    """
    ranks = []
    for i in range(0, len(val), 2048):
        rows = val[i:i + 2048]
        logits = head(lower(decode(rows["koma"], rows["hand"], rows["check"], rows["danger"]), training=False)[1], training=False)
        ranks.append(legal_rank(logits.numpy(), rows["move"], rows["legal"]))
    rank = np.concatenate(ranks)
    middle = rank[(30 <= val["turn"]) & (val["turn"] < 60)]
    result = {f"top{n}": 100 * float(np.mean(rank <= n)) for n in (1, 3, 20)}
    result["top1_middle"] = 100 * float(np.mean(middle == 1)) if len(middle) else 0.0
    return result


def train(lower: models.Model, head: models.Model, data: np.ndarray, epochs: float = EPOCHS,
          batch_size: int = BATCH_SIZE) -> None:
    """Policy の部分だけを学習する。

    Args:
        lower: 下の部分 (重みは変えない)。
        head: Policy の部分。
        data: 学習用の局面 (TRAIN_DTYPE)。
        epochs: 局面を何回ずつ使うか。
        batch_size: 1 回の更新で使う局面数。

    Raises:
        ValueError: 局面が足りない場合。
    """
    steps = int(len(data) // batch_size * epochs)
    if steps <= 0:
        raise ValueError(f"Not enough policy data: {len(data)}")
    optimizer = tf.keras.optimizers.AdamW(LEARNING_RATE, weight_decay=WEIGHT_DECAY)
    if tf.keras.mixed_precision.global_policy().name == 'mixed_float16':
        optimizer = tf.keras.mixed_precision.LossScaleOptimizer(optimizer)
    optimizer.build(head.trainable_variables)
    rate = tf.Variable(0.0, trainable=False)

    @tf.function(jit_compile=True)
    def update(koma, hand, check, danger, move):
        feature = lower(decode(koma, hand, check, danger), training=False)[1]
        with tf.GradientTape() as tape:
            logits = head(feature, training=True)
            loss = tf.reduce_mean(tf.nn.sparse_softmax_cross_entropy_with_logits(tf.cast(move, tf.int32), logits))
            scaled = optimizer.scale_loss(loss)
        optimizer.learning_rate.assign(rate)
        optimizer.apply_gradients(zip(tape.gradient(scaled, head.trainable_variables), head.trainable_variables))
        return loss

    rng = np.random.default_rng(1)
    order = rng.permutation(len(data))
    offset = 0
    losses = []
    started = time.time()
    for step in range(1, steps + 1):
        if len(order) < offset + batch_size:
            order = rng.permutation(len(data))
            offset = 0
        rows = data[order[offset:offset + batch_size]]
        offset += batch_size
        rate.assign(learning_rate(step, steps))
        losses.append(update(rows["koma"], rows["hand"], rows["check"], rows["danger"], rows["move"]))
        if step % 500 == 0 or step == steps:
            print(f"policy {step}/{steps} loss={float(np.mean([v.numpy() for v in losses])):.4f} "
                  f"{time.time() - started:.0f}s", flush=True)
            losses = []


def save_play_model(lower: models.Model, head: models.Model, path: str, channel_max: int) -> None:
    """PC の対局用に、勝率と Policy の両方を出力する SavedModel を保存する。

    Policy は、入力の先頭の POLICY_ROWS 局面だけ計算する (探索で Policy が要るのは、展開する局面だけのため)。

    Args:
        lower: 下の部分。
        head: Policy の部分。
        path: 保存先のフォルダ。
        channel_max: 入力のチャネル数。
    """
    signature = [tf.TensorSpec([None, 9, 9, channel_max], tf.float32, name="x")]

    @tf.function(input_signature=signature)
    def call(x):
        value, feature = lower(x, training=False)
        return tf.cast(value, tf.float32), tf.cast(head(feature[:POLICY_ROWS], training=False), tf.float32)

    # 変数を定数に固める (Java から読むと変数が CPU に置かれ、GPU で遅くなるため)
    frozen = convert_variables_to_constants_v2(call.get_concrete_function())

    class PlayModel(tf.Module):
        """定数に固めた関数を持つ module。"""

        @tf.function(input_signature=signature)
        def serve(self, x):
            """勝率と Policy を求める。"""
            value, policy = frozen(x)
            return {"value": value, "policy": policy}

    module = PlayModel()
    module.frozen = frozen
    base.save_atomic(path, lambda name: tf.saved_model.save(module, name, signatures=module.serve))
    print(f"Saved play model to {path}")


def convert_policy(value_model: models.Model, head: models.Model, path: str, build_fn, channel_max: int,
                   batch_size: int = base.INFERENCE_BATCH_SIZE) -> None:
    """Android 用に、勝率と Policy を一緒に出力する tflite を作る (float32 の model に作り直してから変換する)。

    勝率の model と分けると、下の部分の同じ計算を 2 回することになるので、1 つにまとめる。
    2 つの出力の順番は決まっていないので、使う側は大きさで見分ける。

    Args:
        value_model: 勝率の model。
        head: 学習した Policy の部分。
        path: 保存先。
        build_fn: 勝率の model を作る関数。
        channel_max: 入力のチャネル数。
        batch_size: 1 回に受け取る局面の数。
    """
    shape = (9, 9, channel_max)
    old = tf.keras.mixed_precision.global_policy()
    tf.keras.mixed_precision.set_global_policy('float32')
    try:
        lower32, head32 = build_policy(base.rebuild_with_policy(value_model, 'float32', shape, build_fn))
        head32.set_weights(head.get_weights())
        full = models.Model(lower32.input, [lower32.output[0], head32(lower32.output[1])])
        base.convert_to_tflite(base.fixed_batch_model(full, shape, batch_size), path)
    finally:
        tf.keras.mixed_precision.set_global_policy(old)


def is_up_to_date(outputs: list[str], sources: list[str]) -> bool:
    """作るファイルが全部あり、最後に作るファイルが元のファイルのどれよりも古くないか。

    Args:
        outputs: 作るファイル (作る順)。
        sources: 元のファイル。

    Returns:
        作り直さなくてよいなら True。
    """
    if not all(os.path.exists(path) for path in outputs):
        return False
    return max(os.path.getmtime(path) for path in sources) <= os.path.getmtime(outputs[-1])


def main(epochs: float = EPOCHS, min_top1: float = MIN_TOP1) -> None:
    """Policy を学習し、対局用と Android 用の model を作る。

    Args:
        epochs: 学習用の局面を何回ずつ使うか。
        min_top1: 1 番目の候補が手本と一致した割合 (%) の下限。

    Raises:
        ValueError: 学習データが無い、または学習に失敗した (割合が下限より低い) 場合。
    """
    kind = base.model_kind()
    model_dir = base.model_dir_of(base.to_wsl_path(base.MODEL_DIR_PROP), kind)
    channel_max = int(base.get_prop("app.channel.max"))
    build_fn = {base.MODEL_KIND_RESNET: resnet.build_resnet_regression,
                base.MODEL_KIND_SE: se_attn.build_se_regression,
                base.MODEL_KIND_SE_ATTN: se_attn.build_se_attn_regression}[kind]
    source = f"{model_dir}/model.keras"
    saved_model, tflite, large, keras = (
        f"{model_dir}/{name}" for name in (SAVED_MODEL_NAME, TFLITE_NAME, LARGE_TFLITE_NAME, KERAS_NAME))
    bin_dir = f"{base.to_base_pass('app.db.all')}/{BIN_DIR}"
    train_files = sorted(glob.glob(f"{bin_dir}/train_*.bin"))
    val_files = sorted(glob.glob(f"{bin_dir}/val_*.bin"))
    if not os.path.exists(source) or not train_files or not val_files:
        raise ValueError(f"Run A007 and A008 first: {source}, {bin_dir}")
    if is_up_to_date([saved_model, tflite, large, keras], [source] + train_files + val_files):
        print(f"skipping policy training: {keras}")
        base.copy_to_assets([tflite, large])
        return
    #
    check_format(bin_dir)
    data = np.concatenate([np.fromfile(path, TRAIN_DTYPE) for path in train_files])
    val = np.concatenate([np.fromfile(path, VAL_DTYPE) for path in val_files])
    print(f"Policy records: train={len(data):,}, val={len(val):,}, model={source}", flush=True)
    if len(val) == 0:
        raise ValueError(f"No validation data: {bin_dir}")
    tf.keras.mixed_precision.set_global_policy('mixed_float16' if base.USE_MIXED_PRECISION else 'float32')
    value_model = tf.keras.models.load_model(source, compile=False, safe_mode=False)
    lower, head = build_policy(value_model)
    train(lower, head, data, epochs)
    result = evaluate(lower, head, val)
    print("Policy result (%): " + ", ".join(f"{k}={v:.1f}" for k, v in result.items()), flush=True)
    if result["top1"] < min_top1:
        raise ValueError(f"Policy training failed: top1={result['top1']:.1f}% (at least {min_top1}%)")
    #
    save_play_model(lower, head, saved_model, channel_max)
    convert_policy(value_model, head, tflite, build_fn, channel_max)
    convert_policy(value_model, head, large, build_fn, channel_max, LARGE_BATCH_SIZE)
    base.save_atomic(keras, head.save)
    base.copy_to_assets([tflite, large])


if __name__ == "__main__":
    main()
