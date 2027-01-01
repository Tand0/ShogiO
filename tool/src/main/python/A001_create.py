"""勝率を推定する model の学習と、Android 用の tflite への変換の共通処理。

model の構造だけが違う A001_create_mobilenetv5.py (MobileNet 系) と A002_create_resnet.py (ResNet 系) から使う。
  - config.properties の読み込みと、パスの変換 (以前の prop.py)
  - A006DBWrite が書いた固定長レコードの読み込み (tf.data)
  - value head (両方の model で同じ出力層)
  - 学習、保存、tflite への変換、動作確認 (main())

このファイルを実行すると、config.properties の app.model.kind で選んだ model を学習する
(resnet: A002_create_resnet.py、se と se_attn: A003_create_resnet_se_attn.py。設定が無い場合は resnet)。

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A001_create.py
"""
import filecmp
import glob
import json
import os
import pathlib
import re
import shutil
import time
from collections.abc import Callable
from datetime import datetime
from datetime import timedelta
from pathlib import Path

import matplotlib.pyplot as plt
import numpy as np
import tensorflow as tf
from ai_edge_litert.interpreter import Interpreter
from jproperties import Properties
from tensorflow.keras import layers
from tensorflow.keras import models

# ---------------------------------------------------------------- config.properties (以前の prop.py)

# 設定ファイル。以前はカレントフォルダ (tool/src/main/python) からの相対パスだったが、
# どこから実行しても読めるように、このファイルの場所を基準にする
CONFIG_FILE = str(Path(__file__).resolve().parents[4] / "app" / "src" / "main" / "assets" / "config.properties")

# app の assets フォルダ (学習した model.tflite と model_batch.tflite を最後にここへコピーする)
ASSETS_DIR = str(Path(CONFIG_FILE).parent)

configs = None


def get_prop(property_name):
    """ プロパティを取得する """
    global configs
    if configs is None:
        configs = Properties()
        with open(CONFIG_FILE, "rb") as config_file:
            configs.load(config_file)
    result = configs.get(property_name)
    if result is None:
        return None
    return configs.get(property_name).data


def to_wsl_path(property_name):
    """ プロパティを取得し d:// を /mnt/c/ に変換する """
    win_path = get_prop(property_name)
    # 最初にある「ドライブレター + : + スラッシュ/バックスラッシュ（1つ以上）」を「/mnt/小文字ドライブレター/」に置換
    linux_path = re.sub(r'^([a-zA-Z]):[/\\]+', lambda m: f"/mnt/{m.group(1).lower()}/", win_path)

    # 残りのバックスラッシュ（\）をすべてスラッシュ（/）に統一
    return linux_path.replace('\\', '/')


# 学習する model の種類を決める設定 (config.properties)。無い場合は MODEL_KIND_RESNET
MODEL_KIND_PROP = "app.model.kind"

# model の種類
MODEL_KIND_RESNET = "resnet"      # 今の ResNet (A002_create_resnet.py)
MODEL_KIND_SE = "se"              # SE 付きの ResNet (A003_create_resnet_se_attn.py)
MODEL_KIND_SE_ATTN = "se_attn"    # SE 付きの ResNet + Transformer (A003_create_resnet_se_attn.py)
MODEL_KINDS = (MODEL_KIND_RESNET, MODEL_KIND_SE, MODEL_KIND_SE_ATTN)

# 学習した model の置き場の設定 (config.properties)
MODEL_DIR_PROP = "app.model.dir"


def model_kind() -> str:
    """config.properties の app.model.kind (学習する model の種類) を返す。

    Returns:
        MODEL_KINDS のどれか。設定が無い、または空の場合は MODEL_KIND_RESNET。

    Raises:
        ValueError: 知らない種類の場合。
    """
    kind = (get_prop(MODEL_KIND_PROP) or "").strip() or MODEL_KIND_RESNET
    if kind not in MODEL_KINDS:
        raise ValueError(f"{MODEL_KIND_PROP} must be one of {MODEL_KINDS}: {kind}")
    return kind


def model_dir_of(base_dir: str, kind: str) -> str:
    """model の種類ごとの置き場を求める (Java の TFLiteManagerLinux.modelRootDirOf() と同じ決まり)。

    resnet は app.model.dir そのもの、ほかは app.model.dir の横の「名前 + _ + 種類」
    (例: E:/assets/result/resnet_se_attn)。種類ごとに分けるのは、構造の違う model.keras の続きから学習しないため。

    Args:
        base_dir: app.model.dir の値 (WSL のパス)。
        kind: model の種類。

    Returns:
        model の置き場。
    """
    if kind == MODEL_KIND_RESNET:
        return base_dir
    return base_dir.rstrip("/\\") + "_" + kind


def to_bin_pass(property_name):
    """ DB用ファイル名をbin用のファイル名に変換する """
    parent = to_base_pass(property_name)
    return f"{parent}/bin_{Path(to_wsl_path(property_name)).stem}"


def to_dataset_pass(property_name):
    """ DB用ファイル名をdataset用のファイル名に変換する """
    parent = to_base_pass(property_name)
    return f"{parent}/dataset_{Path(to_wsl_path(property_name)).stem}"


def to_base_pass(property_name):
    """ ファイルから親のフォルダだけ取り出す """
    return f"{Path(to_wsl_path(property_name)).parent}"


# ---------------------------------------------------------------- 学習データ (A006DBWrite の固定長レコード)

# A006DBWrite が出力するファイル (bin_元の名前 フォルダの中)
#   train_0000000.gz ... : 学習用の局面
#   val_0000000.gz ...   : 推定用 (検証用) の局面 (Java 側で局面のキーのハッシュ値で約 5% を選んである)
#   count.json           : レコードの大きさ、チャネル数、件数
# 1 レコード (1 局面) は little endian で、入力 (uint8 が INPUT_BYTES 個)、教師信号 (float32)、学習の重み (float32) の順
#   入力は、駒の番号 (81 個)、持ち駒の枚数 (14 個)、王手の数 (2 個)、利きの数 (81 x 2 個) に詰めてある (A006DBWrite のクラスの説明を参照)。
#   make_parse_batch() で model の入力 (9 x 9 x 46) に戻す
SPLIT_TRAINING = "train"  # 学習用
SPLIT_VALIDATION = "val"  # 推定用 (検証用)
SPLIT_ALL = "all"         # 両方
COUNT_FILE = "count.json"

# レコードの入力の型 (A006DBWrite.INPUT_DTYPE と同じ)
INPUT_DTYPE = "uint8"

# 駒の種類の数 (先手と後手。0 は駒なしで、これとは別)
KOMA_KINDS = 28

# 持ち駒の最大枚数 (歩、香、桂、銀、金、角、飛。先手と後手。InputGen が割っている数)
HAND_MAX = [18, 4, 4, 4, 4, 2, 2] * 2

# 1 つのマスに効く駒の数の上限 (これより大きい値は無い)
DANGER_MAX = 18

# 利きの数から、入力の値への変換表 (Java で float16 に丸めて書いていたときと同じ値)
DANGER_TABLE = (np.arange(DANGER_MAX + 1, dtype=np.float32) * np.float32(0.1)).astype(np.float16).astype(np.float32)

# 入力の大きさ (バイト。A006DBWrite.INPUT_BYTES と同じ) と、戻した後のチャネル数 (InputGen.MAX_CHANNEL と同じ)
INPUT_BYTES = 81 + len(HAND_MAX) + 2 + 81 * 2
INPUT_CHANNELS = KOMA_KINDS + len(HAND_MAX) + 2 + 2

# ピンされた駒の番号に足してある値 (InputGen.PACKED_PIN と同じ)
PACKED_PIN = 32


def check_planes(koma: tf.Tensor, check: tf.Tensor) -> tuple[tf.Tensor, tf.Tensor]:
    """駒の番号からピンの印を外し、王手の 2 チャネルを作る。

    Args:
        koma: ピンの印の付いた駒の番号 (バッチ, 81)。int32。
        check: 王手をかけている駒の数 (バッチ, 2)。先手の玉、後手の玉の順。int32。

    Returns:
        (印を外した駒の番号 (バッチ, 81), 王手のチャネル (バッチ, 81, 2) の float32)。
        王手のチャネルは、全てのマスに 数 x 0.5 を入れ、ピンされた駒のマスには 0.25 を足す。
    """
    pin = tf.cast(koma // PACKED_PIN, tf.float32)
    koma = koma % PACKED_PIN
    sente = tf.cast(koma <= KOMA_KINDS // 2, tf.float32)  # 駒なしのマスは pin が 0 なので、どちらでもよい
    pins = tf.stack([pin * sente, pin * (1.0 - sente)], axis=2) * 0.25
    return koma, tf.cast(check, tf.float32)[:, None, :] * 0.5 + pins

# FixedLengthRecordDataset の読み込みバッファ (バイト)
RECORD_READ_BUFFER = 1024 * 1024

# 同時に読むファイル数の上限
INTERLEAVE_FILES = 8

# 学習用の dataset で、まとめて混ぜる局面数 (かたまりの大きさ)。1 の場合は 1 局面ずつ混ぜる。
# 1 より大きくすると、ファイルの中で続いている TRAIN_CHUNK 局面をかたまりにしてから混ぜるので読み込みが速い
# (2026-12-12 の計測: 1 で 7.0 万局面/秒、8 で 20.4 万、32 で 32.8 万)。
# ただし、精度 (val_loss) が変わらないかはまだ確かめていないので、1 局面ずつ混ぜる 1 にしてある。
# 学習のバッチの大きさは、この値で割り切れること
TRAIN_CHUNK = 1


def load_count(app_name: str, channel_max: int) -> dict:
    """A006DBWrite が書いた count.json を読み、レコードの大きさとチャネル数を確かめる。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。
        channel_max: 入力のチャネル数 (app.channel.max の値)。

    Returns:
        count.json の中身 (record_bytes, channel_max, train, val)。

    Raises:
        FileNotFoundError: count.json が無い場合 (A006DBWrite がまだ終わっていない)。
        ValueError: チャネル数かレコードの大きさが合わない場合。
    """
    count_name = f"{to_bin_pass(app_name)}/{COUNT_FILE}"
    if not pathlib.Path(count_name).exists():
        raise FileNotFoundError(f"{count_name} not found. Run A006DBWrite to the end first")
    with open(count_name, "r", encoding="utf-8") as f:
        count = json.load(f)
    if count["channel_max"] != channel_max:
        raise ValueError(f"Channel count mismatch: {count_name}={count['channel_max']}, app.channel.max={channel_max}")
    expected = INPUT_BYTES + 4 + 4
    if count["record_bytes"] != expected or count.get("input_dtype") != INPUT_DTYPE:
        raise ValueError(
            f"Record format mismatch: {count_name} has record_bytes={count['record_bytes']}, "
            f"input_dtype={count.get('input_dtype', 'float32')} (expected {expected}, {INPUT_DTYPE}). "
            f"The file is in an old format. Run A006DBWrite to rebuild it")
    return count


def record_dataset(app_name: str, split: str, record_bytes: int, shuffle_files: bool = False,
                   chunk: int = 1) -> tf.data.Dataset:
    """A006DBWrite が書いたファイルを、1 局面ずつのバイト列 (tf.string) の dataset にする。

    バイト列のまま shuffle や batch をしてから parse_batch() で数値にすると速い。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。
        split: SPLIT_TRAINING、SPLIT_VALIDATION、SPLIT_ALL のどれか。
        record_bytes: 1 レコードの大きさ (load_count() の値)。
        shuffle_files: True の場合は、ファイルの順番を毎回シャッフルし、
            複数のファイルから順不同で読む (学習用)。False の場合は毎回同じ順番 (推定用)。
        chunk: 1 より大きい場合は、同じファイルの中で続いている chunk 局面を 1 つの要素にする
            (ファイルの最後の chunk 局面に満たない端数は使わない)。

    Returns:
        chunk が 1 の場合は 1 局面分のバイト列 (形状 ()、tf.string) の dataset。
        1 より大きい場合は chunk 局面分のバイト列 (形状 (chunk,)、tf.string) の dataset。

    Raises:
        ValueError: split の値が不正な場合。
    """
    if split == SPLIT_ALL:
        prefixes = [SPLIT_TRAINING, SPLIT_VALIDATION]
    elif split in (SPLIT_TRAINING, SPLIT_VALIDATION):
        prefixes = [split]
    else:
        raise ValueError(f"Invalid split: {split}")
    bin_name = to_bin_pass(app_name)
    files = sorted(f for p in prefixes for f in glob.glob(f"{bin_name}/{p}_*.gz"))
    print(f"record dataset {app_name} {split}: {len(files)} files")
    if not files:
        return tf.data.Dataset.from_tensor_slices(tf.constant([], dtype=tf.string))
    dataset = tf.data.Dataset.from_tensor_slices(files)
    if shuffle_files:
        dataset = dataset.shuffle(len(files), reshuffle_each_iteration=True)
    @tf.autograph.experimental.do_not_convert  # 制御構文が無いので AutoGraph の変換は不要 (警告が出るため)
    def read_file(f):
        records = tf.data.FixedLengthRecordDataset(
            f, record_bytes, compression_type="GZIP", buffer_size=RECORD_READ_BUFFER)
        if chunk > 1:
            records = records.batch(chunk, drop_remainder=True)
        return records

    return dataset.interleave(
        read_file,
        cycle_length=min(INTERLEAVE_FILES, len(files)),
        num_parallel_calls=tf.data.AUTOTUNE,
        deterministic=not shuffle_files)


# batch にしたバイト列を (入力, 教師信号, 重み) にする関数の型 (make_parse_batch() が返す)
ParseBatch = Callable[[tf.Tensor], tuple[tf.Tensor, tf.Tensor, tf.Tensor]]


def make_parse_batch(channel_max: int) -> ParseBatch:
    """batch にしたバイト列を (入力, 教師信号, 重み) にする関数を作る。

    Args:
        channel_max: 入力のチャネル数。

    Returns:
        バイト列 (形状 (バッチ,)) を受け取り、
        入力 (バッチ, 9, 9, channel_max)、教師信号 (バッチ, 1)、重み (バッチ,) の float32 を返す関数。

    Raises:
        ValueError: チャネル数が、詰めた形を戻した後のチャネル数と違う場合。
    """
    if channel_max != INPUT_CHANNELS:
        raise ValueError(f"Channel count mismatch: expected {INPUT_CHANNELS}, got {channel_max}")
    # 枚数と数から、入力の値への変換表。Java で float16 に丸めて書いていたときと同じ値にする
    hand_max = np.array(HAND_MAX, dtype=np.float32)
    counts = np.arange(max(HAND_MAX) + 1, dtype=np.float32)
    hand_table = (counts[None, :] / hand_max[:, None]).astype(np.float16).astype(np.float32).reshape(-1)
    hand_base = np.arange(len(HAND_MAX), dtype=np.int32) * len(counts)

    def parse_batch(raw: tf.Tensor) -> tuple[tf.Tensor, tf.Tensor, tf.Tensor]:
        data = tf.cast(tf.io.decode_raw(tf.strings.substr(raw, 0, INPUT_BYTES), tf.uint8), tf.int32)
        data = tf.ensure_shape(data, (None, INPUT_BYTES))
        koma, hand, check, danger = tf.split(data, [81, len(HAND_MAX), 2, 81 * 2], axis=1)
        koma, check = check_planes(koma, check)
        koma = tf.one_hot(koma - 1, KOMA_KINDS)  # 駒なし (-1) は全部 0 になる
        hand = tf.gather(hand_table, hand + hand_base)
        hand = tf.tile(hand[:, None, :], [1, 81, 1])  # 全てのマスに同じ値を入れる
        danger = tf.reshape(tf.gather(DANGER_TABLE, danger), (-1, 81, 2))
        # 添字の順は [x, y, チャネル]
        x = tf.reshape(tf.concat([koma, hand, check, danger], axis=2), (-1, 9, 9, INPUT_CHANNELS))
        # 教師信号と重み (float32)
        tail = tf.io.decode_raw(tf.strings.substr(raw, INPUT_BYTES, 8), tf.float32, little_endian=True)  # (バッチ, 2)
        y = tail[:, 0:1]
        w = tail[:, 1]
        return x, y, w
    return parse_batch




def training_dataset(app_names: list, weights: list, record_bytes: int, batch_size: int,
                     buffer_size: int, parse_batch: ParseBatch, chunk: int = TRAIN_CHUNK) -> tf.data.Dataset:
    """学習用の dataset (無限に繰り返す) を作る。

    それぞれの app_name の学習用のファイルを chunk 局面のかたまりで読み、かたまりのまま
    shuffle して、weights の割合で混ぜてから batch_size 局面のバッチにする。
    1 局面ずつ混ぜるより、要素の数が 1/chunk になるので読み込みが速い。
    shuffle のバッファは buffer_size 局面分 (buffer_size // chunk 個のかたまり) なので、
    メモリの使用量は chunk に関係なく 1 局面の大きさ x buffer_size x len(app_names) になる。

    Args:
        app_names: config.properties のプロパティ名の一覧 (例: ["app.db.total", "app.db.remain"])。
        weights: app_names のそれぞれから取る割合 (app_names と同じ数)。
        record_bytes: 1 レコードの大きさ (load_count() の値)。
        batch_size: 1 バッチの局面数。chunk で割り切れること。
        buffer_size: shuffle のバッファの局面数 (1 つの app_name あたり)。
        parse_batch: make_parse_batch() で作った関数。
        chunk: かたまりの局面数。1 の場合は 1 局面ずつ混ぜる。

    Returns:
        (入力, 教師信号, 重み) のバッチの dataset。

    Raises:
        ValueError: batch_size が chunk で割り切れない場合や、app_names と weights の数が違う場合。
    """
    if batch_size % chunk != 0:
        raise ValueError(f"batch_size ({batch_size}) must be divisible by chunk ({chunk})")
    if len(app_names) != len(weights):
        raise ValueError("app_names and weights must have the same length")
    chunk_buffer = max(1, buffer_size // chunk)
    datasets = []
    for app_name in app_names:
        dataset = record_dataset(app_name, SPLIT_TRAINING, record_bytes, shuffle_files=True, chunk=chunk)
        datasets.append(dataset.shuffle(chunk_buffer, reshuffle_each_iteration=True).repeat())
    if len(datasets) == 1:
        dataset = datasets[0]
    else:
        dataset = tf.data.Dataset.sample_from_datasets(
            datasets=datasets, weights=weights, stop_on_empty_dataset=False)
    #
    # かたまりのまま batch にして (形状 (batch_size // chunk, chunk))、1 次元にしてから数値にする
    dataset = dataset.batch(batch_size // chunk, drop_remainder=True)

    @tf.autograph.experimental.do_not_convert
    def parse_chunks(raw):
        return parse_batch(tf.reshape(raw, [-1]))
    dataset = dataset.map(parse_chunks, num_parallel_calls=tf.data.AUTOTUNE)
    return dataset.prefetch(tf.data.AUTOTUNE)


class TimeBasedCheckpoint(tf.keras.callbacks.Callback):
    """一定時間が経過するたびに、epoch の終わりで model を保存するコールバック。

    Attributes:
        save_dir: 保存先のフォルダ。
        interval_seconds: 保存する間隔 (秒)。
        last_saved_time: 最後に保存した時刻 (time.time() の値)。訓練開始前は None。
    """
    def __init__(self, save_dir, interval_minutes=120):
        """コンストラクタ。保存先のフォルダが無ければ作る。

        Args:
            save_dir: 保存先のフォルダ。
            interval_minutes: 保存する間隔 (分)。
        """
        super().__init__()
        self.save_dir = save_dir
        self.interval_seconds = interval_minutes * 60
        self.last_saved_time = None
        #
        # 保存先ディレクトリの作成
        os.makedirs(save_dir, exist_ok=True)

    def on_train_begin(self, logs=None):
        """訓練の開始時に呼ばれ、保存の基準時刻を今にする。

        Args:
            logs: Keras から渡される指標 (使わない)。
        """
        del logs  # 使わない (Keras から渡されるので引数は残す)
        # 訓練開始時を最初の基準時間にする
        self.last_saved_time = time.time()

    def on_epoch_end(self, epoch, logs=None):
        """epoch の終わりに呼ばれ、前回の保存から一定時間が経っていれば保存する。

        保存するファイル名は model_time_checkpoint_epoch_{epoch + 1}.keras。

        Args:
            epoch: 終わった epoch の番号 (0 始まり)。
            logs: Keras から渡される指標 (使わない)。
        """
        del logs  # 使わない (Keras から渡されるので引数は残す)
        current_time = time.time()
        elapsed_since_last_save = current_time - self.last_saved_time

        # 設定した時間（秒）が経過しているかチェック
        if elapsed_since_last_save >= self.interval_seconds:
            # 経過分数を計算
            total_elapsed_minutes = int((current_time - self.last_saved_time) / 60)
            #
            # ファイル名にエポック数を含めて保存
            filepath = os.path.join(
                self.save_dir,
                f"model_time_checkpoint_epoch_{epoch + 1:02d}.keras")
            #
            # model の保存を実行
            self.model.save(filepath)
            print(f"\n[Time checkpoint] Saved after about {total_elapsed_minutes} min: {filepath}")
            #
            # 基準時間を更新
            self.last_saved_time = current_time


class FinishTimeCallback(tf.keras.callbacks.Callback):
    """epoch が終わるたびに、学習の終了予想時刻を表示するコールバック。

    改善しなかった epoch の後は、このまま改善しない場合の時刻を予想する。
    改善した epoch の後は、次の epoch も改善する可能性が高いとみて、1 epoch 分を足す。
    EarlyStopping の wait を見るので、callbacks では EarlyStopping より後ろに置く。
    表示は、環境による文字化けを防ぐため英語にする。

    Attributes:
        early_stopping: 学習を止めるコールバック (patience と wait を見る)。
        epoch_start_time: epoch を始めた時刻 (time.time() の値)。開始前は None。
    """
    def __init__(self, early_stopping):
        """コンストラクタ。

        Args:
            early_stopping: 学習を止める EarlyStopping。
        """
        super().__init__()
        self.early_stopping = early_stopping
        self.epoch_start_time = None

    def on_epoch_begin(self, epoch, logs=None):
        """epoch の始まりに呼ばれ、時刻を覚える。

        Args:
            epoch: 始まる epoch の番号 (使わない)。
            logs: Keras から渡される指標 (使わない)。
        """
        del epoch, logs  # 使わない (Keras から渡されるので引数は残す)
        self.epoch_start_time = time.time()

    def on_epoch_end(self, epoch, logs=None):
        """epoch の終わりに呼ばれ、終了予想時刻を表示する。

        Args:
            epoch: 終わった epoch の番号 (0 始まり)。
            logs: Keras から渡される指標 (使わない)。
        """
        del logs  # 使わない (Keras から渡されるので引数は残す)
        epoch_seconds = time.time() - self.epoch_start_time
        epochs_left = max(0, self.early_stopping.patience - self.early_stopping.wait)
        condition = "if val_loss does not improve"
        if self.early_stopping.wait == 0:
            # この epoch で改善したので、次の epoch も改善するとみて 1 epoch 分を足す
            epochs_left += 1
            condition = "if only the next epoch improves val_loss"
        now = datetime.now()
        finish = now + timedelta(seconds=epoch_seconds * epochs_left)
        print(f"\n[Finish time] {now:%Y/%m/%d %H:%M:%S} epoch {epoch + 1} done"
              f" ({epoch_seconds / 60:.1f} min/epoch)."
              f" Expected finish: {finish:%Y/%m/%d %H:%M:%S}"
              f" ({epochs_left} more epochs {condition})")


# ---------------------------------------------------------------- value head (両方の model で同じ出力層)

# value head で 1x1 の畳み込みで絞るチャネル数 (Flatten 後は 81 x この値)
VALUE_HEAD_CHANNELS = 4

# value head の中間の Dense のユニット数
VALUE_HEAD_UNITS = 256


def value_head(x, num_classes: int):
    """胴体 (特徴を取り出す部分) の出力から、0.0～1.0 の勝率を出す出力層を付ける。

    GlobalAveragePooling は 81 マスの平均を取るので「どのマスに何があるか」が消える。
    1x1 の畳み込みでチャネルを絞ってから Flatten し、マスごとの特徴を Dense に渡す。
    学習不足 (学習と推定用の損失の差が小さい) なので Dropout は使わない。

    Args:
        x: 胴体の出力のテンソル (形状は (バッチ, 9, 9, チャネル))。
        num_classes: 出力の数。勝率だけを出力する場合は 1。

    Returns:
        sigmoid を通した出力のテンソル (float32)。
    """
    x = layers.Conv2D(VALUE_HEAD_CHANNELS, kernel_size=1, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    x = layers.Activation(tf.keras.activations.hard_swish)(x)
    x = layers.Flatten()(x)  # 9 x 9 x VALUE_HEAD_CHANNELS
    x = layers.Dense(VALUE_HEAD_UNITS, activation='relu', kernel_initializer='he_normal')(x)
    #
    # 最後の Dense と sigmoid は float32 で計算する
    # (mixed_float16 で学習する場合に、0 や 1 に近い勝率と損失の計算の精度を落とさないため。
    #  float32 で学習する場合は何も変わらない)
    x = layers.Dense(
        num_classes,
        activation=None,
        kernel_initializer='glorot_uniform',
        dtype='float32')(x)
    # sigmoid で結果を 0.0～1.0 にする
    return layers.Activation('sigmoid', dtype='float32')(x)


# ---------------------------------------------------------------- 学習、保存、変換

def create_png(history_name_base):
    """
    history情報を元に png を生成する
    :return: なし
    """
    history_name = f"{history_name_base}.json"
    history_png = f"{history_name_base}.png"
    lr = "learning_rate"
    #
    with open(history_name, 'r') as f: history_dict = json.load(f)
    #
    # グラフの描画
    #  dpi=100 の場合、figsize=(10, 5) は 1000ピクセル × 500ピクセル
    fig = plt.figure(dpi=100, figsize=(10, 5))
    if lr in history_dict:
        ax1 = fig.add_subplot(1, 1, 1)
    else:
        print("history_dict not found!")
        return
    #
    styles = ['bo-', 'ro-', 'co-', 'mo-', 'yo-', 'ko-', 'wo-']
    i = 0
    # 損失関数を表示
    for k,v in history_dict.items():
        if k == lr:
            continue
        epochs = range(1, len(v) + 1)
        plt.plot(epochs, v, styles[i], label=k)
        i = (i + 1) % len(styles)
    plt.legend()
    plt.xlabel('Epochs')
    plt.ylabel('Loss')
    #
    # learning_rate があれば表示
    k = lr
    v = history_dict[k]
    if v is not None:
        # 2つ目のY軸を作成（X軸を共有し、目盛りを右側にする）
        ax2 = ax1.twinx()
        #
        epochs = range(1, len(v) + 1)
        ax2.plot(epochs, v, 'go-', label=k)
        ax2.legend()
    #
    plt.savefig(history_png)


# まとめて推論する Android 用 model (model_batch.tflite) の 1 回の推論の局面数。
# PC の CPU (4 スレッド) で測ると、8 局面で 1 局面あたりの時間が約 0.6 倍になり、それより大きくしても速くならなかった
INFERENCE_BATCH_SIZE = 8

# remain (1 局にしか出てこない局面) のうち、1 epoch で使う割合。compare_models.py もこの値を使う。
# 1 局だけの局面の教師信号は、その 1 局の勝敗に強く引っ張られてばらつくので、多すぎると評価値が不安定になる。
# 0.2 では学習する局面の約 78% が remain になり、0.05 では total と remain が約半分ずつになる。
# 2026-12-20 に 0.2 から 0.05 に下げたが、2026-12-21 に 0.05、0.1、0.2 を compare_remain.py で比べて 0.2 に戻した
# (最初から 8000 step、種 3 通り。学習に使っていない 2021 年の対局の中盤の MSE は 0.0575、0.0552、0.0542、
#  1 手で勝率が 0.15 を超えて動く割合は 20.5%、17.6%、16.2%。total の局面の誤差は、逆に 0.2 の方が大きい)
REMAIN_RATE = 0.2

# 中盤の局面 (app.db.middle。1 局だけの局面から 31～60 手目を選び、A004DBSearch が読み直したもの) を混ぜる割合。
# 1 バッチのうち、この割合だけが中盤の局面になる (残りは、これまでと同じ割合で total と remain)。
# 0 にすると混ぜない。学習データがまだ無い場合 (最初の学習の前) も混ぜない
MIDDLE_RATE = 0.1

# 見誤りやすい局面 (app.db.overlook。中盤の局面で、前の model が一番良いと見た手の後の局面。教師信号は読み直した値だけ)
# を混ぜる割合。0 にすると混ぜない。学習データがまだ無い場合も混ぜない
OVERLOOK_RATE = 0.1


def training_mix(train_total: int, train_remain: int, train_middle: int,
                 remain_rate: float = REMAIN_RATE, middle_rate: float = MIDDLE_RATE,
                 train_overlook: int = 0, overlook_rate: float = OVERLOOK_RATE) -> tuple[list[float], int]:
    """total、remain、中盤の局面、見誤りやすい局面を混ぜる割合と、1 epoch の局面数を決める。

    中盤の局面と見誤りやすい局面は、total と remain の数を減らさずに足す
    (1 epoch で total を 1 回ずつ使うことは変わらず、epoch が 1 / (1 - middle_rate - overlook_rate) 倍に長くなる)。

    Args:
        train_total: total の学習用の件数。
        train_remain: remain の学習用の件数。
        train_middle: 中盤の局面の学習用の件数 (0 なら混ぜない)。
        remain_rate: remain のうち、1 epoch で使う割合。
        middle_rate: 中盤の局面の割合。
        train_overlook: 見誤りやすい局面の学習用の件数 (0 なら混ぜない)。
        overlook_rate: 見誤りやすい局面の割合。

    Returns:
        ([total の割合, remain の割合, 中盤の局面の割合, 見誤りやすい局面の割合], 1 epoch の局面数)。割合の合計は 1。

    Raises:
        ValueError: middle_rate か overlook_rate か、その合計が 0 以上 1 未満でない場合。
    """
    if not (0 <= middle_rate < 1):
        raise ValueError(f"middle_rate ({middle_rate}) must be at least 0 and less than 1")
    if not (0 <= overlook_rate and middle_rate + overlook_rate < 1):
        raise ValueError(f"overlook_rate ({overlook_rate}) must be at least 0, and "
                         f"middle_rate + overlook_rate must be less than 1")
    base = train_total + train_remain * remain_rate
    middle = middle_rate if 0 < train_middle else 0.0
    overlook = overlook_rate if 0 < train_overlook else 0.0
    rest = 1 - middle - overlook
    weights = [train_total / base * rest, train_remain * remain_rate / base * rest, middle, overlook]
    return weights, int(base / rest)


def load_count_optional(app_name: str, channel_max: int) -> dict:
    """load_count() と同じ。ただし、設定か学習データが無い場合は 0 件として返す。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.middle")。
        channel_max: 入力のチャネル数。

    Returns:
        count.json の中身。無い場合は {"train": 0, "val": 0}。
    """
    if not get_prop(app_name) or not pathlib.Path(f"{to_bin_pass(app_name)}/{COUNT_FILE}").exists():
        return {"train": 0, "val": 0}
    return load_count(app_name, channel_max)


# 学習を混合精度 (mixed_float16) で行うか。
# Tensor Core のある GPU (RTX 20 シリーズ以降など) で学習が速くなる。CPU で学習する場合は False にする。
# どちらの場合も、Android 用の tflite は float32 の model に作り直してから変換する
USE_MIXED_PRECISION = True


def get_compute_policy(model: models.Model) -> str:
    """model の中間の層の dtype policy の名前を返す (出力の層は float32 にしてあるので見ない)。

    Args:
        model: 調べる model。

    Returns:
        最初の Conv2D の dtype policy の名前 ("mixed_float16" や "float32")。
    """
    for layer in model.layers:
        if isinstance(layer, layers.Conv2D):
            return layer.dtype_policy.name
    return tf.keras.mixed_precision.global_policy().name


LEARNING_RATE_ENV = "SHOGIO_LEARNING_RATE"
"""学習率を渡す環境変数の名前 (A007RunPython が入れる)。"""


def get_learning_rate(default: float, minimum: float) -> float:
    """学習率を決める。環境変数 SHOGIO_LEARNING_RATE があればその値、無ければ default。

    Args:
        default: 環境変数が無い場合の学習率。
        minimum: 学習率の最低値 (ReduceLROnPlateau の min_lr)。これ以下の値は受け付けない。

    Returns:
        学習率。

    Raises:
        ValueError: 環境変数の値が数でない、または minimum 以下か 1 以上の場合。
    """
    text = os.environ.get(LEARNING_RATE_ENV, "").strip()
    if not text:
        return default
    value = float(text)
    if not (minimum < value < 1.0):
        raise ValueError(f"{LEARNING_RATE_ENV}={text} must be greater than {minimum} and less than 1")
    print(f"Learning rate: {value} ({LEARNING_RATE_ENV})")
    return value


def is_dataset_newer(app_name: str, path: str) -> bool:
    """学習データ (A006DBWrite が作る bin_ フォルダ) が、指定したファイルより新しいか。

    フォルダの更新時刻と、A006DBWrite が最後に書く件数のファイル (count.json) の更新時刻の、
    新しい方を学習データの時刻とする
    (フォルダの時刻は、中のファイルを上書きしただけでは変わらないため)。

    Args:
        app_name: 学習データのプロパティ名 ("app.db.total" など)。
        path: 比べるファイル (model.tflite など)。

    Returns:
        学習データの方が新しい場合は True。どちらかが無い場合は False。
    """
    bin_dir = pathlib.Path(to_bin_pass(app_name))
    target = pathlib.Path(path)
    if not bin_dir.exists() or not target.exists():
        return False
    dataset_time = bin_dir.stat().st_mtime
    count_file = bin_dir / COUNT_FILE
    if count_file.exists():
        dataset_time = max(dataset_time, count_file.stat().st_mtime)
    newer = target.stat().st_mtime < dataset_time
    if newer:
        print(f"Training because data {bin_dir} is newer than {target}")
    return newer


def is_any_dataset_newer(app_names: list[str], path: str) -> bool:
    """複数の学習データ (total、remain、estimate など) のどれか 1 つでも、指定したファイルより新しいか。

    total だけを見ると、remain や estimate だけを作り直したときに学習し直さないので、全部を比べる。

    Args:
        app_names: 学習データのプロパティ名のリスト。
        path: 比べるファイル (model.tflite など)。

    Returns:
        どれか 1 つでも新しい場合は True。
    """
    # any() に生成式を渡すと最初の True で止まるので、リストにして全部のメッセージを出す
    return any([is_dataset_newer(name, path) for name in app_names])


def temp_path(path: str) -> str:
    """作りかけのファイル (またはフォルダ) の名前を返す。

    拡張子の前に .tmp を入れる (model.keras → model.tmp.keras)。
    Keras は保存先の名前が .keras で終わることを求めるので、後ろには付けない。

    Args:
        path: 本来の名前。

    Returns:
        作りかけの名前。
    """
    base, ext = os.path.splitext(path)
    return f"{base}.tmp{ext}"


def save_atomic(path: str, save: Callable[[str], None]) -> None:
    """作りかけの名前で保存してから、本来の名前に変える。

    保存の途中で止まっても、壊れたファイルが本来の名前で残らない
    (残るのは作りかけの名前のものだけで、次の実行で消してから保存し直す)。
    SavedModel のようなフォルダにも使える。

    Args:
        path: 本来の名前。
        save: 渡された名前に保存する関数。
    """
    temp = temp_path(path)
    remove_path(temp)  # 前回の実行が途中で止まった残り
    save(temp)
    if os.path.isdir(temp):
        # フォルダは中身があると置き換えられないので、古い方を先に消す
        remove_path(path)
    os.replace(temp, path)


def remove_path(path: str) -> None:
    """ファイルかフォルダを消す。無ければ何もしない。

    Args:
        path: 消すファイルかフォルダ。
    """
    if os.path.isdir(path):
        shutil.rmtree(path)
    elif os.path.exists(path):
        os.remove(path)


def rebuild_with_policy(model: models.Model, policy_name: str,
                        input_shape: tuple[int, int, int],
                        build_fn) -> models.Model:
    """同じ構造の model を指定した dtype policy で作り直し、重みを移す。

    mixed_float16 でも重み (変数) は float32 で持っているので、そのまま移せる。
    build_fn で作った model と同じ構造であること
    (層の順番と重みの形が違う場合は set_weights() が ValueError を出す)。

    Args:
        model: 重みを取り出す model。
        policy_name: 作り直す model の dtype policy ("float32" や "mixed_float16")。
        input_shape: 入力の形状 (9, 9, channel_max)。
        build_fn: model を作る関数 (input_shape と num_classes を受け取る)。

    Returns:
        作り直した model (compile はしていない)。
    """
    old_policy = tf.keras.mixed_precision.global_policy()
    tf.keras.mixed_precision.set_global_policy(policy_name)
    try:
        new_model = build_fn(input_shape=input_shape, num_classes=1)
    finally:
        tf.keras.mixed_precision.set_global_policy(old_policy)
    new_model.set_weights(model.get_weights())
    return new_model


def fixed_batch_model(model: models.Model, input_shape: tuple[int, int, int],
                      batch_size: int) -> models.Model:
    """入力のバッチの大きさを固定した model を作る (重みは model と共有する)。

    バッチの大きさが決まっていないと、tflite に SHAPE / STRIDED_SLICE / PACK などの
    形を計算する処理が残り、Android の CPU (XNNPACK) や GPU で高速化されない処理が出る。

    Args:
        model: 元の model。
        input_shape: 入力の形状 (9, 9, channel_max)。
        batch_size: 1 回の推論の局面数。

    Returns:
        バッチの大きさを固定した model。
    """
    fixed_input = tf.keras.Input(shape=input_shape, batch_size=batch_size, dtype=tf.float32)
    return models.Model(inputs=fixed_input, outputs=model(fixed_input))


def export_android_models(float_model: models.Model, input_shape: tuple[int, int, int],
                          single_path: str, batch_path: str) -> None:
    """Android 用の 2 つの tflite を作る。

    - single_path: 1 局面ずつ推論する model (バッチの大きさを 1 に固定する)
    - batch_path: INFERENCE_BATCH_SIZE 局面まとめて推論する model。
      Android 側 (TFLiteManager) は、推論する局面が多いときだけこちらを使う

    重みは同じなので、どちらも同じ値を返す。

    Args:
        float_model: float32 で計算する model。
        input_shape: 入力の形状 (9, 9, channel_max)。
        single_path: 1 局面ずつ推論する tflite の保存先。
        batch_path: まとめて推論する tflite の保存先。
    """
    convert_to_tflite(fixed_batch_model(float_model, input_shape, 1), single_path)
    convert_to_tflite(fixed_batch_model(float_model, input_shape, INFERENCE_BATCH_SIZE), batch_path)


def convert_to_tflite(model: models.Model, path: str) -> None:
    """Keras の model を Android 用の tflite に変換して保存する。

    Args:
        model: 変換する model。
        path: 保存先のファイル名。
    """
    # コンバーターの初期化（SavedModelやKeras model から）
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    #
    # サポートする演算子のセットにSELECT_TF_OPSを追加。
    # TFLiteでサポートされていないTensorFlow演算子を
    # model に含めたい場合、変換設定に
    # tf.lite.OpsSet.SELECT_TF_OPS を追加します。
    # これにより、AndroidやiOSなどの環境で
    # TensorFlowの演算子を実行できるようになります
    # エラーが出ない限り変更しないこと。
    converter.target_spec.supported_ops = [
        tf.lite.OpsSet.TFLITE_BUILTINS
        # tf.lite.OpsSet.SELECT_TF_OPS  # エラーが出たら停止
    ]
    #
    # 重みを float16 で保存する (ファイルが約半分になる)。
    # 計算は float32 のままで、読み込むときに重みを float32 に戻す (DEQUANTIZE)。
    # GPU はもともと FP16 で計算しているので、精度はほとんど変わらない
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    converter.target_spec.supported_types = [tf.float16]
    #
    # カスタムオプは使わない
    converter.allow_custom_ops = False
    #
    # 新しいMLIRベースのコンバーターを使う
    converter.experimental_new_converter = True
    #
    # 実行中に値が変わる変数（tf.Variable）を、変数のままモデルに残す。
    # ふつうの推論だけなら気にしなくてよい。
    converter.experimental_enable_resource_variables = False
    #
    # 変換処理の本題
    tflite_model = converter.convert()
    #
    # android用に .tflite ファイルとして保存
    # (作りかけの名前で書いてから本来の名前に変えるので、途中で止まっても壊れたファイルは残らない)
    def write(name: str) -> None:
        with open(name, 'wb') as f:
            f.write(tflite_model)
    save_atomic(path, write)
    print(f"Saved Android model to {path}")


def main(build_fn, result_dir=None, copy_assets=True):
    """メイン処理。学習、Android 用 model への変換と動作確認を行う。

    Args:
        build_fn: model を作る関数 (input_shape と num_classes を受け取る)。
            build_mobile_net_v5_regression (A001_create_mobilenetv5.py) や
            build_resnet_regression (A002_create_resnet.py) を渡す。
        result_dir: model.keras、model.tflite、history などを置くフォルダ。
            None の場合は app.db.eval のフォルダ。
        copy_assets: True の場合は、最後に model.tflite と model_batch.tflite を app の assets にコピーする。
            試しの model (A003_create_resnet_se_attn.py など) では False にして、アプリの model を上書きしない。

    1. A006DBWrite が書いた bin フォルダの固定長レコード (estimate, total, remain, middle, overlook) を
       tf.data.FixedLengthRecordDataset で直接読む。
       学習用と推定用 (検証用) は Java 側で局面のキーのハッシュ値で分けてある (推定用は約 5%)。
    2. 学習用の total と remain と、読み直した中盤の局面 (middle) と見誤りやすい局面 (overlook) を混ぜた dataset で学習し、
       推定用の dataset で毎 epoch の val_loss を出す。
       早期終了と学習率の調整は val_loss で判断する
       (model.keras と model.tflite の両方がある場合は学習しない)。
    3. model を model.keras と SavedModel で保存し、model.tflite (1 局面ずつ) と
       model_batch.tflite (INFERENCE_BATCH_SIZE 局面まとめて) に変換する。
    4. estimate の局面 (初期局面から数手) で推論し、教師信号と並べて表示する。
    5. model.tflite と model_batch.tflite が app の assets と違えば、assets にコピーする。
    """
    #
    # ベースのフォルダを決める
    dataset_estimate_app_name = "app.db.estimate"
    dataset_app_name = "app.db.total"
    dataset_remain_name = "app.db.remain"
    dataset_middle_name = "app.db.middle"
    dataset_overlook_name = "app.db.overlook"
    #
    channel_max = int(get_prop("app.channel.max"))
    base_dir = to_base_pass("app.db.eval") if result_dir is None else result_dir
    os.makedirs(base_dir, exist_ok=True)
    model_name = f"{base_dir}/model.keras"
    model_name_saved_model = f"{base_dir}/model_saved_model"
    check_point = f"{base_dir}/time_checkpoints"
    android_model_name = f"{base_dir}/model.tflite"
    android_batch_model_name = f"{base_dir}/model_batch.tflite"
    history_name_base = f"{base_dir}/history"
    #
    # batch_size は 1024 が最適 (2026-12-12 に ResNet 10x64、RTX 4060、820 万局面で測定。学習率は平方根で合わせた)
    #   512: 2.9 万局面/秒、val_loss 0.1974 / 1024: 3.3 万局面/秒、0.1974
    #   2048: 3.4 万局面/秒、0.1978 / 4096: 1.7 万局面/秒、0.1984
    #   2048 以上は速くならず (読み込みが約 5.5 万局面/秒で頭打ち)、精度が少し落ちる
    batch_size = 1024
    #
    # buffer_size は batch_size より大きくする必要がある
    # (バイト列のまま shuffle するので、1 局面 約 7KB (入力は float16) x この値 のメモリを
    #  total、remain、middle、overlook の 4 つ分使う。10000 なら合計約 280MB)
    # 読み込みの速さは 3000～30000 で変わらないので、混ざり具合を良くするためにバッチの約 10 倍にする
    buffer_size = 10000
    #
    # 残す側のレートをどの程度取るか？
    remain_rate = REMAIN_RATE
    #
    # 件数とレコードの大きさ (A006DBWrite の count.json)
    count_total = load_count(dataset_app_name, channel_max)
    count_remain = load_count(dataset_remain_name, channel_max)
    count_middle = load_count_optional(dataset_middle_name, channel_max)
    count_overlook = load_count_optional(dataset_overlook_name, channel_max)
    count_estimate = load_count(dataset_estimate_app_name, channel_max)
    record_bytes = count_total["record_bytes"]
    parse_batch = make_parse_batch(channel_max)
    #
    # データの個数
    val_dataset_size = count_total["val"]
    val_remains_size = count_remain["val"]
    train_dataset_size = count_total["train"]
    train_remains_size = count_remain["train"]
    if (val_dataset_size <= 0) or (train_dataset_size <= 0):
        raise ValueError(f"Not enough data: train={train_dataset_size}, val={val_dataset_size}")
    train_middle_size = count_middle["train"]
    train_overlook_size = count_overlook["train"]
    mix_weights, epoch_size = training_mix(train_dataset_size, train_remains_size, train_middle_size, remain_rate,
                                           train_overlook=train_overlook_size)
    steps_per_epoch = int(epoch_size / batch_size)
    print(f"Training records: total={train_dataset_size:,}, remain={train_remains_size:,}, middle={train_middle_size:,}, "
          f"overlook={train_overlook_size:,}, "
          f"step_per_epoch={steps_per_epoch:,}, mix weights (total, remain, middle, overlook)={mix_weights}")
    #
    # 推定用は、学習用と同じ割合 (remain は remain_rate だけ) になるように混ぜる。
    # 毎 epoch 同じ局面で評価するので、シャッフルしない。
    # 中盤の局面 (middle) と見誤りやすい局面 (overlook) は入れない (混ぜる前の学習と val_loss を比べられるようにする)
    val_remains_used = int(val_remains_size * remain_rate)
    val_dataset = record_dataset(dataset_app_name, SPLIT_VALIDATION, record_bytes)
    val_remains = record_dataset(dataset_remain_name, SPLIT_VALIDATION, record_bytes)
    val_dataset = val_dataset.concatenate(val_remains.take(val_remains_used))
    val_dataset = val_dataset.batch(batch_size).map(parse_batch).prefetch(tf.data.AUTOTUNE)
    print(f"Validation records: total={val_dataset_size:,}, remain={val_remains_used:,} (out of {val_remains_size:,})")
    #
    # 無限リピート＆バッファシャッフル状態にする (推定用の局面は別のファイルなので入らない)
    # ファイルの中は A006DBWrite が ORDER BY RANDOM() で書いたのでばらばらの順になっている。
    # さらにファイルの順番のシャッフルと、複数ファイルからの同時読み込みと、
    # TRAIN_CHUNK 局面のかたまりでの shuffle で混ぜ、total と remain と middle と overlook を mix_weights の割合で混ぜる
    mix = [(name, weight) for name, weight in
           zip([dataset_app_name, dataset_remain_name, dataset_middle_name, dataset_overlook_name], mix_weights) if 0 < weight]
    loaded_dataset = training_dataset(
        [name for name, _ in mix], [weight for _, weight in mix],
        record_bytes, batch_size, buffer_size, parse_batch)
    #
    print(f"Dataset element spec: {loaded_dataset.element_spec}")
    #
    # データが正しいか確認する
    for x_batch, y_batch, w_batch in loaded_dataset:
        loop_pos = 0
        # バッチ内の各要素を1件ずつ表示
        for x, y, w in zip(x_batch, y_batch, w_batch):
            print("teacher:", y.numpy().item())  # 正解ラベル
            print("weight:", w.numpy().item())   # 学習の重み
            print_batch_data(channel_max, x)     # 盤面
            print("")
            loop_pos = loop_pos + 1
            if 3 <= loop_pos:
                # 3件表示したら終了
                break
        # バッチ１個表示したら終了
        break
    #
    # 混合精度ポリシー
    #   TensorFlowでは、model を構築する前にグローバルなポリシー
    #   を設定するだけで、内部のレイヤーが自動的に mixed_float16
    #   で実行されるようになります。
    #   float16の場合 約6.10 × 10^-5
    #   float32の場合 約1.18 * 10^-38
    #   重み (変数) は float32 のままで、計算だけが float16 になる。
    #   出力の層は value_head() で float32 にしてある。
    #   損失のスケーリング (LossScaleOptimizer) は compile() が自動で入れる。
    # ※ LiteRT は FP16 を嫌うため、tflite に変換する前に float32 の model を作り直す
    #   (rebuild_with_policy() を参照)
    input_shape = (9, 9, channel_max)  # 入力サイズ: [縦9, 横9, channel_max チャンネル]
    training_policy = 'mixed_float16' if USE_MIXED_PRECISION else 'float32'
    tf.keras.mixed_precision.set_global_policy(training_policy)
    print(f"Training dtype policy: {training_policy}")
    #
    #
    # 前回の実行で model.keras を保存している途中に止まった残りを消す
    remove_path(temp_path(model_name))
    if pathlib.Path(model_name).exists():
        #
        # model のファイルが存在するなら、それを使う。
        # 学習データが新しくなって学習し直すときも、最初からではなく、この model の続きから学習する (意図どおり)。
        #   - 前回までの学習の成果を引き継げるので、最初から学習するより短い時間で済む。
        #   - そのため、同じデータでも何回目の実行かで結果が変わる。
        #   - 最初から学習し直したいときは、model.keras を手で消してから実行する。
        model_3d = tf.keras.models.load_model(
            model_name, safe_mode=False)
        #
        # model.keras にはレイヤーごとの dtype policy も保存されているので、
        # 学習の policy と違う場合 (float32 で学習した model を mixed_float16 で続きから学習する場合など) は
        # 作り直して重みを移す
        if get_compute_policy(model_3d) != training_policy:
            print(f"Changing model dtype policy from {get_compute_policy(model_3d)} to {training_policy}")
            model_3d = rebuild_with_policy(model_3d, training_policy, input_shape, build_fn)
    else:
        #
        # model の作成
        model_3d = build_fn(
            input_shape=input_shape,
            #
            # 出力サイズ
            num_classes=1)
    #
    # 構造の確認
    model_3d.summary()
    #
    # x分に１回自動保存します
    interval_minutes = 60 * 3
    #
    # 最大繰り返し数
    epochs = 1000
    #
    # 変化がなくなったら精度を上げる
    learning_rate_last  = 1e-6   # 学習率の最低値
    # 学習率 (def: 0.001)。B000All (続きから学習する) は環境変数 SHOGIO_LEARNING_RATE で小さい値を渡す
    learning_rate_adam_w = get_learning_rate(1e-3, learning_rate_last)
    weight_decay        = 1e-3   # 重み減衰 (Keras の AdamW は 学習率 x この値 で減衰する)
    #
    # 時間による自動保存 コールバックの定義
    time_checkpoint_cb = TimeBasedCheckpoint(
        save_dir=check_point,    # チェックポイントのセーブ先
        interval_minutes=interval_minutes  # x分に１回自動保存します
    )
    #
    # 推定用データの損失が最も良い model を保存するコールバックの定義
    # (途中で止めてもベストの model が残る)
    best_checkpoint_cb = tf.keras.callbacks.ModelCheckpoint(
        filepath=os.path.join(check_point, "model_best.keras"),
        monitor='val_loss',   # 監視する指標 (推定用データの損失)
        mode='min',           # 損失なので小さいほど良い
        save_best_only=True,  # 最も良くなった時だけ保存する
        verbose=1)            # 保存したタイミングでメッセージ表示
    #
    # 学習しなくなったら止めるコールバックの定義
    early_stopping = tf.keras.callbacks.EarlyStopping(
        monitor='val_loss',        # 監視する指標 (推定用データの損失)
        patience=5,                # 変化がなくなってから何エポック待つか
        mode='min',                # 損失なので、値が「減少」しなくなった時を検知
        verbose=1,                 # 早期終了したタイミングでのみメッセージ表示
        restore_best_weights=True  # True なら最も成績が良かった時のみ反映
    )
    #
    # 学習しなくなったら学習率を下げるコールバック定義
    reduce_lr = tf.keras.callbacks.ReduceLROnPlateau(
        monitor='val_loss', # 監視する評価値 (推定用データの損失)
        factor=0.5,     # 学習率を掛ける値。0.5で半減、0.1で1割
        patience=2,     # 変化がなくなってから何エポック待つか
        verbose=1,      # 学習しなくなったタイミングでのみメッセージ表示
        min_lr=learning_rate_last # 学習率の最小値
    )
    #
    # 終了予想時刻を表示するコールバックの定義
    finish_time_cb = FinishTimeCallback(early_stopping)
    #
    # モデルが存在 する 場合でかつandroid用のmodelが存在 する 場合 ⇒ 学習しない
    #   (ただし、学習データ (bin_mytable_total、_remain、_middle、_overlook、_estimate のどれか) が
    #    android用のmodel より新しい場合は、model.keras の続きから学習する)
    # モデルが存在しない場合でかつandroid用のmodelが存在 する 場合 ⇒ 学習
    # モデルが存在 する 場合でかつandroid用のmodelが存在しない場合 ⇒ 学習
    # モデルが存在しない場合でかつandroid用のmodelが存在しない場合 ⇒ 学習
    if (not pathlib.Path(model_name).exists() or not pathlib.Path(android_model_name).exists()
            or is_any_dataset_newer(
                [dataset_app_name, dataset_remain_name, dataset_estimate_app_name]
                + ([dataset_middle_name] if 0 < train_middle_size else [])
                + ([dataset_overlook_name] if 0 < train_overlook_size else []), android_model_name)):
        print("Training started")
        #
        # 最適化アルゴリズムの指定
        #    Adam: Adaptive Moment Estimation
        #    AdamW: + Weight Decay
        #    SGD: 確率的勾配降下法
        opt_adam_w = tf.keras.optimizers.AdamW(
            learning_rate=learning_rate_adam_w, # 学習率の指定
            weight_decay=weight_decay)   # 重み減衰
        #
        # BatchNormalization の gamma/beta とバイアスには重み減衰を掛けない
        # (optimizer が build される前 = fit() の前に呼ぶ必要がある)
        opt_adam_w.exclude_from_weight_decay(var_names=["gamma", "beta", "bias"])
        #
        #
        # model の訓練方法の指定
        model_3d.compile(
            #
            # 最適化アルゴリズム
            optimizer=opt_adam_w,
            #
            # 損失関数
            #   binary_crossentropy,
            #   categorical_crossentropy,
            #   accuracy: 正解率
            #   mae: 平均絶対誤差
            #   mse: 平均二乗誤差
            #   losses.Huber: 外れ値の影響を受けにくい、
            #     扱いやすい損失関数外れ値が多い場合
            #     delta=5〜10 が最も安定する。
            #     ⇒結果は0.0から1.0の間なので0.3に変更した。
            # 出力は sigmoid の勝率なので、交差エントロピーにする。
            # 教師信号は 0.0～1.0 の勝率 (ソフトラベル) のまま使える。
            # 0 や 1 に近い教師信号でも勾配が消えにくく、勝率として較正された値になる。
            # dataset の 3 番目の要素 (学習の重み) が sample_weight として掛かる
            loss=tf.keras.losses.BinaryCrossentropy(),
            # 評価指標 (重み付き)
            weighted_metrics=['mse', 'mae']
        )
        history = model_3d.fit(
            loaded_dataset,    # 学習用データ
            validation_data=val_dataset,  # 推定用データ (毎 epoch の val_loss を出す)
            epochs=epochs,    # 最大繰り返し数
            callbacks=[
                time_checkpoint_cb, # 時間による自動保存
                best_checkpoint_cb, # 推定用データの損失が最も良い model を保存
                early_stopping,     # 学習しなくなったら止める
                reduce_lr,          # 学習が進まないなときに学習率を下げる
                finish_time_cb],    # 終了予想時刻を表示 (early_stopping より後ろに置く)
            steps_per_epoch=steps_per_epoch)  # 1 epoch あたりのサンプル数
        #
        #
        # 実行結果の保存
        history_name = f"{history_name_base}.json"
        with open(history_name, 'w') as f:
            json.dump(history.history, f)
        print(f"Saved history to {history_name_base}")
        #
        # history の png に変更
        create_png(history_name_base)
        #
        # 保存
        # (作りかけの名前で保存してから名前を変える。保存の途中で止まっても、壊れた model.keras は残らない)
        save_atomic(model_name, model_3d.save)
        print(f"Saved model to {model_name}")
        #
        # 保存
        save_atomic(model_name_saved_model, model_3d.export)
        print(f"Saved SavedModel to {model_name_saved_model}")
    #
    #
    # Android 用は float32 だけで計算する model にする (LiteRT は FP16 を嫌う)。
    # mixed_float16 で学習した場合も重みは float32 なので、float32 の model を作り直して重みを移す
    float_model = rebuild_with_policy(model_3d, 'float32', input_shape, build_fn)
    tf.keras.mixed_precision.set_global_policy('float32')
    #
    # 作り直した model が学習した model とほぼ同じ値を返すか確かめる
    # (mixed_float16 の場合は float16 の計算の分だけずれる)
    for x_check, _, _ in val_dataset.take(1):
        diff = tf.reduce_max(tf.abs(
            model_3d(x_check, training=False) - float_model(x_check, training=False)))
        print(f"Max output difference between trained model and float32 model: {float(diff):.6f}")
    #
    # Android 用に変換する (1 局面ずつの model.tflite と、まとめて推論する model_batch.tflite)
    export_android_models(float_model, input_shape, android_model_name, android_batch_model_name)
    #
    #
    # シグネチャが付いているかを確認する
    interpreter = Interpreter(model_path=android_model_name)
    print("Check signatures / interpreter.get_signature_list()")
    print(interpreter.get_signature_list())
    print("Check input shape / interpreter.get_input_details()")
    print(interpreter.get_input_details())
    print("Check output shape / interpreter.get_output_details()")
    print(interpreter.get_output_details())
    #
    # 動作確認
    #
    # 推論用のデータセットのロード (学習用と推定用の両方)
    loaded_dataset = record_dataset(
        dataset_estimate_app_name, SPLIT_ALL, count_estimate["record_bytes"])
    #
    # バッチ用に１次元追加する
    loaded_dataset = loaded_dataset.batch(batch_size).map(parse_batch)
    #
    print("Showing prediction, teacher and input for each position")
    for x_batch, y_batch, _ in loaded_dataset:
        # バッチごとに推論
        predict_batch = model_3d.predict(x_batch)
        # 表示が多くなったら打ち切り用のフラグをクリアする
        loop_pos = 0
        # バッチ内の各要素を1件ずつ表示
        for x, y, p in zip(x_batch, y_batch, predict_batch):
            print("predict:", p.item())          # モデル出力
            print("teacher:", y.numpy().item())  # 正解ラベル
            print_batch_data(channel_max, x)     # 盤面
            print("")
            loop_pos = loop_pos + 1
            if 3 <= loop_pos:
                # 3件表示したら終了
                break
    #
    # app の assets にコピーする (中身が同じならコピーしない。試しの model ではコピーしない)
    if copy_assets:
        copy_to_assets([android_model_name, android_batch_model_name])
    else:
        print(f"Trial model, not copied to app assets: {android_model_name}")


def copy_to_assets(paths: list[str], assets_dir: str = ASSETS_DIR) -> list[str]:
    """model のファイルを app の assets フォルダにコピーする。

    assets に同じ名前のファイルがあり、中身も同じならコピーしない (新しくなったときだけコピーする)。
    コピーは作りかけの名前で書いてから本来の名前に変えるので、途中で止まっても壊れたファイルは残らない。

    Args:
        paths: コピーするファイル (model.tflite と model_batch.tflite)。
        assets_dir: コピー先のフォルダ。

    Returns:
        コピーしたファイル (コピー先の名前) のリスト。
    """
    copied = []
    for path in paths:
        dst = os.path.join(assets_dir, os.path.basename(path))
        if os.path.exists(dst) and filecmp.cmp(path, dst, shallow=False):
            print(f"Skipped copy: {dst} is identical to {path}")
            continue
        save_atomic(dst, lambda name, src=path: shutil.copy2(src, name))
        print(f"Copied {path} to {dst}")
        copied.append(dst)
    return copied

def print_batch_data(channel_max, data_inp):
    """1 局面分の入力を、チャネルごとに盤面の形で表示する。

    Args:
        channel_max: 表示するチャネル数。
        data_inp: 1 局面分の入力 (形状は (9, 9, channel_max)。添字は [x, y, チャネル])。
    """
    for ch in range(channel_max):
        print(f"\tlayer={ch}")
        for y in range(9):
            print("\t\t", end="")
            for x in range(9):
                print(f" {data_inp[x, y, ch]:+1.1f}".replace("+", " "), end="")
            print()
        if 5 < ch:
            break  # 一定以上チャネルを表示したら終了


if __name__ == "__main__":
    # 実行されたら、config.properties の app.model.kind で選んだ model を学習する (A007RunPython から呼ばれる)
    if model_kind() == MODEL_KIND_RESNET:
        import A002_create_resnet
        A002_create_resnet.main()
    else:
        import A003_create_resnet_se_attn
        A003_create_resnet_se_attn.main(model_kind())
