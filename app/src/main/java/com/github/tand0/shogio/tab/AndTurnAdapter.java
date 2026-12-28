package com.github.tand0.shogio.tab;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tand0.shogio.R;
import com.github.tand0.shogio.engin.MessageConnectCloseRequest;
import com.github.tand0.shogio.engin.SendListener;
import com.github.tand0.shogio.util.OldNewTable;
import com.github.tand0.shogio.util.PnDnTable;
import com.github.tand0.shogio.util.AbstractTable;
import com.github.tand0.shogio.util.Table;

import java.util.ArrayList;
import java.util.List;

/**
 * 棋譜を表示用のアダプタ
 */
public class AndTurnAdapter extends ArrayAdapter<AbstractTable> {
    /** リソース ID */
    private final int mResource;

    /** リストビューの要素 */
    private final List<AbstractTable> tops = new ArrayList<>();

    /** GUI部品のレイアウト情報 */
    private final LayoutInflater mInflater;

    /** GUI への通知先 */
    private SendListener forGui;

    /** 親のリストビュー */
    private ListView listView;

    /**
     * コンストラクタ
     * @param context コンテキスト
     * @param resource 1行分のレイアウトのリソース ID
     */
    public AndTurnAdapter(
            Context context, int resource) {
        super(context, resource);
        this.mResource = resource;
        //
        this.mInflater = (LayoutInflater)context.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
    }

    /** old 要素を取得する
     * @return 1手前のテーブル
     */
    public Table getOldTable(int position) {
        position--;
        if ((0 <= position) && (position < this.getCount())) {
            AbstractTable abstractTable = this.getItem(position);
            if (abstractTable != null) {
                return abstractTable.table;
            }
        }
        return new Table(null, 0);
    }


    /**
     * 1行分の View を作る
     * 先頭の要素を移動前の局面テーブルとして指し手を表示し、
     * クリックされたら対局を止めてその局面を画面に表示する
     * @param position 行の位置
     * @param convertView 再利用できる View (null の場合は新しく作る)
     * @param parent 親の View
     * @return 1行分の View
     */
    @NonNull
    @Override
    public View getView(int position, View convertView, @NonNull ViewGroup parent) {
        View view;
        //
        if (convertView != null) {
            view = convertView;
        } else {
            view = mInflater.inflate(mResource, null);
        }
        //
        // リストビューに表示するold要素を取得
        Table oldTable = this.getOldTable(position);
        //
        final AbstractTable item = ((0 <= position) && (position < this.getCount()))
                ? this.getItem(position) : null;
        if (item == null) {
            return view;
        }
        //
        TextView folderView = view.findViewById(R.id.cheese_folder);
        folderView.setText("-");
        TextView fileView = view.findViewById(R.id.cheese_text);
        if (fileView != null) {
            fileView.setText(item.display(oldTable));
            boolean expand = (item instanceof PnDnTable e) && (e.isNotExpand());
            int id;
            if (expand) {
                id = R.drawable.box_folder_open;
            } else {
                id = R.drawable.box_folder_close;
            }
            fileView.setCompoundDrawablesWithIntrinsicBounds(id, 0, 0, 0);
            fileView.setOnClickListener(
                    (v) -> {
                        onRowClicked(position, item.table);
                        try {
                            // 指していたら止める
                            OldNewTable oldNewTable = new OldNewTable(oldTable, item.table);
                            forGui.send(new MessageConnectCloseRequest());
                            forGui.send(oldNewTable); // 画面に表示する
                        } catch (InterruptedException e) {
                            // EMPTY
                        }
                    });
        }
        //
        //
        return view;
    }

    /**
     * 行がクリックされた時の追加の処理 (盤に局面を表示する前に呼ばれる)。ふだんは何もしない
     * @param position 行の位置
     * @param table 行の局面
     */
    protected void onRowClicked(int position, Table table) {
        // EMPTY
    }

    /**
     * 行のまとめて更新
     * @param items 手テーブルのリスト
     * @param forGui GUI への通知先
     * @param listView 表示用のリストビュー
     */
    public void update(List<? extends AbstractTable> items, SendListener forGui, ListView listView) {
        this.listView = listView;
        this.forGui = forGui;
        this.tops.clear();
        this.tops.addAll(items);
        //
        updateTree();
    }
    /**
     * リストビューの表示を更新する
     * 選択位置はできるだけそのまま残す
     */
    public void updateTree() {
        if (this.listView == null) {
            return;
        }
        int position = listView.getSelectedItemPosition();  // 位置確認
        this.clear();  // データのクリア
        this.addAll(this.tops);  // ここで追加する
        this.notifyDataSetChanged();  // 状態変更通知
        int max = listView.getChildCount();
        if (0 <= position) {
            // 位置合わせ
            position = Math.min(position, max - 1);
            listView.setSelection(position);
        }
    }
}
