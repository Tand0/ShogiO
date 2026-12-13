package com.github.tand0.shogio.engin;

/**
 * GUI送信用メッセージ
 * @param message GUI に表示するメッセージ
 */
public record GUIMessage(String message) {
    /** メッセージが同じか？
     * @param object 比較対象
     * @return true:同じ、 false:同じでない
     */
    @Override
    public boolean equals(Object object) {
        if (object instanceof GUIMessage) {
            return this.message().equals(((GUIMessage)object).message());
        }
        return false;
    }
}
