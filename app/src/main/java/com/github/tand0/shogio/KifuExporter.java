package com.github.tand0.shogio;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.github.tand0.shogio.engin.HandServer;
import com.github.tand0.shogio.engin.MessageFileRequest;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 自動で保存した棋譜を選んで、ほかのフォルダにコピーする。または全部消す。
 * 棋譜は Android/data の中にあり、端末のファイル管理アプリからは開けないので、アプリの中で行う */
public final class KifuExporter {

    /** 画面 */
    private final AppCompatActivity activity;

    /** 選んだ棋譜を覚えておく所とログの出力先 */
    private final MainViewModel viewModel;

    /** コピー先のフォルダを選ぶ画面のランチャー */
    private final ActivityResultLauncher<Uri> treeLauncher;

    /** 一覧を読んでいる途中なら true (UI スレッドだけで使う) */
    private boolean listing;

    /** コンストラクタ (アクティビティの onCreate() で作ること)
     * @param activity 画面
     * @param viewModel ビューモデル
     */
    KifuExporter(AppCompatActivity activity, MainViewModel viewModel) {
        this.activity = activity;
        this.viewModel = viewModel;
        this.treeLauncher = activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), this::copyTo);
    }

    /** 棋譜を保存する画面と読み込む画面で、最初に開くフォルダ。どの画面も「ドキュメント」にそろえる。
     * 指定しないと最後に使ったフォルダから始まるので、そのフォルダが消えていると
     * 「ドキュメントを保存できませんでした」となって保存できない。
     * 「ダウンロード」にしないのは、フォルダを選ぶ画面では、Android の決まりで選べないため
     * @return フォルダ
     */
    public static Uri startFolder() {
        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents");
    }

    /** 棋譜のフォルダ
     * @return フォルダ (無ければ null)
     */
    private File folder() {
        return activity.getExternalFilesDir("kifu");
    }

    /** 棋譜が無いことを知らせる (「棋譜を保存」「過去の棋譜を保存」「過去の棋譜を全削除」で同じ文) */
    void showNone() {
        toast(activity.getString(R.string.kifu_none));
    }

    /** 残っている棋譜を並べ、選んだものをコピーする */
    void showSave() {
        if (listing) {
            return;  // 続けて押されても、一覧を 2 つ出さない
        }
        listing = true;
        final File dir = folder();
        viewModel.requestFile(new MessageFileRequest<>(false, () -> {
            final Map<File, KifuFolder.Summary> kifu = new LinkedHashMap<>();
            for (File file : KifuFolder.list(dir)) {
                kifu.put(file, KifuFolder.summary(file));
            }
            return kifu;
        }, kifu -> {
            listing = false;
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;  // 読んでいる間に画面が閉じられた、または作り直された
            }
            showSave(kifu);
        }, e -> {
            listing = false;
            viewModel.appendLog("Load NG e=" + e.getMessage());
        }));
    }

    /** 棋譜を並べ、選んだものをコピーする
     * @param kifu 棋譜と、一覧に出す内容 (新しい順)
     */
    private void showSave(Map<File, KifuFolder.Summary> kifu) {
        if (kifu.isEmpty()) {
            showNone();
            return;
        }
        final List<File> files = List.copyOf(kifu.keySet());
        final CharSequence[] items = kifu.values().stream().map(this::label).toArray(CharSequence[]::new);
        final boolean[] checked = new boolean[items.length];
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.kifu_select, items.length))
                .setMultiChoiceItems(items, checked, (d, which, on) -> checked[which] = on)
                .setPositiveButton(R.string.kifu_choose_folder, null)
                .setNeutralButton(R.string.kifu_select_all, null)
                .setNegativeButton(R.string.hand_cancel, null)
                .create();
        dialog.show();
        // setNeutralButton() などに処理を渡すと、押したときにダイアログが閉じるので、表示した後で付ける
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean all = true;
            for (boolean b : checked) {
                all &= b;
            }
            for (int i = 0; i < checked.length; i++) {  // 全部選んであれば、全部外す
                checked[i] = !all;
                dialog.getListView().setItemChecked(i, !all);
            }
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final List<File> selected = new ArrayList<>();
            for (int i = 0; i < checked.length; i++) {
                if (checked[i]) {
                    selected.add(files.get(i));
                }
            }
            if (selected.isEmpty()) {
                toast(activity.getString(R.string.kifu_not_selected));
                return;
            }
            dialog.dismiss();
            viewModel.setPendingKifu(selected);
            MainActivity.launch(treeLauncher, startFolder(), viewModel);
        });
    }

    /** 一覧に出す文字
     * @param s 棋譜の内容
     * @return 日時、対局者名、手数、結果
     */
    private String label(KifuFolder.Summary s) {
        final String[] keys = activity.getResources().getStringArray(R.array.kifu_end_keys);
        final String[] names = activity.getResources().getStringArray(R.array.kifu_end_names);
        String end = s.end();
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(end)) {
                end = names[i];
            }
        }
        return activity.getString(R.string.kifu_item, s.time(), s.black(), s.white(), s.moves(), end);
    }

    /** 選んである棋譜を、選ばれたフォルダにコピーする (アプリの中の棋譜はそのまま残す)
     * @param tree コピー先のフォルダ (やめた場合は null)
     */
    private void copyTo(Uri tree) {
        final List<File> files = viewModel.getPendingKifu();
        viewModel.setPendingKifu(null);
        if ((tree == null) || (files == null)) {
            return;
        }
        final ContentResolver resolver = activity.getContentResolver();
        final Context context = activity.getApplicationContext();
        final MainViewModel model = viewModel;
        model.requestFile(new MessageFileRequest<>(true, () -> {
            final Uri parent = DocumentsContract.buildDocumentUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree));
            int count = 0;
            for (File file : files) {
                try {
                    copy(resolver, parent, file);
                    count++;
                } catch (IOException | RuntimeException e) {  // 提供側のアプリの都合で RuntimeException にもなる
                    model.appendLog("Save NG file=" + file.getName() + " e=" + e.getMessage());
                }
            }
            model.appendLog("Save OK count=" + count + "/" + files.size() + " uri=" + tree);
            return count;
        }, count -> Toast.makeText(context, context.getString(R.string.kifu_saved, count, files.size()),
                Toast.LENGTH_LONG).show(), e -> model.appendLog("Save NG e=" + e.getMessage())));
    }

    /** 棋譜を 1 つコピーする。同じ名前のファイルがあれば、別の名前になる (上書きしない)
     * @param resolver ContentResolver
     * @param parent コピー先のフォルダ
     * @param file 棋譜
     * @throws IOException コピーできなかった場合
     */
    private static void copy(ContentResolver resolver, Uri parent, File file) throws IOException {
        final byte[] data = Files.readAllBytes(file.toPath());  // 読めないときに、空のファイルを作らないように先に読む
        final Uri uri = DocumentsContract.createDocument(
                resolver, parent, "application/octet-stream", file.getName());
        if (uri == null) {
            throw new FileNotFoundException("cannot create");
        }
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) {
                throw new FileNotFoundException("cannot open");
            }
            out.write(data);
        }
    }

    /** 確かめてから、残っている棋譜を全部消す (途中の手入力の対局の棋譜は残す) */
    void showDeleteAll() {
        final int size = KifuFolder.list(folder()).size();
        if (size == 0) {
            showNone();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.kifu_delete_all)
                .setMessage(activity.getString(R.string.kifu_confirm_delete, size))
                .setPositiveButton(R.string.kifu_delete, (d, w) -> {
                    final File dir = folder();
                    final HandServer hand = viewModel.getHandServer();
                    final Context context = activity.getApplicationContext();
                    // 棋譜を書くのと同じスレッドで消すので、書いている途中には消さない
                    viewModel.requestFile(new MessageFileRequest<>(false, () -> {
                        final String playing = ((hand != null) && !hand.game().isFinished())
                                ? hand.game().fileName() : null;
                        return KifuFolder.deleteAll(dir, playing);
                    }, count -> {
                        viewModel.appendLog("Delete kifu count=" + count);
                        Toast.makeText(context, context.getString(R.string.kifu_deleted, count),
                                Toast.LENGTH_LONG).show();
                    }, e -> viewModel.appendLog("Delete NG e=" + e.getMessage())));
                })
                .setNegativeButton(R.string.hand_cancel, null)
                .show();
    }

    /** 短い知らせを出す
     * @param message 文
     */
    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
