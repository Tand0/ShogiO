import os
# oneDNNのカスタム演算を無効化する
os.environ['TF_ENABLE_ONEDNN_OPTS'] = '0'


import tensorflow as tf


def test_gpu_available():
    build_info = tf.sysconfig.get_build_info()
    print(f"tf    version={tf.__version__}")
    print(f"cuda  version={build_info.get('cuda_version')}")
    print(f"cudnn version={build_info.get('cudnn_version')}")

    gpus = tf.config.list_physical_devices('GPU')
    print(f"Num GPUs Available: {len(gpus)}")
    for gpu in gpus:
        print(f"  {gpu.name}")

    assert len(gpus) > 0, "GPU が見つかりません"
