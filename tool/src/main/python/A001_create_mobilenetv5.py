"""今の model (A003 の SE + Transformer) の畳み込みの一部を、MobileNet 風に軽くした model で勝率を学習する (試し)。

残差ブロックの 2 つ目の 3x3 の畳み込みだけを、Depthwise の 3x3 と 1x1 の畳み込みに替える。
替えた畳み込みは計算量が約 1/8 になるので、そのぶん残差ブロックを増やす (10 → MOBILE_BLOCKS)。
それ以外 (チャネル数、SE、Transformer、value head) は今の model と同じ部品を使うので、
違いは残差ブロックの中身と数だけになる。

model の構造:
  入力 (9, 9, channel_max)
  -> 3x3 の畳み込み (RESNET_FILTERS チャネル)、BN、ReLU
  -> SE 付きの残差ブロック x MOBILE_BLOCKS
       (3x3 の畳み込み、BN、ReLU、
        Depthwise の 3x3 の畳み込み、BN、ReLU、1x1 の畳み込み、BN、SE、入力を足す、ReLU)
  -> Transformer のブロック x ATTN_LAYERS (A003_create_resnet_se_attn.py と同じ)
  -> value head (A001_create.value_head())

Depthwise は計算量のわりにメモリの読み書きが多いので、GPU では計算量ほど速くならない。
学習する前に、実機で推論の時間を測って、ブロックの数を決めること。

A000All からは使わない。学習、保存、tflite への変換、動作確認は A001_create.py の main() を使う。
結果は app.model.dir の横の「名前 + _mobile + ブロックの数」(例: E:/assets/result/resnet_mobile14) に置き、
app の assets にはコピーしない (アプリの model は変わらない)。

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A001_create_mobilenetv5.py       # MOBILE_BLOCKS ブロック
  wsl -e ../../../../.venv/bin/python A001_create_mobilenetv5.py 18    # 18 ブロック
"""
import functools
import sys

import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models

import A001_create as base
import A003_create_resnet_se_attn as se_attn

# 残差ブロックの数 (今の model は 10)
MOBILE_BLOCKS = 14


def mobile_residual_block(inputs, filters: int):
    """A003 の se_residual_block() の、2 つ目の 3x3 の畳み込みを Depthwise と 1x1 に替えたもの。

    Args:
        inputs: 入力のテンソル。チャネル数は filters と同じであること。
        filters: 畳み込みのチャネル数。

    Returns:
        出力のテンソル (形状は入力と同じ)。
    """
    x = layers.Conv2D(filters, 3, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(inputs)
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    # Depthwise (チャネルごとに、周りのマスを見る)
    x = layers.DepthwiseConv2D(3, padding='same', use_bias=False,
                               depthwise_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    # 1x1 の畳み込み (マスごとに、チャネルを混ぜる)
    x = layers.Conv2D(filters, 1, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    # 最初はブロックが何もしない (入力をそのまま通す) ように、gamma を 0 にする (A002 と同じ)
    x = layers.BatchNormalization(gamma_initializer='zeros')(x)
    x = se_attn.se_block(x, filters)
    x = layers.Add()([inputs, x])
    x = layers.ReLU()(x)
    return x


def build_mobile_net_v5_regression(
        input_shape: tuple[int, int, int],
        num_classes: int,
        blocks: int | None = None,
        filters: int | None = None) -> models.Model:
    """(9, 9, channel_max) の入力から勝率を推定する、畳み込みの一部を軽くした model を作る。

    Args:
        input_shape: 入力の形状 (縦, 横, チャネル数)。通常は (9, 9, channel_max)。
        num_classes: 出力の数。勝率だけを出力する場合は 1。
        blocks: 残差ブロックの数。None の場合は MOBILE_BLOCKS。
        filters: チャネル数。None の場合は今の model と同じ。

    Returns:
        コンパイル前の Keras の model。
    """
    if blocks is None:
        blocks = MOBILE_BLOCKS
    if filters is None:
        filters = se_attn.RESNET_FILTERS
    inputs = layers.Input(shape=input_shape, dtype=tf.float32)
    x = layers.Conv2D(filters, 3, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(inputs)
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    for _ in range(blocks):
        x = mobile_residual_block(x, filters)
    #
    # Transformer (今の model と同じ)
    rows, cols = input_shape[0], input_shape[1]
    tokens = layers.Reshape((rows * cols, filters))(x)
    tokens = se_attn.PositionEmbedding()(tokens)
    for _ in range(se_attn.ATTN_LAYERS):
        tokens = se_attn.transformer_block(tokens, filters)
    x = layers.Reshape((rows, cols, filters))(tokens)
    #
    # 出力層 (value head)
    x = base.value_head(x, num_classes)
    return models.Model(inputs=inputs, outputs=x)


def parse_blocks(argv: list[str]) -> int:
    """1 番目の引数から残差ブロックの数を決める。

    Args:
        argv: sys.argv。

    Returns:
        残差ブロックの数 (引数が無ければ MOBILE_BLOCKS)。

    Raises:
        ValueError: 1 以上の整数ではない場合。
    """
    blocks = int(argv[1]) if len(argv) > 1 else MOBILE_BLOCKS
    if blocks < 1:
        raise ValueError(f"blocks must be 1 or more: {blocks}")
    return blocks


def result_dir_of(model_dir: str, blocks: int) -> str:
    """結果のフォルダ。構造の違う model.keras の続きから学習しないように、ブロックの数ごとに分ける。

    Args:
        model_dir: 今の ResNet の結果のフォルダ (app.model.dir)。
        blocks: 残差ブロックの数。

    Returns:
        結果のフォルダ (例: /mnt/e/assets/result/resnet_mobile14)。
    """
    return base.model_dir_of(model_dir, f"mobile{blocks}")


def main():
    """A001_create.py の main() で、畳み込みの一部を軽くした model を学習して変換する。

    結果は今の model と別のフォルダに置き、app の assets にはコピーしない。
    """
    blocks = parse_blocks(sys.argv)
    result_dir = result_dir_of(base.to_wsl_path(se_attn.RESULT_DIR_PROP), blocks)
    print(f"ResNet + mobile: blocks={blocks}, filters={se_attn.RESNET_FILTERS}, "
          f"attn_layers={se_attn.ATTN_LAYERS}, result dir={result_dir}, copy to assets=False")
    base.main(build_fn=functools.partial(build_mobile_net_v5_regression, blocks=blocks),
              result_dir=result_dir, copy_assets=False)


if __name__ == "__main__":
    main()
