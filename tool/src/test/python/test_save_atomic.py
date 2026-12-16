"""A001_create.py の、作りかけの名前で保存する処理と、学習し直すかの判定のテスト。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_save_atomic.py
"""
import os
import pathlib
import sys

import pytest

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create  # noqa: E402  (main/python を sys.path に足してから読み込む)


def test_temp_path():
    """拡張子の前に .tmp を入れる (Keras は .keras で終わる名前を求める)。"""
    assert A001_create.temp_path("/a/model.keras") == "/a/model.tmp.keras"
    assert A001_create.temp_path("/a/model.tflite") == "/a/model.tmp.tflite"
    assert A001_create.temp_path("/a/model_saved_model") == "/a/model_saved_model.tmp"


def test_save_atomic_file(tmp_path):
    """本来の名前に保存され、作りかけの名前は残らない。前回の残りと古いファイルは置き換わる。"""
    path = str(tmp_path / "model.tflite")
    pathlib.Path(path).write_bytes(b"old")
    pathlib.Path(A001_create.temp_path(path)).write_bytes(b"broken")  # 前回の実行が途中で止まった残り
    A001_create.save_atomic(path, lambda name: pathlib.Path(name).write_bytes(b"new"))
    assert pathlib.Path(path).read_bytes() == b"new"
    assert sorted(os.listdir(tmp_path)) == ["model.tflite"]


def test_save_atomic_dir(tmp_path):
    """フォルダ (SavedModel) も置き換わる。"""
    path = str(tmp_path / "model_saved_model")
    os.makedirs(path)
    (pathlib.Path(path) / "old.pb").write_bytes(b"old")

    def save(name):
        os.makedirs(name)
        (pathlib.Path(name) / "new.pb").write_bytes(b"new")

    A001_create.save_atomic(path, save)
    assert os.listdir(path) == ["new.pb"]
    assert sorted(os.listdir(tmp_path)) == ["model_saved_model"]


def test_save_atomic_fail(tmp_path):
    """保存の途中で失敗したら、本来の名前のファイルは元のまま残る。"""
    path = str(tmp_path / "model.keras")
    pathlib.Path(path).write_bytes(b"old")

    def save(name):
        pathlib.Path(name).write_bytes(b"half")
        raise RuntimeError("stop")

    with pytest.raises(RuntimeError):
        A001_create.save_atomic(path, save)
    assert pathlib.Path(path).read_bytes() == b"old"


def test_is_any_dataset_newer(tmp_path, monkeypatch):
    """total だけでなく、remain や estimate が新しい場合も True になる。"""
    dirs = {}
    for name in ["app.db.total", "app.db.remain", "app.db.estimate"]:
        d = tmp_path / ("bin_" + name.split(".")[-1])
        d.mkdir()
        (d / A001_create.COUNT_FILE).write_text("{}")
        os.utime(d / A001_create.COUNT_FILE, (1000, 1000))
        os.utime(d, (1000, 1000))
        dirs[name] = d
    monkeypatch.setattr(A001_create, "to_bin_pass", lambda app_name: str(dirs[app_name]))
    model = tmp_path / "model.tflite"
    model.write_bytes(b"x")
    os.utime(model, (2000, 2000))
    names = list(dirs)
    assert not A001_create.is_any_dataset_newer(names, str(model))
    # remain だけを作り直した
    os.utime(dirs["app.db.remain"] / A001_create.COUNT_FILE, (3000, 3000))
    assert A001_create.is_any_dataset_newer(names, str(model))
    assert not A001_create.is_dataset_newer("app.db.total", str(model))


def test_copy_to_assets(tmp_path):
    """assets と中身が違うときだけコピーする。"""
    result = tmp_path / "result"
    assets = tmp_path / "assets"
    result.mkdir()
    assets.mkdir()
    single = result / "model.tflite"
    batch = result / "model_batch.tflite"
    single.write_bytes(b"new single")
    batch.write_bytes(b"same batch")
    (assets / "model_batch.tflite").write_bytes(b"same batch")
    copied = A001_create.copy_to_assets([str(single), str(batch)], str(assets))
    assert copied == [str(assets / "model.tflite")]
    assert (assets / "model.tflite").read_bytes() == b"new single"
    assert sorted(os.listdir(assets)) == ["model.tflite", "model_batch.tflite"]
    # もう一度呼んでも、同じなのでコピーしない
    assert A001_create.copy_to_assets([str(single), str(batch)], str(assets)) == []
