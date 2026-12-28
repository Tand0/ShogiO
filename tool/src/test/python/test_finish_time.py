"""学習の終了予想時刻の表示 (A001_create.py の FinishTimeCallback) のテスト。"""
import re
import sys
from datetime import datetime
from pathlib import Path

import pytest
import tensorflow as tf

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

import A001_create  # noqa: E402

TIME = r"\d{4}/\d{2}/\d{2} \d{2}:\d{2}:\d{2}"
LINE = re.compile(rf"\[Finish time\] ({TIME}) epoch (\d+) done \((\d+\.\d) min/epoch\)\."
                  rf" Expected finish: ({TIME}) \((\d+) more epochs (if [a-z_ ]+)\)")


@pytest.mark.parametrize("wait, left", [(0, 6), (1, 4), (5, 0), (6, 0)])
def test_finish_time(monkeypatch, capsys, wait, left):
    """残りの epoch 数 x 1 epoch の時間だけ先の時刻を、決めた形式の英語で表示すること。

    改善した epoch の後 (wait=0) は、次も改善するとみて 1 epoch 分を足す。
    """
    early_stopping = tf.keras.callbacks.EarlyStopping(patience=5)
    early_stopping.wait = wait
    callback = A001_create.FinishTimeCallback(early_stopping)
    clock = iter([1000.0, 1000.0 + 696])  # 1 epoch = 11.6 分
    monkeypatch.setattr(A001_create.time, "time", lambda: next(clock))
    callback.on_epoch_begin(15)
    callback.on_epoch_end(15)
    monkeypatch.undo()
    out = capsys.readouterr().out
    assert out.isascii()
    now, epoch, minutes, finish, more, condition = LINE.search(out).groups()
    assert (epoch, minutes, more) == ("16", "11.6", str(left))
    assert condition == ("if only the next epoch improves val_loss" if wait == 0 else "if val_loss does not improve")
    diff = datetime.strptime(finish, "%Y/%m/%d %H:%M:%S") - datetime.strptime(now, "%Y/%m/%d %H:%M:%S")
    assert diff.total_seconds() == 696 * left


def test_finish_time_in_fit(capsys):
    """fit() で EarlyStopping の後ろに置くと、その epoch の結果が残りの epoch 数に入ること。"""
    model = tf.keras.Sequential([tf.keras.layers.Input((1,)), tf.keras.layers.Dense(1)])
    model.compile(optimizer=tf.keras.optimizers.SGD(0.0), loss="mse")  # 学習率 0 なので改善しない
    x = tf.ones((4, 1))
    early_stopping = tf.keras.callbacks.EarlyStopping(monitor="val_loss", mode="min", patience=2)
    model.fit(x, x, validation_data=(x, x), epochs=10, verbose=0,
              callbacks=[early_stopping, A001_create.FinishTimeCallback(early_stopping)])
    assert [m[4] for m in LINE.findall(capsys.readouterr().out)] == ["3", "1", "0"]  # 最初の epoch は改善したとみなされる
