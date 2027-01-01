"""今の model (A003 の SE + Transformer) の残差ブロックを、Bottleneck に替えた model で勝率を学習する (試し)。

ブロックの間を流れるチャネル (幹) を 64 から TRUNK_FILTERS に広げ、重い 3x3 の畳み込みだけを、
1x1 の畳み込みで今と同じ RESNET_FILTERS チャネルに絞ってから計算する。
計算量をほとんど変えずに、ブロックの間で扱える情報を増やすのがねらい。

形は 3x3 の畳み込みの数で 2 つあり、今の model (10 ブロック) と計算量が近くなるように、ブロックの数を変える。
  - 1 回 (128 -> 64 -> 128): 1 ブロックの計算量は今の約 0.72 倍。14 ブロック
  - 2 回 (128 -> 64 -> 64 -> 128): 1 ブロックの計算量は今の約 1.22 倍。8 ブロック

model の構造:
  入力 (9, 9, channel_max)
  -> 3x3 の畳み込み (TRUNK_FILTERS チャネル)、BN、ReLU
  -> SE 付きの Bottleneck の残差ブロック x ブロックの数
       (1x1 の畳み込みで絞る、BN、ReLU、(3x3 の畳み込み、BN、ReLU) x 1 か 2、
        1x1 の畳み込みで戻す、BN、SE、入力を足す、ReLU)
  -> 1x1 の畳み込みで RESNET_FILTERS チャネルに絞る、BN、ReLU (Transformer を重くしないため)
  -> Transformer のブロック x ATTN_LAYERS (A003_create_resnet_se_attn.py と同じ)
  -> value head (A001_create.value_head())

学習する前に、実機で推論の時間を測って、形とブロックの数を決めること。

A000All からは使わない。学習、保存、tflite への変換、動作確認は A001_create.py の main() を使う。
結果は app.model.dir の横の「名前 + _bottleneck + 3x3 の数 + x + ブロックの数」
(例: E:/assets/result/resnet_bottleneck1x14) に置き、app の assets にはコピーしない (アプリの model は変わらない)。

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A001_create_bottleneck.py         # 3x3 が 1 回、14 ブロック
  wsl -e ../../../../.venv/bin/python A001_create_bottleneck.py 2       # 3x3 が 2 回、8 ブロック
  wsl -e ../../../../.venv/bin/python A001_create_bottleneck.py 2 10    # 3x3 が 2 回、10 ブロック
"""
import functools
import sys

import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models

import A001_create as base
import A003_create_resnet_se_attn as se_attn

# 幹 (ブロックの間) のチャネル数
TRUNK_FILTERS = 128

# 3x3 の畳み込みの数ごとの、残差ブロックの数 (今の model の 10 ブロックと計算量が近くなる数)
DEFAULT_BLOCKS = {1: 14, 2: 8}


def bottleneck_block(inputs, trunk: int, inner: int, convs: int):
    """SE 付きの Bottleneck の残差ブロック。

    Args:
        inputs: 入力のテンソル。チャネル数は trunk と同じであること。
        trunk: 幹のチャネル数。
        inner: 3x3 の畳み込みのチャネル数。
        convs: 3x3 の畳み込みの数。

    Returns:
        出力のテンソル (形状は入力と同じ)。
    """
    x = conv_bn_relu(inputs, inner, 1)
    for _ in range(convs):
        x = conv_bn_relu(x, inner, 3)
    x = layers.Conv2D(trunk, 1, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    # 最初はブロックが何もしない (入力をそのまま通す) ように、gamma を 0 にする (A002 と同じ)
    x = layers.BatchNormalization(gamma_initializer='zeros')(x)
    x = se_attn.se_block(x, trunk)
    x = layers.Add()([inputs, x])
    x = layers.ReLU()(x)
    return x


def conv_bn_relu(x, filters: int, kernel_size: int):
    """畳み込み、BatchNormalization、ReLU。

    Args:
        x: 入力のテンソル。
        filters: 出力のチャネル数。
        kernel_size: 畳み込みのカーネルの大きさ。

    Returns:
        出力のテンソル。
    """
    x = layers.Conv2D(filters, kernel_size, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    x = layers.BatchNormalization()(x)
    return layers.ReLU()(x)


def build_bottleneck_regression(
        input_shape: tuple[int, int, int],
        num_classes: int,
        convs: int = 1,
        blocks: int | None = None) -> models.Model:
    """(9, 9, channel_max) の入力から勝率を推定する、Bottleneck の model を作る。

    Args:
        input_shape: 入力の形状 (縦, 横, チャネル数)。通常は (9, 9, channel_max)。
        num_classes: 出力の数。勝率だけを出力する場合は 1。
        convs: 1 ブロックの 3x3 の畳み込みの数 (1 か 2)。
        blocks: 残差ブロックの数。None の場合は DEFAULT_BLOCKS。

    Returns:
        コンパイル前の Keras の model。
    """
    if blocks is None:
        blocks = DEFAULT_BLOCKS[convs]
    filters = se_attn.RESNET_FILTERS
    inputs = layers.Input(shape=input_shape, dtype=tf.float32)
    x = conv_bn_relu(inputs, TRUNK_FILTERS, 3)
    for _ in range(blocks):
        x = bottleneck_block(x, TRUNK_FILTERS, filters, convs)
    x = conv_bn_relu(x, filters, 1)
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


def parse_args(argv: list[str]) -> tuple[int, int]:
    """引数から、3x3 の畳み込みの数と残差ブロックの数を決める。

    Args:
        argv: sys.argv。

    Returns:
        (3x3 の畳み込みの数, 残差ブロックの数)。引数が無ければ 1 と DEFAULT_BLOCKS[1]。

    Raises:
        ValueError: 3x3 の畳み込みの数が 1 か 2 ではない場合や、ブロックの数が 1 以上の整数ではない場合。
    """
    convs = int(argv[1]) if len(argv) > 1 else 1
    if convs not in DEFAULT_BLOCKS:
        raise ValueError(f"convs must be one of {tuple(DEFAULT_BLOCKS)}: {convs}")
    blocks = int(argv[2]) if len(argv) > 2 else DEFAULT_BLOCKS[convs]
    if blocks < 1:
        raise ValueError(f"blocks must be 1 or more: {blocks}")
    return convs, blocks


def result_dir_of(model_dir: str, convs: int, blocks: int) -> str:
    """結果のフォルダ。構造の違う model.keras の続きから学習しないように、形とブロックの数ごとに分ける。

    Args:
        model_dir: 今の ResNet の結果のフォルダ (app.model.dir)。
        convs: 1 ブロックの 3x3 の畳み込みの数。
        blocks: 残差ブロックの数。

    Returns:
        結果のフォルダ (例: /mnt/e/assets/result/resnet_bottleneck1x14)。
    """
    return base.model_dir_of(model_dir, f"bottleneck{convs}x{blocks}")


def main():
    """A001_create.py の main() で、Bottleneck の model を学習して変換する。

    結果は今の model と別のフォルダに置き、app の assets にはコピーしない。
    """
    convs, blocks = parse_args(sys.argv)
    result_dir = result_dir_of(base.to_wsl_path(se_attn.RESULT_DIR_PROP), convs, blocks)
    print(f"Bottleneck: convs={convs}, blocks={blocks}, trunk={TRUNK_FILTERS}, inner={se_attn.RESNET_FILTERS}, "
          f"attn_layers={se_attn.ATTN_LAYERS}, result dir={result_dir}, copy to assets=False")
    base.main(build_fn=functools.partial(build_bottleneck_regression, convs=convs, blocks=blocks),
              result_dir=result_dir, copy_assets=False)


if __name__ == "__main__":
    main()
