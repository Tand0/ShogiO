"""ResNet に SE (Channel-Attention) と Transformer (Self-Attention) を足した model で勝率を学習する (試し)。

A002_create_resnet.py と同じデータ (A006DBWrite の bin フォルダ) を使い、
学習、保存、tflite への変換、動作確認の流れも A001_create.py の main() をそのまま使う。
結果のフォルダは、app.model.dir の横の「app.model.dir の名前 + _se」または「+ _se_attn」
(例: E:/assets/result/resnet_se_attn) にして、今の ResNet の model.keras は上書きしない。

config.properties の app.model.kind に se か se_attn を書くと、A000All / B000All (A007RunPython) がこの model を学習し、
A004DBSearch、FightMatch、C000All の ShogiO もこの model を使う。app の assets にもコピーする。
app.model.kind で選んでいない種類をこのファイルで直接学習した場合は、assets にはコピーしない (アプリの model は変わらない)。

model の構造 (種類は 1 番目の引数で選ぶ):
  入力 (9, 9, channel_max)
  -> 3x3 の畳み込み (RESNET_FILTERS チャネル)、BN、ReLU
  -> SE 付きの残差ブロック x RESNET_BLOCKS
       (3x3 の畳み込み、BN、ReLU、3x3 の畳み込み、BN、SE、入力を足す、ReLU)
  -> (se_attn の場合だけ) Transformer のブロック x ATTN_LAYERS
       81 マスを 81 個のトークンにして、マスの位置の埋め込みを足し、
       LayerNorm -> MultiHeadAttention -> 足す -> LayerNorm -> FFN -> 足す (pre-LN)
  -> value head (A001_create.value_head()。A002_create_resnet.py と同じ)

SE (Squeeze-and-Excitation) は、盤面全体の平均から「どのチャネル (特徴) が大事か」を求めて、チャネルごとに重みを掛ける。
計算はブロックごとに Dense 2 つだけなので、推論はほとんど遅くならない。
Self-Attention は、どのマスどうしも 1 層で関係を見られる (飛車や角の遠い利き、玉と攻め駒の距離など)。
3x3 の畳み込みだけだと、盤の端から端まで届くのに何層も要る。
81 マス x 81 マスの注意を求めるので、1 層あたりの計算は 3x3 の畳み込み 1 回より少し多い程度。

Android (LiteRT) での注意:
  - SE で使う演算 (MEAN、FULLY_CONNECTED、LOGISTIC、MUL) は、CPU (XNNPACK) でも GPU でも動く。
  - Attention は BATCH_MATMUL、SOFTMAX などになる。CPU では動くが、GPU では CPU に戻される演算が出ることがある。
    変換した後に、実機で推論の時間を測ること。
  - FFN の活性化は、GELU ではなく ReLU にする (どの delegate でも動く)。

構造が違うので、今の ResNet の model.keras の続きからは学習できない (最初から学習する)。
強さは compare_models.py や、対局 (FightMatch) で今の ResNet と比べる。

実行方法 (CLAUDE.md を参照):
  cd tool/src/main/python
  wsl -e ../../../../.venv/bin/python A003_create_resnet_se_attn.py           # SE + Transformer
  wsl -e ../../../../.venv/bin/python A003_create_resnet_se_attn.py se        # SE だけ
"""
import sys

import tensorflow as tf
from tensorflow.keras import layers
from tensorflow.keras import models

import A001_create as base
import A002_create_resnet as resnet

# 残差ブロックの数とチャネル数は、比べやすいように今の ResNet と同じにする
RESNET_BLOCKS = resnet.RESNET_BLOCKS

RESNET_FILTERS = resnet.RESNET_FILTERS

# SE で、チャネルを何分の 1 に絞るか (64 チャネルなら 16)
SE_RATIO = 4

# Transformer のブロックの数 (推論が重くなるので、まずは 1 層で試す)
ATTN_LAYERS = 1

# MultiHeadAttention のヘッドの数 (1 ヘッドあたり RESNET_FILTERS / ATTN_HEADS 次元)
ATTN_HEADS = 4

# FFN の中間の大きさ (チャネル数の何倍か)
FFN_RATIO = 2

# 盤面のマスの数 (9 x 9)
BOARD_SQUARES = 81

# model の種類 (1 番目の引数。A001_create.py の app.model.kind と同じ名前)
KIND_SE = base.MODEL_KIND_SE
KIND_SE_ATTN = base.MODEL_KIND_SE_ATTN
KINDS = (KIND_SE, KIND_SE_ATTN)

RESULT_DIR_PROP = resnet.RESULT_DIR_PROP


@tf.keras.utils.register_keras_serializable(package="shogio")
class PositionEmbedding(layers.Layer):
    """81 個のトークン (マス) に、マスの位置ごとに学習する埋め込みを足す。

    Self-Attention はトークンの並び順を見ないので、どのマスかを教える必要がある。
    model.keras から読み込めるように、Keras に登録しておく。
    """

    def build(self, input_shape):
        """埋め込みの重みを作る。

        Args:
            input_shape: (バッチ, マスの数, チャネル数)。
        """
        self.embedding = self.add_weight(
            name="embedding",
            shape=(1, input_shape[1], input_shape[2]),
            initializer=tf.keras.initializers.RandomNormal(stddev=0.02),
            trainable=True)
        super().build(input_shape)

    def call(self, inputs):
        """位置の埋め込みを足す。

        Args:
            inputs: (バッチ, マスの数, チャネル数) のトークン。

        Returns:
            埋め込みを足したトークン (形は inputs と同じ)。
        """
        return inputs + tf.cast(self.embedding, inputs.dtype)


def se_block(x, filters: int):
    """SE (Squeeze-and-Excitation): チャネルごとの大事さを求めて掛ける。

    Args:
        x: (バッチ, 9, 9, filters) のテンソル。
        filters: チャネル数。

    Returns:
        チャネルごとに 0 から 1 の重みを掛けたテンソル (形は x と同じ)。
    """
    s = layers.GlobalAveragePooling2D()(x)
    s = layers.Dense(max(1, filters // SE_RATIO), activation='relu', kernel_initializer='he_normal')(s)
    s = layers.Dense(filters, activation='sigmoid')(s)
    s = layers.Reshape((1, 1, filters))(s)
    return layers.Multiply()([x, s])


def se_residual_block(inputs, filters: int):
    """A002_create_resnet.residual_block() の、足す前に SE を入れたもの。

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
    # 最初はブロックが何もしない (入力をそのまま通す) ように、gamma を 0 にする (A002 と同じ)
    x = layers.BatchNormalization(gamma_initializer='zeros')(x)
    x = se_block(x, filters)
    x = layers.Add()([inputs, x])
    x = layers.ReLU()(x)
    return x


def transformer_block(tokens, filters: int):
    """pre-LN の Transformer のブロック (Self-Attention と FFN)。

    LayerNorm は、mixed_float16 で学習する場合も float32 で計算する (平均と分散の精度を落とさない)。
    FFN の最後の Dense の重みを 0 で始めるので、学習の始めはブロックが入力をほぼそのまま通す。

    Args:
        tokens: (バッチ, 81, filters) のトークン。
        filters: チャネル数 (トークンの次元)。

    Returns:
        出力のトークン (形状は入力と同じ)。
    """
    h = layers.LayerNormalization(epsilon=1e-5, dtype='float32')(tokens)
    h = layers.MultiHeadAttention(num_heads=ATTN_HEADS, key_dim=filters // ATTN_HEADS)(h, h)
    tokens = layers.Add()([tokens, h])
    h = layers.LayerNormalization(epsilon=1e-5, dtype='float32')(tokens)
    h = layers.Dense(filters * FFN_RATIO, activation='relu', kernel_initializer='he_normal')(h)
    h = layers.Dense(filters, kernel_initializer='zeros')(h)
    return layers.Add()([tokens, h])


def build_regression(
        input_shape: tuple[int, int, int],
        num_classes: int,
        attn_layers: int = ATTN_LAYERS,
        blocks: int | None = None,
        filters: int | None = None) -> models.Model:
    """(9, 9, channel_max) の入力から勝率を推定する、SE 付きの ResNet (と Transformer) の model を作る。

    Args:
        input_shape: 入力の形状 (縦, 横, チャネル数)。通常は (9, 9, channel_max)。
        num_classes: 出力の数。勝率だけを出力する場合は 1。
        attn_layers: Transformer のブロックの数。0 なら SE だけの model。
        blocks: 残差ブロックの数。None の場合は RESNET_BLOCKS。
        filters: チャネル数。None の場合は RESNET_FILTERS。

    Returns:
        コンパイル前の Keras の model。
    """
    if blocks is None:
        blocks = RESNET_BLOCKS
    if filters is None:
        filters = RESNET_FILTERS
    inputs = layers.Input(shape=input_shape, dtype=tf.float32)
    x = layers.Conv2D(filters, 3, padding='same', use_bias=False,
                      kernel_initializer='he_normal')(inputs)
    x = layers.BatchNormalization()(x)
    x = layers.ReLU()(x)
    for _ in range(blocks):
        x = se_residual_block(x, filters)
    if attn_layers > 0:
        rows, cols = input_shape[0], input_shape[1]
        tokens = layers.Reshape((rows * cols, filters))(x)
        tokens = PositionEmbedding()(tokens)
        for _ in range(attn_layers):
            tokens = transformer_block(tokens, filters)
        x = layers.Reshape((rows, cols, filters))(tokens)
    x = base.value_head(x, num_classes)
    return models.Model(inputs=inputs, outputs=x)


def build_se_regression(input_shape: tuple[int, int, int], num_classes: int) -> models.Model:
    """SE だけ (Transformer なし) の model を作る (A001_create.main() に渡す形)。

    Args:
        input_shape: 入力の形状。
        num_classes: 出力の数。

    Returns:
        コンパイル前の Keras の model。
    """
    return build_regression(input_shape, num_classes, attn_layers=0)


def build_se_attn_regression(input_shape: tuple[int, int, int], num_classes: int) -> models.Model:
    """SE と Transformer の model を作る (A001_create.main() に渡す形)。

    Args:
        input_shape: 入力の形状。
        num_classes: 出力の数。

    Returns:
        コンパイル前の Keras の model。
    """
    return build_regression(input_shape, num_classes, attn_layers=ATTN_LAYERS)


def parse_kind(argv: list[str]) -> str:
    """1 番目の引数から model の種類を決める。

    Args:
        argv: sys.argv。

    Returns:
        KIND_SE か KIND_SE_ATTN (引数が無ければ KIND_SE_ATTN)。

    Raises:
        ValueError: 知らない種類の場合。
    """
    kind = argv[1] if len(argv) > 1 else KIND_SE_ATTN
    if kind not in KINDS:
        raise ValueError(f"model kind must be one of {KINDS}: {kind}")
    return kind


def result_dir_of(model_dir: str, kind: str) -> str:
    """結果のフォルダ (今の ResNet のフォルダの横。A001_create.model_dir_of() と同じ)。

    Args:
        model_dir: 今の ResNet の結果のフォルダ (app.model.dir)。
        kind: model の種類。

    Returns:
        結果のフォルダ (例: /mnt/e/assets/result/resnet_se_attn)。
    """
    return base.model_dir_of(model_dir, kind)


def main(kind: str | None = None):
    """A001_create.py の main() で、SE (と Transformer) の model を学習して変換する。

    結果は今の ResNet と別のフォルダに置く。
    app の assets にコピーするのは、config.properties の app.model.kind でこの種類を選んでいるときだけ
    (試しに直接動かしたときは、アプリの model を上書きしない)。

    Args:
        kind: model の種類。None の場合は 1 番目の引数 (無ければ se_attn)。
    """
    if kind is None:
        kind = parse_kind(sys.argv)
    copy_assets = base.model_kind() == kind
    build_fn = build_se_regression if kind == KIND_SE else build_se_attn_regression
    result_dir = result_dir_of(base.to_wsl_path(RESULT_DIR_PROP), kind)
    print(f"ResNet + {kind}: blocks={RESNET_BLOCKS}, filters={RESNET_FILTERS}, "
          f"attn_layers={ATTN_LAYERS if kind == KIND_SE_ATTN else 0}, result dir={result_dir}, "
          f"copy to assets={copy_assets}")
    base.main(build_fn=build_fn, result_dir=result_dir, copy_assets=copy_assets)


if __name__ == "__main__":
    main()
