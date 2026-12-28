"""remain (1 局だけに出た局面) の割合などを変えた案を、最初から同じ条件で学習して比べる。

学習の条件 (種、バッチ、AdamW、cosine、mixed_float16、BinaryCrossentropy) は compare_models.py と同じ。
案ごとに変えるのは学習データの混ぜ方だけで、検証用データ (eval_sections.py) と、その教師信号は全案で同じ。

  r05, r10, r20 : REMAIN_RATE = 0.05、0.1、0.2
  tac           : r05 に、remain の取り合いの局面を r05 の remain と同じ数だけ足す (total の割合は r10 と同じ)
  pol           : r05 と同じ混ぜ方で、指し手の確率 (policy) も学習する (勝率の出力は 1 つ目の出力のまま)

GPU のメモリを確実に返すため、1 回の実行で 1 つの案だけ学習する:
  wsl -e .venv/bin/python tool/src/main/python/compare_remain.py --arm r05 --seed 0 --steps 8000
  wsl -e .venv/bin/python tool/src/main/python/compare_remain.py --tactical   # tac 用の局面を集める (先に 1 回)
"""
import argparse
import glob
import gzip
import json
import os
import time
from concurrent.futures import ProcessPoolExecutor

import numpy as np

import board_sections
import eval_sections as ev

RECORD, SIDE, MOVES = ev.RECORD, 16, 9 * 9 * 27
POLICY_WEIGHT = 0.2
TAC_DIR = f"{ev.WORK_DIR}/tactical"
TAC_FILES = 40
RATES = {"r05": 0.05, "r10": 0.1, "r20": 0.2, "tac": 0.05, "pol": 0.05}


def _collect(path):
    """remain の 1 ファイルから、取り合いの局面だけを別のフォルダに書く。"""
    out, n = f"{TAC_DIR}/{os.path.basename(path)}", 0
    with gzip.open(path) as f, gzip.open(out + ".tmp", "wb", compresslevel=1) as g:
        while data := f.read(RECORD * 2048):
            raw = np.frombuffer(data, np.uint8).reshape(-1, RECORD)
            x = np.frombuffer(raw[:, :ev.INPUT].tobytes(), "<f2").reshape(-1, 9, 9, 44)
            keep = raw[board_sections.is_contested(x)]
            g.write(keep.tobytes())
            n += len(keep)
    os.replace(out + ".tmp", out)
    return n


def make_dataset(arm):
    """案の混ぜ方の学習用 dataset。"""
    import tensorflow as tf

    import A001_create as base
    import compare_models as cm
    total = sorted(glob.glob(f"{ev.RESULT_DIR}/bin_mytable_total/train_*.gz"))
    remain = sorted(glob.glob(f"{ev.RESULT_DIR}/bin_mytable_remain/train_*.gz"))
    n_total = json.load(open(f"{ev.RESULT_DIR}/bin_mytable_total/count.json"))["train"]
    n_remain = json.load(open(f"{ev.RESULT_DIR}/bin_mytable_remain/count.json"))["train"] * RATES[arm]
    sources = [(total, n_total), (remain, n_remain)]
    if arm == "tac":
        sources.append((sorted(glob.glob(f"{TAC_DIR}/train_*.gz")), n_remain))
    policy = arm == "pol"

    def pol_name(f):
        return f.replace(ev.RESULT_DIR, f"{ev.WORK_DIR}/policy").replace(".gz", ".pol")
    if policy:  # policy の教師データを作ったファイルだけを使う
        sources = [([f for f in files if os.path.exists(pol_name(f))], n) for files, n in sources]

    def read(f, p):
        ds = tf.data.FixedLengthRecordDataset(f, RECORD, compression_type="GZIP", buffer_size=1 << 20)
        if policy:
            ds = tf.data.Dataset.zip(ds, tf.data.FixedLengthRecordDataset(p, SIDE, buffer_size=1 << 18))
            ds = ds.map(lambda a, b: a + b)
        return ds
    sets = []
    for files, _ in sources:
        ds = tf.data.Dataset.from_tensor_slices((files, [pol_name(f) for f in files]))
        ds = ds.shuffle(len(files), reshuffle_each_iteration=True)
        ds = ds.interleave(read, cycle_length=base.INTERLEAVE_FILES, num_parallel_calls=tf.data.AUTOTUNE,
                           deterministic=False)
        sets.append(ds.shuffle(cm.SHUFFLE_BUFFER, reshuffle_each_iteration=True).repeat())
    weights = np.array([n for _, n in sources], float)
    weights /= weights.sum()
    print(arm, [(len(f), round(w, 3)) for (f, _), w in zip(sources, weights)])
    ds = tf.data.Dataset.sample_from_datasets(sets, weights=list(weights), stop_on_empty_dataset=False)
    parse = base.make_parse_batch(44)

    def parse_all(raw):
        x, y, w = parse(raw)
        if not policy:
            return x, y, w
        idx = tf.cast(tf.io.decode_raw(tf.strings.substr(raw, RECORD, SIDE), tf.uint16), tf.int32)
        idx = tf.reshape(idx, (-1, 4, 2))[..., 0]
        prob = tf.cast(tf.io.decode_raw(tf.strings.substr(raw, RECORD, SIDE), tf.float16), tf.float32)
        prob = tf.reshape(prob, (-1, 4, 2))[..., 1]
        prob = tf.where(idx == 65535, 0.0, prob)
        target = tf.reduce_sum(tf.one_hot(tf.minimum(idx, MOVES - 1), MOVES) * prob[..., None], axis=1)
        has = tf.cast(tf.reduce_sum(prob, axis=1) > 0.5, tf.float32)
        return x, (y, target), (w, has)
    ds = ds.batch(cm.BATCH_SIZE, drop_remainder=True).map(
        parse_all, num_parallel_calls=tf.data.AUTOTUNE).prefetch(4)
    options = tf.data.Options()
    options.autotune.ram_budget = 1 << 30  # 先読みに使うメモリの上限 (メモリ不足で止まったため。混ぜ方は変わらない)
    return ds.with_options(options)


def build_policy_model(input_shape, num_classes):
    """今の ResNet に policy の出力を足す。1 つ目の出力 (勝率) は今と同じ形。"""
    import tensorflow as tf
    from tensorflow.keras import layers

    import A002_create_resnet as resnet
    model = resnet.build_resnet_regression(input_shape, num_classes)
    trunk = [v for v in model.layers if isinstance(v, layers.ReLU)][-1].output  # 最後の残差ブロックの出力
    x = layers.Conv2D(32, 1, use_bias=False, kernel_initializer="he_normal")(trunk)
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    x = layers.Conv2D(27, 1, dtype="float32")(x)
    x = layers.Reshape((MOVES,), dtype="float32", name="policy")(x)  # softmax の前の値
    return tf.keras.Model(model.inputs, [model.output, x])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--arm", choices=list(RATES))
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--steps", type=int, default=8000)
    parser.add_argument("--tactical", action="store_true")
    args = parser.parse_args()
    if args.tactical:
        os.makedirs(TAC_DIR, exist_ok=True)
        files = sorted(glob.glob(f"{ev.RESULT_DIR}/bin_mytable_remain/train_*.gz"))[:TAC_FILES]
        files = [f for f in files if not os.path.exists(f"{TAC_DIR}/{os.path.basename(f)}")]
        with ProcessPoolExecutor(8) as ex:
            print("Exchange positions:", sum(ex.map(_collect, files)))
        return
    out = f"{ev.WORK_DIR}/models/{args.arm}_s{args.seed}_{args.steps}"
    if os.path.exists(f"{out}/done.json"):
        return
    os.makedirs(out, exist_ok=True)
    import tensorflow as tf

    import A002_create_resnet as resnet
    import compare_models as cm
    for gpu in tf.config.list_physical_devices("GPU"):
        tf.config.experimental.set_memory_growth(gpu, True)
    tf.keras.utils.set_random_seed(args.seed)
    tf.keras.mixed_precision.set_global_policy("mixed_float16")
    policy = args.arm == "pol"
    model = (build_policy_model if policy else resnet.build_resnet_regression)((9, 9, 44), 1)
    schedule = tf.keras.optimizers.schedules.CosineDecay(1e-3, decay_steps=args.steps, alpha=1e-3)
    opt = tf.keras.optimizers.AdamW(learning_rate=schedule, weight_decay=1e-3)
    opt.exclude_from_weight_decay(var_names=["gamma", "beta", "bias"])
    value_loss = tf.keras.losses.BinaryCrossentropy()
    if policy:
        model.compile(optimizer=opt, loss=[value_loss, tf.keras.losses.CategoricalCrossentropy(from_logits=True)],
                      loss_weights=[1.0, POLICY_WEIGHT])
    else:
        model.compile(optimizer=opt, loss=value_loss)
    start = time.time()
    hist = model.fit(make_dataset(args.arm), epochs=4, steps_per_epoch=args.steps // 4, verbose=2)
    sec = time.time() - start
    model.save(f"{out}/model.keras")
    for name in ("total", "remain", "holdout"):
        np.save(f"{out}/{name}.npy", ev.predict(model, name))
    json.dump({"sec": sec, "pos_per_sec": args.steps * cm.BATCH_SIZE / sec,
               "history": {k: [float(x) for x in v] for k, v in hist.history.items()}}, open(f"{out}/done.json", "w"))
    print(f"{args.arm} seed={args.seed} {sec:.0f} sec")


if __name__ == "__main__":
    main()
