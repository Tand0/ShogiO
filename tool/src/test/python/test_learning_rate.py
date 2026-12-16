"""A001_create.py の、学習率を環境変数から決める処理のテスト。

実行: wsl -e .venv/bin/pytest tool/src/test/python/test_learning_rate.py
"""
import pathlib
import sys

import pytest

PYTHON_DIR = pathlib.Path(__file__).resolve().parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_DIR))
import A001_create  # noqa: E402  (main/python を sys.path に足してから読み込む)


def test_default(monkeypatch):
    """環境変数が無い、または空なら既定値。"""
    monkeypatch.delenv(A001_create.LEARNING_RATE_ENV, raising=False)
    assert A001_create.get_learning_rate(1e-3, 1e-6) == 1e-3
    monkeypatch.setenv(A001_create.LEARNING_RATE_ENV, " ")
    assert A001_create.get_learning_rate(1e-3, 1e-6) == 1e-3


def test_from_env(monkeypatch):
    """環境変数があればその値 (B000All が続きから学習するときに渡す)。"""
    monkeypatch.setenv(A001_create.LEARNING_RATE_ENV, "1e-4")
    assert A001_create.get_learning_rate(1e-3, 1e-6) == pytest.approx(1e-4)


@pytest.mark.parametrize("text", ["abc", "1e-6", "1", "-0.1"])
def test_invalid(monkeypatch, text):
    """数でない値と、最低値以下か 1 以上の値はエラー。"""
    monkeypatch.setenv(A001_create.LEARNING_RATE_ENV, text)
    with pytest.raises(ValueError):
        A001_create.get_learning_rate(1e-3, 1e-6)
