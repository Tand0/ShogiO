"""ResNet 系の model で勝率を学習し、Android 用の tflite に変換する。

A001_create_mobilenetv5.py と同じデータ (A006DBWrite の bin フォルダ) を使い、
学習、保存、tflite への変換、動作確認の流れも A001_create.py の main() をそのまま使う。
違うのは model の構造と、結果を置くフォルダ (config.properties の app.model.dir) だけ。
(A001_create.py を実行した場合も、このファイルの main() が呼ばれる)

model の構造:
  入力 (9, 9, channel_max)
  -> 3x3 の畳み込み (RESNET_FILTERS チャネル)、BatchNormalization、ReLU
  -> 残差ブロック x RESNET_BLOCKS
       (3x3 の畳み込み、BN、ReLU、3x3 の畳み込み、BN、入力を足す、ReLU)
  -> value head (A001_create.value_head(): 1x1 の畳み込み、Flatten、Dense、Dense、sigmoid)

MobileNet の Depthwise 畳み込みは計算量が少ないが、そのわりにメモリの読み書きと層の数が多い。
普通の 3x3 の畳み込みのほうが、GPU や XNNPACK で効率よく動きやすい (強い将棋 AI の多くもこの形を使っている)。
畳み込みの一部だけを Depthwise に替えた model は A001_create_mobilenetv5.py にある (試し)。

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A002_create_resnet.py
"""
import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models

import A001_create as base

# 残差ブロックの数
RESNET_BLOCKS = 10

# 畳み込みのチャネル数 (Tensor Core が効くように 8 の倍数にする)
RESNET_FILTERS = 64

# 結果を置くフォルダの設定名 (config.properties)。
# A004DBSearch (Java) も同じ設定から model_saved_model の場所を決めるので、ここだけで変えられる
RESULT_DIR_PROP = "app.model.dir"


def residual_block(inputs, filters: int):
    """3x3 の畳み込みを 2 回通して入力を足す残差ブロック。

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
    x = layers.Conv2D(filters, 3, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(x)
    # 残差の最後の BN の gamma を 0 から始めると、学習の始めはブロックが恒等写像になり、深くしても安定しやすい
    x = layers.BatchNormalization(gamma_initializer='zeros')(x)
    x = layers.Add()([inputs, x])
    x = layers.ReLU()(x)
    return x


def build_resnet_regression(
        input_shape: tuple[int, int, int],
        num_classes: int,
        blocks: int | None = None,
        filters: int | None = None) -> models.Model:
    """(9, 9, channel_max) の入力から勝率を推定する ResNet 系の model を作る。

    value head は build_mobile_net_v5_regression() と同じにしてあるので、
    違いは胴体 (特徴を取り出す部分) だけになる。

    Args:
        input_shape: 入力の形状 (縦, 横, チャネル数)。通常は (9, 9, channel_max)。
        num_classes: 出力の数。勝率だけを出力する場合は 1。
        blocks: 残差ブロックの数。None の場合は RESNET_BLOCKS。
        filters: 畳み込みのチャネル数。None の場合は RESNET_FILTERS。

    Returns:
        コンパイル前の Keras の model。
    """
    if blocks is None:
        blocks = RESNET_BLOCKS
    if filters is None:
        filters = RESNET_FILTERS
    #
    # 入力層
    inputs = layers.Input(shape=input_shape, dtype=tf.float32)
    #
    # 最初の畳み込み (入力が小さいのでストライド 1)
    x = layers.Conv2D(filters, 3, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(inputs)
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    #
    # 残差ブロック
    for _ in range(blocks):
        x = residual_block(x, filters)
    #
    # 出力層 (value head、build_mobile_net_v5_regression() と同じ)
    x = base.value_head(x, num_classes)
    return models.Model(inputs=inputs, outputs=x)


def main():
    """A001_create.py の main() で、ResNet 系の model を学習して変換する。

    結果は config.properties の app.model.dir のフォルダに置く
    (model.keras、model.tflite、model_batch.tflite、history など)。
    ほかの model (A003_create_resnet_se_attn.py、A001_create_mobilenetv5.py) の結果は上書きしない。
    """
    result_dir = base.to_wsl_path(RESULT_DIR_PROP)
    # config.properties の app.model.kind で ResNet を選んでいるときだけ、app の assets にコピーする
    # (ほかの model を選んでいるときに、アプリの model を ResNet に戻さない)
    copy_assets = base.model_kind() == base.MODEL_KIND_RESNET
    print(f"ResNet: blocks={RESNET_BLOCKS}, filters={RESNET_FILTERS}, result dir={result_dir}, "
          f"copy to assets={copy_assets}")
    base.main(build_fn=build_resnet_regression, result_dir=result_dir, copy_assets=copy_assets)


if __name__ == "__main__":
    main()
