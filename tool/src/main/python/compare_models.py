"""畳み込みの一部を軽くした model と Bottleneck の model (001)、今の model (003)、ResNet 系 (002) を、同じ条件で学習して比べる。

比べるもの:
  - 重みの数
  - 学習の速さ (局面/秒、GPU)
  - 同じ局面数を学習したあとの、推定用 (検証用) データの損失 (val_loss、mse、mae)
  - tflite (float32) にしたときの 1 局面あたりの推論時間 (PC の CPU、1 スレッドと 4 スレッド、
    1 局面ずつと INFERENCE_BATCH_SIZE 局面まとめて)

条件をそろえるため、どの model も
  - 乱数の種、データ、バッチの大きさ、学習する局面数 (--steps x 1024) を同じにする
  - 学習率は 1e-3 から cosine で下げる (短い学習でも最後まで下がりきるようにするため。
    001 の本番の学習 (ReduceLROnPlateau) とは違う)
  - 001 と同じ AdamW、BinaryCrossentropy、mixed_float16 で学習する

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python compare_models.py --steps 6000 --epochs 6
  wsl -e ../../../../.venv/bin/python compare_models.py --latency-only   # 学習せずに推論時間だけ測る

結果は app.db.eval のフォルダの下の compare に JSON で保存する。
"""
import argparse
import json
import os
import time

import numpy as np
import tensorflow as tf
from ai_edge_litert.interpreter import Interpreter

import A001_create as base
import A001_create_bottleneck as bottleneck
import A001_create_mobilenetv5 as mobilenet
import A002_create_resnet as resnet
import A003_create_resnet_se_attn as se_attn

BATCH_SIZE = 1024
SHUFFLE_BUFFER = 10000                  # A001_create.py の main() の buffer_size と同じ
TRAIN_CHUNK = base.TRAIN_CHUNK     # かたまりの局面数 (1 にすると 1 局面ずつ混ぜる)
REMAIN_RATE = base.REMAIN_RATE     # remain を使う割合 (A001_create.py と同じ)
VAL_TOTAL = 50_000  # 推定用に使う total の局面数 (remain は学習用と同じ割合になるように足す)


def model_configs():
    """比べる model の (名前, model を作る関数) の一覧。"""
    return [
        ("se_attn", se_attn.build_se_attn_regression),
        mobile_config(10),
        mobile_config(14),
        mobile_config(18),
        bottleneck_config(1, 14),
        bottleneck_config(2, 8),
        resnet_config(6, 64),
        resnet_config(10, 64),
        resnet_config(6, 96),
        resnet_config(10, 128),
    ]


def mobile_config(blocks: int):
    """畳み込みの一部を軽くした model の (名前, model を作る関数)。"""
    def build_fn(input_shape, num_classes):
        return mobilenet.build_mobile_net_v5_regression(input_shape, num_classes, blocks=blocks)
    return (f"mobile{blocks}", build_fn)


def bottleneck_config(convs: int, blocks: int):
    """Bottleneck の model の (名前, model を作る関数)。"""
    def build_fn(input_shape, num_classes):
        return bottleneck.build_bottleneck_regression(input_shape, num_classes, convs=convs, blocks=blocks)
    return (f"bottleneck{convs}x{blocks}", build_fn)


def resnet_config(blocks: int, filters: int):
    """ResNet 系の model の (名前, model を作る関数)。"""
    def build_fn(input_shape, num_classes):
        return resnet.build_resnet_regression(input_shape, num_classes, blocks=blocks, filters=filters)
    return (f"resnet{blocks}x{filters}", build_fn)


def build_datasets(channel_max: int):
    """001 の main() と同じ混ぜ方で、学習用と推定用の dataset を作る。"""
    count_total = base.load_count("app.db.total", channel_max)
    count_remain = base.load_count("app.db.remain", channel_max)
    record_bytes = count_total["record_bytes"]
    parse_batch = base.make_parse_batch(channel_max)
    train_total = count_total["train"]
    train_remain = count_remain["train"]
    rate = train_total / (train_total + train_remain * REMAIN_RATE)
    #
    # 推定用: 毎回同じ局面 (シャッフルしない)
    val_remain = int(VAL_TOTAL * (1 - rate) / rate)
    val = base.record_dataset("app.db.total", base.SPLIT_VALIDATION, record_bytes).take(VAL_TOTAL)
    val = val.concatenate(
        base.record_dataset("app.db.remain", base.SPLIT_VALIDATION, record_bytes).take(val_remain))
    val = val.batch(BATCH_SIZE).map(parse_batch).cache().prefetch(tf.data.AUTOTUNE)
    #
    # 学習用: 001 と同じ (TRAIN_CHUNK 局面のかたまりで混ぜる)
    train = base.training_dataset(
        ["app.db.total", "app.db.remain"], [rate, 1 - rate],
        record_bytes, BATCH_SIZE, SHUFFLE_BUFFER, parse_batch, chunk=TRAIN_CHUNK)
    print(f"Validation: total={VAL_TOTAL:,}, remain={val_remain:,} (total ratio {rate:.3f})")
    return train, val


class ThroughputCallback(tf.keras.callbacks.Callback):
    """epoch ごとの学習時間を記録する (推定用データの評価の時間は含めない)。"""

    def __init__(self):
        super().__init__()
        self.train_seconds = []
        self._start = None

    def on_epoch_begin(self, epoch, logs=None):
        self._start = time.perf_counter()

    def on_test_begin(self, logs=None):
        if self._start is not None:
            self.train_seconds.append(time.perf_counter() - self._start)
            self._start = None


def convert_float32(model, build_fn, input_shape, out_dir, name):
    """float32 の model に作り直して、1 局面ずつと INFERENCE_BATCH_SIZE 局面まとめての tflite を作る。"""
    float_model = base.rebuild_with_policy(model, 'float32', input_shape, build_fn)
    old = tf.keras.mixed_precision.global_policy()
    tf.keras.mixed_precision.set_global_policy('float32')
    try:
        single = os.path.join(out_dir, f"{name}.tflite")
        base.convert_to_tflite(float_model, single)
        fixed_input = tf.keras.Input(shape=input_shape, batch_size=base.INFERENCE_BATCH_SIZE,
                                     dtype=tf.float32)
        batch_model = tf.keras.Model(inputs=fixed_input, outputs=float_model(fixed_input))
        batch = os.path.join(out_dir, f"{name}_batch.tflite")
        base.convert_to_tflite(batch_model, batch)
    finally:
        tf.keras.mixed_precision.set_global_policy(old)
    return single, batch


def tflite_latency_us(path: str, threads: int, runs: int = 1500) -> float:
    """tflite の 1 回の推論時間の中央値 (マイクロ秒)。"""
    interpreter = Interpreter(model_path=path, num_threads=threads)
    interpreter.allocate_tensors()
    inp = interpreter.get_input_details()[0]
    rng = np.random.default_rng(0)
    data = (rng.random(inp["shape"]) < 0.1).astype(np.float32)
    for _ in range(100):
        interpreter.set_tensor(inp["index"], data)
        interpreter.invoke()
    times = []
    for _ in range(runs):
        start = time.perf_counter()
        interpreter.set_tensor(inp["index"], data)
        interpreter.invoke()
        times.append(time.perf_counter() - start)
    return float(np.median(times) * 1e6)


def measure_latency(single: str, batch: str) -> dict:
    """1 局面あたりの推論時間 (マイクロ秒) を測る。"""
    n = base.INFERENCE_BATCH_SIZE
    result = {}
    for threads in (1, 4):
        result[f"single_t{threads}_us"] = tflite_latency_us(single, threads)
        result[f"batch{n}_t{threads}_us_per_pos"] = tflite_latency_us(batch, threads, runs=500) / n
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--steps", type=int, default=6000, help="1 つの model で学習するバッチの数 (全 epoch の合計)")
    parser.add_argument("--epochs", type=int, default=6, help="推定用データで評価する回数")
    parser.add_argument("--latency-only", action="store_true", help="学習せずに重みの数と推論時間だけ測る")
    parser.add_argument("--only", default=None, help="この名前の model だけ比べる (カンマ区切り)")
    args = parser.parse_args()
    #
    channel_max = int(base.get_prop("app.channel.max"))
    input_shape = (9, 9, channel_max)
    out_dir = os.path.join(base.to_base_pass("app.db.eval"), "compare")
    os.makedirs(out_dir, exist_ok=True)
    configs = model_configs()
    if args.only:
        names = args.only.split(",")
        configs = [c for c in configs if c[0] in names]
    #
    train = val = None
    if not args.latency_only:
        train, val = build_datasets(channel_max)
    #
    results = []
    for name, build_fn in configs:
        print(f"===== {name} =====")
        tf.keras.backend.clear_session()
        tf.keras.utils.set_random_seed(0)
        tf.keras.mixed_precision.set_global_policy('mixed_float16')
        model = build_fn(input_shape=input_shape, num_classes=1)
        result = {"name": name, "params": int(model.count_params())}
        if not args.latency_only:
            steps_per_epoch = args.steps // args.epochs
            schedule = tf.keras.optimizers.schedules.CosineDecay(
                1e-3, decay_steps=steps_per_epoch * args.epochs, alpha=1e-3)
            optimizer = tf.keras.optimizers.AdamW(learning_rate=schedule, weight_decay=1e-3)
            optimizer.exclude_from_weight_decay(var_names=["gamma", "beta", "bias"])
            model.compile(optimizer=optimizer, loss=tf.keras.losses.BinaryCrossentropy(),
                          weighted_metrics=['mse', 'mae'])
            throughput = ThroughputCallback()
            history = model.fit(train, validation_data=val, epochs=args.epochs,
                                steps_per_epoch=steps_per_epoch, callbacks=[throughput], verbose=2)
            # 最初の epoch はコンパイルの時間を含むので除く
            secs = throughput.train_seconds[1:] or throughput.train_seconds
            result["train_pos_per_sec"] = steps_per_epoch * BATCH_SIZE * len(secs) / sum(secs)
            result["history"] = {k: [float(v) for v in vs] for k, vs in history.history.items()}
            result["val_loss"] = result["history"]["val_loss"][-1]
            result["val_mse"] = result["history"]["val_mse"][-1]
            result["val_mae"] = result["history"]["val_mae"][-1]
        single, batch = convert_float32(model, build_fn, input_shape, out_dir, name)
        result.update(measure_latency(single, batch))
        print(json.dumps({k: v for k, v in result.items() if k != "history"}, ensure_ascii=False))
        results.append(result)
    #
    out = os.path.join(out_dir, "latency.json" if args.latency_only else "compare.json")
    with open(out, "w") as f:
        json.dump(results, f, indent=1, ensure_ascii=False)
    print(f"Saved results to {out}")
    #
    # 表にまとめる
    print()
    print(f"{'name':<14}{'params':>10}{'val_loss':>10}{'val_mae':>9}{'pos/s':>9}"
          f"{'1x t1 us':>10}{'1x t4 us':>10}{'b8 t1 us':>10}{'b8 t4 us':>10}")
    for r in results:
        print(f"{r['name']:<14}{r['params']:>10,}{r.get('val_loss', float('nan')):>10.5f}"
              f"{r.get('val_mae', float('nan')):>9.5f}{r.get('train_pos_per_sec', float('nan')):>9.0f}"
              f"{r['single_t1_us']:>10.1f}{r['single_t4_us']:>10.1f}"
              f"{r['batch8_t1_us_per_pos']:>10.1f}{r['batch8_t4_us_per_pos']:>10.1f}")


if __name__ == "__main__":
    main()
