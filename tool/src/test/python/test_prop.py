"""A001_create.py の、config.properties を読む部分とパスを変換する部分のテスト。

対象: get_prop、to_wsl_path、to_bin_pass、to_dataset_pass、to_base_pass、input_bytes

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_prop.py
"""
import pathlib
import sys

import pytest

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create  # noqa: E402  (main/python を sys.path に足してから読み込む)

# テスト用の config.properties の中身。
# .properties では「\」がエスケープ文字なので、Windows の「\」は「\\」と書く
CONFIG_TEXT = r"""
# コメント
app.channel.max = 44
app.db.slash = E:/assets/result/mytable_total.db
app.db.back = D:\\work\\result\\mytable_remain.db
app.db.double = c://data//sub\\mytable_small.db
app.db.linux = /home/user/result/mytable_eval.db
app.db.noext = E:/assets/result/mytable
"""


@pytest.fixture
def config(tmp_path, monkeypatch):
    """テスト用の config.properties を作り、get_prop() がそれを読むようにする。

    get_prop() は 1 回読んだ内容を configs に覚えておくので、テストの前後で空に戻す。
    """
    path = tmp_path / "config.properties"
    path.write_text(CONFIG_TEXT, encoding="utf-8")
    monkeypatch.setattr(A001_create, "CONFIG_FILE", str(path))
    monkeypatch.setattr(A001_create, "configs", None)
    return path


# ---------------------------------------------------------------- get_prop

def test_get_prop(config):
    """値を文字列で返す。前後の空白は付かない。"""
    assert A001_create.get_prop("app.channel.max") == "44"
    assert A001_create.get_prop("app.db.slash") == "E:/assets/result/mytable_total.db"


def test_get_prop_backslash(config):
    """.properties の「\\\\」は「\\」1 文字になる。"""
    assert A001_create.get_prop("app.db.back") == "D:\\work\\result\\mytable_remain.db"


def test_get_prop_missing(config):
    """無いキーは None を返す。"""
    assert A001_create.get_prop("app.not.found") is None


def test_get_prop_cache(config):
    """1 回読んだ後は、ファイルを書き換えても読み直さない。"""
    assert A001_create.get_prop("app.channel.max") == "44"
    config.write_text("app.channel.max = 99\n", encoding="utf-8")
    assert A001_create.get_prop("app.channel.max") == "44"


def test_get_prop_real_config(monkeypatch):
    """本物の config.properties (app/src/main/assets) が読めて、学習に使うキーがある。"""
    monkeypatch.setattr(A001_create, "configs", None)
    assert pathlib.Path(A001_create.CONFIG_FILE).exists()
    assert int(A001_create.get_prop("app.channel.max")) > 0
    for name in ["app.db.total", "app.db.remain", "app.db.estimate", "app.db.eval", "app.model.dir"]:
        assert A001_create.get_prop(name), name


# ---------------------------------------------------------------- to_wsl_path

@pytest.mark.parametrize("name, expected", [
    ("app.db.slash", "/mnt/e/assets/result/mytable_total.db"),     # 「/」区切り、大文字のドライブ
    ("app.db.back", "/mnt/d/work/result/mytable_remain.db"),       # 「\」区切り
    ("app.db.double", "/mnt/c/data//sub/mytable_small.db"),        # ドライブの後の「//」は 1 つにまとまる (途中はそのまま)
    ("app.db.linux", "/home/user/result/mytable_eval.db"),         # Linux のパスは変えない
])
def test_to_wsl_path(config, name, expected):
    """Windows のパスを WSL のパス (/mnt/ドライブ/...) に変える。"""
    assert A001_create.to_wsl_path(name) == expected


def test_to_wsl_path_missing(config):
    """無いキーは、パスに変えられないので例外になる。"""
    with pytest.raises(TypeError):
        A001_create.to_wsl_path("app.not.found")


# ---------------------------------------------------------------- to_base_pass

@pytest.mark.parametrize("name, expected", [
    ("app.db.slash", "/mnt/e/assets/result"),
    ("app.db.back", "/mnt/d/work/result"),
    ("app.db.linux", "/home/user/result"),
])
def test_to_base_pass(config, name, expected):
    """DB のファイルがあるフォルダを返す。"""
    assert A001_create.to_base_pass(name) == expected


# ---------------------------------------------------------------- to_bin_pass

@pytest.mark.parametrize("name, expected", [
    ("app.db.slash", "/mnt/e/assets/result/bin_mytable_total"),
    ("app.db.back", "/mnt/d/work/result/bin_mytable_remain"),
    ("app.db.linux", "/home/user/result/bin_mytable_eval"),
    ("app.db.noext", "/mnt/e/assets/result/bin_mytable"),   # 拡張子が無くても同じ
])
def test_to_bin_pass(config, name, expected):
    """同じフォルダの「bin_ + 拡張子を除いた名前」を返す (A005DBWrite の出力先)。"""
    assert A001_create.to_bin_pass(name) == expected


# ---------------------------------------------------------------- to_dataset_pass

@pytest.mark.parametrize("name, expected", [
    ("app.db.slash", "/mnt/e/assets/result/dataset_mytable_total"),
    ("app.db.back", "/mnt/d/work/result/dataset_mytable_remain"),
    ("app.db.linux", "/home/user/result/dataset_mytable_eval"),
])
def test_to_dataset_pass(config, name, expected):
    """同じフォルダの「dataset_ + 拡張子を除いた名前」を返す。"""
    assert A001_create.to_dataset_pass(name) == expected


# ---------------------------------------------------------------- input_bytes

@pytest.mark.parametrize("channel_max, expected", [
    (1, 162),      # 9 x 9 x 1 x 2 バイト
    (3, 486),
    (44, 7128),    # 今の app.channel.max
])
def test_input_bytes(channel_max, expected):
    """入力 (9 x 9 x channel_max の float16) のバイト数を返す。"""
    assert A001_create.input_bytes(channel_max) == expected


def test_input_bytes_dtype():
    """1 つの値の大きさは、入力の型 (float16) の大きさと同じ。"""
    import numpy as np
    assert A001_create.INPUT_VALUE_BYTES == np.dtype(A001_create.INPUT_DTYPE).itemsize
    assert A001_create.input_bytes(1) == 9 * 9 * np.dtype(A001_create.INPUT_DTYPE).itemsize


# ---------------------------------------------------------------- 学習した model の置き場 (app.model.dir)

def test_model_dir_shared_with_java(monkeypatch):
    """ResNet の結果の置き場は、A004DBSearch (Java の TFLiteManagerLinux.defaultModelDir()) と同じ設定から決める。"""
    import A002_create_resnet
    monkeypatch.setattr(A001_create, "configs", None)
    assert A002_create_resnet.RESULT_DIR_PROP == "app.model.dir"
    model_dir = A001_create.to_wsl_path(A002_create_resnet.RESULT_DIR_PROP)
    assert model_dir.startswith("/")  # WSL のパスになっている
