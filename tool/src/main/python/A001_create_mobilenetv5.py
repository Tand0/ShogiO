"""MobileNet 系の model で勝率を学習し、Android 用の tflite に変換する。

学習、保存、tflite への変換、動作確認は A001_create.py の main() を使う。
このファイルにあるのは model の構造 (Fused-mb_conv と mb_conv (SE 付き)) だけ。
結果は app.db.eval のフォルダに置く。

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A001_create_mobilenetv5.py
"""
import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models

import A001_create as base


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


def fused_mb_conv(inputs, filters, expansion, kernel_size, strides):
    """Fused-mb_conv (MobileNetV4 の高速ブロック)。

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

def mb_conv(inputs, filters, expansion, kernel_size, strides, se_ratio=4):
    """mb_conv (Inverted Residual) ブロック。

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


def build_mobile_net_v5_regression(
        input_shape: tuple[int, int, int],
        num_classes: int) -> models.Model:
    """(9, 9, channel_max) の入力から勝率を推定する MobileNet 風の model を作る。

    Fused-mb_conv と mb_conv (SE 付き) を重ね、value head (A001_create.value_head()) で
    0.0～1.0 の値を出力する。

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
    # Fused-mb_conv
    x = fused_mb_conv(x, filters=32 , expansion=1, kernel_size=3, strides=1)
    x = fused_mb_conv(x, filters=64 , expansion=2, kernel_size=3, strides=1)
    x = fused_mb_conv(x, filters=64 , expansion=2, kernel_size=3, strides=1)
    #
    # mb_conv + SE
    x = mb_conv(     x, filters=96 , expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = mb_conv(     x, filters=128, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = mb_conv(     x, filters=128, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    #
    # mb_conv deep
    x = mb_conv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = mb_conv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    # 学習不足 (学習と推定用の損失の差が小さい) だったので mb_conv を 2 層足した
    # (入出力が同じ 160 チャネルなので残差接続になる)
    x = mb_conv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    x = mb_conv(     x, filters=160, expansion=2, kernel_size=3, strides=1, se_ratio=4)
    # 精度が低い場合は mb_conv をもう一層足す
    #
    # 出力層 (value head)
    x = base.value_head(x, num_classes)
    #
    # model の定義
    return models.Model(inputs=inputs, outputs=x)


def main():
    """A001_create.py の main() で、MobileNet 系の model を学習して変換する。

    結果は app.db.eval のフォルダに置く (model.keras、model.tflite、model_batch.tflite、history など)。
    """
    base.main(build_fn=build_mobile_net_v5_regression)


if __name__ == "__main__":
    main()
