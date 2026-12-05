import json
import numpy as np
import os
import pathlib
from prop import get_prop
from prop import to_dataset_pass
from prop import to_base_pass
from prop import to_bin_pass
import re
import random
import shutil
import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models
import time
from tqdm import tqdm
import zipfile

def zip_list_generator(app_name: str, channel_max: int):
    """zip ファイルから入力と教師信号と学習の重みを 1 局面ずつ返すジェネレータ。

    bin フォルダにある inp_*.zip と out_*.zip (と wgt_*.zip) の組を、zip の順番と
    zip 内の局面の順番の両方をシャッフルしてから読み出す。
    wgt_*.zip が無い場合 (古い A007DBWrite (旧 A006DBWrite) で作った場合) は重みを 1.0 にする。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。
            tf.data から呼ばれる場合は bytes で渡される。
        channel_max: 入力のチャネル数 (app.channel.max の値)。

    Yields:
        (入力, 教師信号, 重み) のタプル。
        入力は形状 (9, 9, channel_max)、教師信号は形状 (1,)、重みは形状 () の float32 の配列。

    Raises:
        FileNotFoundError: inp_*.zip に対応する out_*.zip が無い場合。
    """
    #
    if isinstance(app_name, bytes):
        app_name = app_name.decode('utf-8')
    #
    bin_name = to_bin_pass(app_name)
    #
    file_keys = {}
    for f in os.listdir(bin_name):
        match = re.search(r"inp_(\d+\.zip)", f)
        if match:
            inp_name = f"{bin_name}/inp_{match.group(1)}"
            out_name = f"{bin_name}/out_{match.group(1)}"
            #
            # inp_nameは os.listdir()で見つけたのでチェック不要
            if not pathlib.Path(out_name).exists():
                raise FileNotFoundError(out_name)
            file_keys[inp_name] = out_name
    #
    # zip の順番をシャッフル
    keys = list(file_keys.items())
    random.shuffle(keys)
    #
    pbar = tqdm(keys, desc="Reading")
    for inp_name, out_name in pbar:
        pbar.set_description(f"{inp_name}")
        #
        with zipfile.ZipFile(inp_name, 'r') as f:
            b_data = f.read('raw_data.bin')
            data_inp = np.frombuffer(b_data, dtype=np.float32)
            data_inp = data_inp.reshape(-1, 9, 9, channel_max)

        with zipfile.ZipFile(out_name, 'r') as f:
            b_data = f.read('raw_data.bin')
            label = np.frombuffer(b_data, dtype=np.float32)
            label = label.reshape(-1, 1)
        #
        # 学習の重み (多くの対局に出てきた局面ほど重い)
        wgt_name = inp_name.replace("/inp_", "/wgt_")
        if pathlib.Path(wgt_name).exists():
            with zipfile.ZipFile(wgt_name, 'r') as f:
                b_data = f.read('raw_data.bin')
                weight = np.frombuffer(b_data, dtype=np.float32)
        else:
            weight = np.ones(label.shape[0], dtype=np.float32)
        #
        # zip 内シャッフル
        n = data_inp.shape[0]
        idx = np.arange(n)
        np.random.shuffle(idx)
        #
        data_inp = data_inp[idx]
        label = label[idx]
        weight = weight[idx]
        #
        for i in range(n):
            yield data_inp[i], label[i], weight[i]


def create_database(app_name: str):
    """bin フォルダの zip から tf.data.Dataset を作り、GZIP 圧縮で保存する。

    呼び出し元で、dataset が存在しない場合だけ呼ぶこと。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。
            保存先は to_dataset_pass(app_name) になる。
    """
    #
    # channel max 値を得る
    channel_max = int(get_prop("app.channel.max"))
    print(f"main channel_max={channel_max}")
    #
    # 名前単位の tf.data.Dataset の作成
    dataset = tf.data.Dataset.from_generator(
        zip_list_generator,
        args=[app_name, channel_max],
        output_signature=(
            tf.TensorSpec(shape=(9, 9, channel_max), dtype=tf.float32),
            tf.TensorSpec(shape=(1,), dtype=tf.float32),
            tf.TensorSpec(shape=(), dtype=tf.float32)
        )
    )
    #
    # データの形状（Shape）を確認
    for x, y, w in dataset.take(1):
        print("output の形状 (バッチサイズ, 次元1, 次元2, 次元3):", x.shape)
        print("output のdtype", x.dtype)
        print("label の形状 (バッチサイズ, 次元1):", y.shape)
        print("label のdtype", y.dtype)
        print("weight の値", w.numpy())
    #
    save_dataset(dataset, to_dataset_pass(app_name))
    #


def load_database(dataset_name: str) -> tf.data.Dataset:
    """create_database() で保存した dataset をロードする。

    Args:
        dataset_name: dataset のフォルダのパス (to_dataset_pass() の値)。

    Returns:
        (入力, 教師信号, 重み) を要素とする tf.data.Dataset。
        入力は形状 (9, 9, channel_max)、教師信号は形状 (1,)、重みは形状 () の float32。
        重みの無い古い dataset は、重みを 1.0 にして返す。
    """
    #
    # channel max値を得る
    channel_max = int(get_prop("app.channel.max"))
    print(f"main channel_max={channel_max}")
    #
    # データセットのロード
    # (element_spec は保存時のものを使う。重みの有無で要素の数が違うため)
    print(f"load dataset={dataset_name} start")
    dataset = tf.data.Dataset.load(
            dataset_name,
            compression="GZIP")  # 必ず保存時と同じ形式を指定
    if len(dataset.element_spec) == 2:
        # 重みの無い古い dataset
        dataset = dataset.map(
            lambda x, y: (x, y, tf.constant(1.0, dtype=tf.float32)),
            num_parallel_calls=tf.data.AUTOTUNE)
    x_spec = dataset.element_spec[0]
    if x_spec.shape[-1] != channel_max:
        raise ValueError(f"チャネル数が違います: dataset={x_spec.shape}, channel_max={channel_max}")
    print(f"load dataset={dataset_name} end")
    return dataset


# 推定用 (検証用) にする割合の分母。ハッシュ値をこの数で割った余りが 0 の局面を推定用にする (1/20 = 5%)
VALIDATION_BUCKETS = 20


def is_validation(x, y, w=None):
    """局面を推定用 (検証用) にするかどうかを、入力のハッシュ値で決める。

    入力の中身だけで決まるので、dataset の読み込み順に関係なく、
    同じ局面は必ず同じ側 (学習用か推定用) になる。

    Args:
        x: 1 局面分の入力 (形状は (9, 9, channel_max))。
        y: 1 局面分の教師信号 (使わない)。
        w: 1 局面分の学習の重み (使わない)。

    Returns:
        推定用にする場合は True のスカラーの tf.Tensor。
    """
    bucket = tf.strings.to_hash_bucket_fast(tf.io.serialize_tensor(x), VALIDATION_BUCKETS)
    return tf.equal(bucket, 0)


def is_training(x, y, w=None):
    """局面を学習用にするかどうかを決める (is_validation() の逆)。

    Args:
        x: 1 局面分の入力 (形状は (9, 9, channel_max))。
        y: 1 局面分の教師信号 (使わない)。
        w: 1 局面分の学習の重み (使わない)。

    Returns:
        学習用にする場合は True のスカラーの tf.Tensor。
    """
    return tf.logical_not(is_validation(x, y, w))


def to_validation_pass(app_name: str) -> str:
    """推定用 (検証用) の dataset のフォルダのパスを返す。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。

    Returns:
        to_dataset_pass(app_name) の後ろに "_val" を付けたパス。
    """
    return f"{to_dataset_pass(app_name)}_val"


def to_training_pass(app_name: str) -> str:
    """学習用の dataset のフォルダのパスを返す。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。

    Returns:
        to_dataset_pass(app_name) の後ろに "_train" を付けたパス。
    """
    return f"{to_dataset_pass(app_name)}_train"


def save_dataset(dataset: tf.data.Dataset, dataset_name: str):
    """dataset を GZIP 圧縮で保存する。

    途中で止まっても壊れたフォルダが残らないように、一時フォルダに保存してから名前を変える。

    Args:
        dataset: 保存する dataset。
        dataset_name: 保存先のフォルダのパス。
    """
    tmp_name = f"{dataset_name}_tmp"
    if pathlib.Path(tmp_name).exists():
        shutil.rmtree(tmp_name)  # 前回途中で止まった残りを消す
    print(f"save {dataset_name} start")
    tf.data.Dataset.save(dataset, tmp_name, compression="GZIP")
    os.rename(tmp_name, dataset_name)
    print(f"save {dataset_name} end")


def create_validation_database(app_name: str):
    """保存済みの dataset から推定用 (検証用) の局面だけを取り出して保存する。

    呼び出し元で、推定用の dataset が存在しない場合だけ呼ぶこと。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。
            保存先は to_validation_pass(app_name) になる。
    """
    dataset = load_database(to_dataset_pass(app_name)).filter(is_validation)
    save_dataset(dataset, to_validation_pass(app_name))


def create_training_database(app_name: str):
    """保存済みの dataset から学習用の局面だけを取り出して保存する。

    学習のたびに全局面のハッシュ値を計算しないように、一度だけ分けて保存しておく。
    呼び出し元で、学習用の dataset が存在しない場合だけ呼ぶこと。

    Args:
        app_name: config.properties のプロパティ名 (例: "app.db.total")。
            保存先は to_training_pass(app_name) になる。
    """
    dataset = load_database(to_dataset_pass(app_name)).filter(is_training)
    save_dataset(dataset, to_training_pass(app_name))


def count_dataset(dataset: tf.data.Dataset) -> int:
    """dataset の件数を数える。

    件数が分かっている場合はそれを使い、分からない場合は最後まで読んで数える。

    Args:
        dataset: 件数を数える dataset (有限であること)。

    Returns:
        dataset の件数。
    """
    size = int(dataset.cardinality().numpy())
    if size >= 0:
        return size
    return int(dataset.reduce(np.int64(0), lambda count, _: count + 1).numpy())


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
        # 訓練開始時を最初の基準時間にする
        self.last_saved_time = time.time()

    def on_epoch_end(self, epoch, logs=None):
        """epoch の終わりに呼ばれ、前回の保存から一定時間が経っていれば保存する。

        保存するファイル名は model_time_checkpoint_epoch_{epoch + 1}.keras。

        Args:
            epoch: 終わった epoch の番号 (0 始まり)。
            logs: Keras から渡される指標 (使わない)。
        """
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
            print(f"\n[時間経過保存] 約 {total_elapsed_minutes} 分が経過した: {filepath}")
            #
            # 基準時間を更新
            self.last_saved_time = current_time


def se_block(input_tensor, ratio=4):
    """Squeeze-and-Excitation ブロック。

    今どの駒が勝敗に直結しているかを、チャネルごとに動的に重み付けする。

    Args:
        input_tensor: 入力のテンソル (形状は (バッチ, 縦, 横, チャネル))。
        ratio: チャネル数を絞る割合。中間の Dense の大きさは チャネル数 // ratio (最小 1)。

    Returns:
        チャネルごとに重みを掛けたテンソル (形状は input_tensor と同じ)。
    """
    filters = input_tensor.shape[-1]
    reduced = max(1, filters // ratio)
    x = layers.GlobalAveragePooling2D()(input_tensor)
    x = layers.Reshape((1, 1, filters))(x)
    x = layers.Dense(reduced, activation='relu', kernel_initializer='he_normal')(x)
    x = layers.Dense(filters, activation='sigmoid', kernel_initializer='he_normal')(x)
    #
    return layers.Multiply()([input_tensor, x])


def FusedMBConv(inputs, filters, expansion, kernel_size, strides):
    """Fused-MBConv (MobileNetV4 の高速ブロック)。

    Expansion と Depthwise をまとめた通常の畳み込みのあと、1x1 の畳み込みで
    filters チャネルに戻す。expansion が 1 の場合は、1x1 の畳み込み (Projection)
    を行わずに畳み込み 1 回だけにする。

    Args:
        inputs: 入力のテンソル (形状は (バッチ, 縦, 横, チャネル))。
        filters: 出力のチャネル数。
        expansion: チャネルを広げる倍率。1 の場合は広げない。
        kernel_size: 畳み込みのカーネルの大きさ。
        strides: 畳み込みのストライド。

    Returns:
        出力のテンソル。strides が 1 で入力と出力のチャネル数が同じ場合は、
        expansion に関係なく入力を足した残差接続になる。
    """
    in_channels = inputs.shape[-1]
    x = inputs
    #
    # Expansion + Conv
    if expansion != 1:
        x = layers.Conv2D(
            in_channels * expansion,
            kernel_size,
            strides=strides,
            padding='same',
            use_bias=False,
            kernel_initializer='he_normal')(x)
        x = layers.BatchNormalization()(x)
        x = layers.Activation(tf.keras.activations.hard_swish)(x)
        #
        # Projection (広げたチャネルを filters に戻す)
        x = layers.Conv2D(
            filters,
            1,
            padding='same',
            use_bias=False,
            kernel_initializer='he_normal')(x)
        x = layers.BatchNormalization()(x)
    else:
        # 広げないので、畳み込みで直接 filters にする (Projection は不要)
        x = layers.Conv2D(
            filters,
            kernel_size,
            strides=strides,
            padding='same',
            use_bias=False,
            kernel_initializer='he_normal')(x)
        x = layers.BatchNormalization()(x)
        x = layers.Activation(tf.keras.activations.hard_swish)(x)
    #
    # Skip (expansion が 1 の場合も、条件を満たせば残差接続を付ける)
    if strides == 1 and in_channels == filters:
        x = layers.Add()([inputs, x])

    return x

def MBConv(inputs, filters, expansion, kernel_size, strides, se_ratio=4):
    """MBConv (Inverted Residual) ブロック。

    1x1 の畳み込みでチャネルを広げ、Depthwise 畳み込みと SE ブロックを通したあと、
    1x1 の畳み込みで filters チャネルに戻す。

    Args:
        inputs: 入力のテンソル (形状は (バッチ, 縦, 横, チャネル))。
        filters: 出力のチャネル数。
        expansion: チャネルを広げる倍率。
        kernel_size: Depthwise 畳み込みのカーネルの大きさ。
        strides: Depthwise 畳み込みのストライド。
        se_ratio: SE ブロックでチャネル数を絞る割合。

    Returns:
        出力のテンソル。strides が 1 で入力と出力のチャネル数が同じ場合は、
        入力を足した残差接続になる。
    """
    in_channels = inputs.shape[-1]
    x = inputs

    # Expansion
    x = layers.Conv2D(in_channels * expansion, 1, padding='same',
                      use_bias=False, kernel_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    x = layers.Activation(tf.keras.activations.hard_swish)(x)

    # Depthwise
    x = layers.DepthwiseConv2D(kernel_size, strides=strides, padding='same',
                               use_bias=False, depthwise_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    x = layers.Activation(tf.keras.activations.hard_swish)(x)

    # SE
    x = se_block(x, ratio=se_ratio)

    # Projection
    x = layers.Conv2D(filters, 1, padding='same',
                      use_bias=False, kernel_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)

    # Skip
    if strides == 1 and in_channels == filters:
        x = layers.Add()([inputs, x])

    return x


# value head で 1x1 の畳み込みで絞るチャネル数 (Flatten 後は 81 x この値)
VALUE_HEAD_CHANNELS = 4

# value head の中間の Dense のユニット数
VALUE_HEAD_UNITS = 256


def build_mobilenetv5_regression(
        input_shape: tuple[int, int, int],
        num_classes: int) -> models.Model:
    """(9, 9, channel_max) の入力から勝率を推定する MobileNet 風の model を作る。

    Fused-MBConv と MBConv (SE 付き) を重ね、value head (1x1 の畳み込み、Flatten、
    Dense) のあとに Dense と sigmoid で 0.0～1.0 の値を出力する。

    Args:
        input_shape: 入力の形状 (縦, 横, チャネル数)。通常は (9, 9, channel_max)。
        num_classes: 出力の数。勝率だけを出力する場合は 1。

    Returns:
        コンパイル前の Keras の model。
    """
    #
    # 入力層
    inputs = layers.Input(shape=input_shape, dtype=tf.float32)
    x = inputs
    #
    # 初期の並列・特徴抽出層 (Inputが小さいためストライド1)
    x = layers.Conv2D(32, kernel_size=3, strides=1, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    x = layers.Activation(tf.keras.activations.hard_swish)(x)
    #
    # Fused-MBConv
    x = FusedMBConv(x, filters=32 , expansion=1, kernel_size=3, strides=1)
    x = FusedMBConv(x, filters=64 , expansion=2, kernel_size=3, strides=1)
    x = FusedMBConv(x, filters=64 , expansion=2, kernel_size=3, strides=1)
    #
    # MBConv + SE
    x = MBConv(     x, filters=96 , expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = MBConv(     x, filters=128, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = MBConv(     x, filters=128, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    #
    # MBConv deep
    x = MBConv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = MBConv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    # 学習不足 (学習と推定用の損失の差が小さい) だったので MBConv を 2 層足した
    # (入出力が同じ 160 チャネルなので残差接続になる)
    x = MBConv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = MBConv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    # 精度が低い場合は MBConv をもう一層足す
    #
    # 出力層 (value head)
    #   GlobalAveragePooling は 81 マスの平均を取るので「どのマスに何があるか」が消える。
    #   1x1 の畳み込みでチャネルを絞ってから Flatten し、マスごとの特徴を Dense に渡す
    x = layers.Conv2D(VALUE_HEAD_CHANNELS, kernel_size=1, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    x = layers.Activation(tf.keras.activations.hard_swish)(x)
    x = layers.Flatten()(x)  # 9 x 9 x VALUE_HEAD_CHANNELS
    x = layers.Dense(VALUE_HEAD_UNITS, activation='relu', kernel_initializer='he_normal')(x)
    #
    # 学習不足 (学習と推定用の損失の差が小さい) なので Dropout は使わない
    #
    x = layers.Dense(
        num_classes,
        activation=None,
        kernel_initializer='glorot_uniform')(x)
    # sigmoid で結果を 0.0～1.0 にする
    x = layers.Activation('sigmoid')(x)
    #
    # model の定義
    model = models.Model(inputs=inputs, outputs=x)
    return model


def main():
    """メイン処理。dataset の作成、学習、Android 用 model への変換と動作確認を行う。

    1. dataset (estimate, total, remain) が無ければ bin フォルダから作る。
    2. total と remain から、入力のハッシュ値で約 5% を推定用 (検証用)、残りを学習用として
       それぞれ取り出して保存する (保存済みの dataset が無い場合だけ)。
    3. 学習用の total と remain を混ぜた dataset で学習し、
       推定用の dataset で毎 epoch の val_loss を出す。
       早期終了と学習率の調整は val_loss で判断する
       (model.keras と model.tflite の両方がある場合は学習しない)。
    4. model を model.keras と SavedModel で保存し、model.tflite に変換する。
    5. estimate の dataset (初期局面から数手) で推論し、教師信号と並べて表示する。
    """
    #
    # ベースのフォルダを決める
    dataset_estimate_app_name = "app.db.estimate"
    dataset_app_name = "app.db.total"
    dataset_remain_name = "app.db.remain"
    #
    channel_max = int(get_prop("app.channel.max"))
    base_dir = to_base_pass("app.db.eval")
    model_name = f"{base_dir}/model.keras"
    model_name_savedmodel = f"{base_dir}/model_savedmodel"
    check_point = f"{base_dir}/time_checkpoints"
    android_model_name = f"{base_dir}/model.tflite"
    history_nam_base = f"{base_dir}/history"
    #
    # BATCH_SIZE は元が1024単位でデータを構成しているので
    BATCH_SIZE  = 1024
    #
    # BUFFER_SIZE は BATCH_SIZE より大きくする必要がある
    BUFFER_SIZE = 3000
    #
    # 残す側のレートをどの程度取るか？
    REMAIN_RATE = 0.2
    #
    if not pathlib.Path(to_dataset_pass(dataset_estimate_app_name)).exists():
        # 結果確認用のデータセットの生成
        create_database(dataset_estimate_app_name)
    #
    if not pathlib.Path(to_dataset_pass(dataset_app_name)).exists():
        # データセットの生成
        create_database(dataset_app_name)
    #
    if not pathlib.Path(to_dataset_pass(dataset_remain_name)).exists():
        # 優先度の低いデータセットの生成
        create_database(dataset_remain_name)
    #
    # 推定用 (検証用) と学習用のデータセットの生成 (推定用は全体の約 5% をハッシュ値で選ぶ)
    # ⇒ 一度だけ分けて保存しておき、学習のたびにハッシュ値を計算しないようにする
    for app_name in [dataset_app_name, dataset_remain_name]:
        if not pathlib.Path(to_validation_pass(app_name)).exists():
            create_validation_database(app_name)
        if not pathlib.Path(to_training_pass(app_name)).exists():
            create_training_database(app_name)
    #
    # データセットのロード
    # ⇒ 一旦セーブしたものを使うことでメモリの大量消費を防ぐ
    loaded_dataset = load_database(to_training_pass(dataset_app_name))
    loaded_remains = load_database(to_training_pass(dataset_remain_name))
    val_dataset = load_database(to_validation_pass(dataset_app_name))
    val_remains = load_database(to_validation_pass(dataset_remain_name))
    #
    print(f"読み込んだdatasetの型:{loaded_dataset.element_spec}")
    print(f"読み込んだdatasetの型:{loaded_remains.element_spec}")
    #
    # データの個数の取得
    val_dataset_size = count_dataset(val_dataset)
    val_remains_size = count_dataset(val_remains)
    train_dataset_size = count_dataset(loaded_dataset)
    train_remains_size = count_dataset(loaded_remains)
    if (val_dataset_size <= 0) or (train_dataset_size <= 0):
        raise ValueError(f"データが足りません: train={train_dataset_size}, val={val_dataset_size}")
    steps_per_epoch = int((train_dataset_size + train_remains_size * REMAIN_RATE) / BATCH_SIZE)
    rate =  train_dataset_size / (train_dataset_size + train_remains_size * REMAIN_RATE)
    print(f"学習用の件数: total={train_dataset_size:,}, remain={train_remains_size:,}, step_per_epoch={steps_per_epoch:,}, rate={rate}")
    #
    # 推定用は、学習用と同じ割合 (remain は REMAIN_RATE だけ) になるように混ぜる。
    # 毎 epoch 同じ局面で評価するので、シャッフルしない
    val_remains_used = int(val_remains_size * REMAIN_RATE)
    val_dataset = val_dataset.concatenate(val_remains.take(val_remains_used))
    val_dataset = val_dataset.batch(BATCH_SIZE).prefetch(tf.data.AUTOTUNE)
    print(f"推定用の件数: total={val_dataset_size:,}, remain={val_remains_used:,} (全 {val_remains_size:,} 件のうち)")
    #
    # 無限リピート＆バッファシャッフル状態にする (推定用の局面は保存時に除いてある)
    loaded_dataset = loaded_dataset.shuffle(buffer_size=BUFFER_SIZE, reshuffle_each_iteration=True).repeat()
    loaded_remains = loaded_remains.shuffle(buffer_size=BUFFER_SIZE, reshuffle_each_iteration=True).repeat()
    #
    # 混合比率の計算
    loaded_dataset = tf.data.Dataset.sample_from_datasets(
        datasets=[loaded_dataset, loaded_remains],
        weights=[rate, 1 - rate],
        stop_on_empty_dataset=False
    )
    #
    # AUTOTUNE にする
    loaded_dataset = loaded_dataset.batch(BATCH_SIZE)
    loaded_dataset = loaded_dataset.prefetch(tf.data.AUTOTUNE)
    #
    print(f"変化したdatasetの型:{loaded_dataset.element_spec}")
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
            if (3 <= loop_pos):
                # 3件表示したら終了
                break
        # バッチ１個表示したら終了
        break
    #
    # 混合精度ポリシーを有効化
    #   TensorFlowでは、model を構築する前にグローバルなポリシー
    #   を設定するだけで、内部のレイヤーが自動的に mixed_float16
    #   で実行されるようになります。
    #   float16の場合 約6.10 × 10^-5
    #   float32の場合 約1.18 * 10^-38
    # ※ LiteRT は FP16 を嫌うため、以下は削除(float32にする)
    # policy = tf.keras.mixed_precision.Policy('mixed_float16')
    # tf.keras.mixed_precision.set_global_policy(policy)
    tf.keras.mixed_precision.set_global_policy('float32')
    #
    #
    model_3d = None
    if pathlib.Path(model_name).exists():
        #
        # model のファイルが存在するなら、それを使う
        model_3d = tf.keras.models.load_model(
            model_name, safe_mode=False)
    else:
        #
        # model の作成
        model_3d = build_mobilenetv5_regression(
            # 入力サイズ: [縦9, 横9, channel_max チャンネル]
            input_shape = (9, 9, channel_max),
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
    learning_rate_adamw = 1e-3   # 学習率(def: 0.001)
    weight_decay        = 1e-3   # 重み減衰 (Keras の AdamW は 学習率 x この値 で減衰する)
    learning_rate_last  = 1e-6   # 学習率の最低値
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

    # モデルが存在 する 場合でかつandroid用のmodelが存在 する 場合 ⇒ 学習しない
    # モデルが存在しない場合でかつandroid用のmodelが存在 する 場合 ⇒ 学習
    # モデルが存在 する 場合でかつandroid用のmodelが存在しない場合 ⇒ 学習
    # モデルが存在しない場合でかつandroid用のmodelが存在しない場合 ⇒ 学習
    if not pathlib.Path(model_name).exists() or not pathlib.Path(android_model_name).exists():
        #
        # 最適化アルゴリズムの指定
        #    Adam: Adaptive Moment Estimation
        #    AdamW: + Weight Decay
        #    SGD: 確率的勾配降下法
        optAdamW = tf.keras.optimizers.AdamW(
            learning_rate=learning_rate_adamw, # 学習率の指定
            weight_decay=weight_decay)   # 重み減衰
        #
        # BatchNormalization の gamma/beta とバイアスには重み減衰を掛けない
        # (optimizer が build される前 = fit() の前に呼ぶ必要がある)
        optAdamW.exclude_from_weight_decay(var_names=["gamma", "beta", "bias"])
        #
        #
        # model の訓練方法の指定
        model_3d.compile(
            #
            # 最適化アルゴリズム
            optimizer=optAdamW,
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
                reduce_lr],         # 学習が進まないなときに学習率を下げる
            steps_per_epoch=steps_per_epoch)  # 1 epoch あたりのサンプル数
        #
        #
        # 実行結果の保存
        history_name = f"{history_nam_base}.json"
        with open(history_name, 'w') as f:
            json.dump(history.history, f)
        print(f"history を {history_name} に保存しました。")
        #
        # 保存
        model_3d.save(model_name)
        print(f"model を {model_name} に保存しました。")
        #
        # 保存
        model_3d.export(model_name_savedmodel)
        print(f"model を {model_name_savedmodel} に保存しました。")
    #
    #
    # コンバーターの初期化（SavedModelやKeras model から）
    converter = tf.lite.TFLiteConverter.from_keras_model(model_3d)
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
    # 量子化は使わない（float32 のまま）
    converter.optimizations = []
    #
    # FP16 を禁止（LiteRT は FP16 を嫌う）
    converter.target_spec.supported_types = [tf.float32]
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
    with open(android_model_name, 'wb') as f:
        f.write(tflite_model)
    print(f"Android用を {android_model_name} に保存")
    #
    #
    # シグネチャが付いているかを確認する
    interpreter = tf.lite.Interpreter(model_path=android_model_name)
    print("signatures を確認する / interpreter.get_signature_list()")
    print(interpreter.get_signature_list())
    print("入力 shape を確認する / interpreter.get_input_details()")
    print(interpreter.get_input_details())
    print("出力 shape を確認する / interpreter.get_output_details()")
    print(interpreter.get_output_details())
    #
    # 動作確認
    #
    # 推論用のデータセットのロード
    loaded_dataset = load_database(to_dataset_pass(dataset_estimate_app_name))
    #
    # バッチ用に１次元追加する
    loaded_dataset = loaded_dataset.batch(BATCH_SIZE)
    #
    print("入力・教師信号・推論を交互に表示する")
    for x_batch, y_batch, _ in loaded_dataset:
        # バッチごとに推論
        pred_batch = model_3d.predict(x_batch)
        # バッチ内の各要素を1件ずつ表示
        for x, y, p in zip(x_batch, y_batch, pred_batch):
            print("predict:", p.item())          # モデル出力
            print("teacher:", y.numpy().item())  # 正解ラベル
            print_batch_data(channel_max, x)     # 盤面
            print("")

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
        if (5 < ch):
            break  # 一定以上チャネルを表示したら終了

if __name__ == "__main__":
    main()
#
