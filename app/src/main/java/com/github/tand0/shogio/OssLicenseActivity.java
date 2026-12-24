package com.github.tand0.shogio;

import android.os.Bundle;
import android.text.util.Linkify;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * OSS ライセンス表示画面。
 * このアプリに入っているオープンソースソフトウェアの一覧 (assets/oss/licenses.tsv) を表示し、
 * 選んだもののライセンス本文 (assets/oss の下のファイル) を表示する
 */
public class OssLicenseActivity extends AppCompatActivity {

    /** 一覧 */
    private List<OssLicense> licenses = new ArrayList<>();

    /**
     * 画面の生成
     * @param savedInstanceState 再生成時に保存された状態 (初回は null)
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_oss_license);
        setTitle(R.string.action_oss_license);
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);  // 戻るボタン
        }
        final View root = findViewById(R.id.oss_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            final Insets systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return windowInsets;
        });
        //
        try {
            licenses = OssLicense.parse(readAsset(OssLicense.LIST));
        } catch (IOException e) {
            licenses = new ArrayList<>();
        }
        final List<String> rows = new ArrayList<>(licenses.size());
        for (OssLicense x : licenses) {
            rows.add(x.name() + "\n" + x.license());
        }
        final ListView list = findViewById(R.id.oss_list);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, rows));
        list.setOnItemClickListener((parent, view, position, id) -> show(licenses.get(position)));
    }

    /**
     * ライセンス本文を表示する
     * @param x 選んだもの
     */
    private void show(OssLicense x) {
        final StringBuilder sb = new StringBuilder();
        sb.append(x.modules()).append("\n\n");
        sb.append(x.license()).append("\n").append(x.url()).append("\n\n");
        if (x.hasFile()) {
            try {
                sb.append(readAsset(OssLicense.DIR + x.file()));
            } catch (IOException e) {
                sb.append(getString(R.string.oss_license_read_error));
            }
        }
        final TextView text = new TextView(this);
        text.setText(sb);
        text.setTextIsSelectable(true);
        Linkify.addLinks(text, Linkify.WEB_URLS);
        final int pad = (int) (16 * getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad, pad, pad);
        final ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        new AlertDialog.Builder(this)
                .setTitle(x.name())
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /**
     * assets のファイルを読む
     * @param name ファイルの名前 (assets の下)
     * @return 中身
     * @throws IOException 読めない場合
     */
    private String readAsset(String name) throws IOException {
        try (InputStream in = getAssets().open(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * アクションバーの戻るボタン
     * @param item 選ばれたメニュー
     * @return 処理した場合は true
     */
    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
