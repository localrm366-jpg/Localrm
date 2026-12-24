package com.qingting.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 拖动调整某个列表的歌曲顺序。 */
public class OrderActivity extends Activity {
    static final String KEY = "key";

    private List<Song> songs = new ArrayList<>();
    private String key;
    private int dragging = -1;
    private boolean changed, ready;
    private DragList list;
    private final Rows rows = new Rows();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.order);
        key = getIntent().getStringExtra(KEY);
        findViewById(R.id.order_close).setOnClickListener(v -> leave());
        findViewById(R.id.order_done).setOnClickListener(v -> save());
        list = findViewById(R.id.order_list);
        list.setAdapter(rows);
        list.setMover(new DragList.Mover() {
            @Override public void move(int from, int to) {
                dragging = to;
                moveSong(from, to);
            }
            @Override public void dragging(int position) {
                dragging = position;
                rows.notifyDataSetChanged();
            }
        });
        list.setOnItemClickListener((p, v, pos, id) -> menu(pos));
        new Thread(() -> {
            List<Song> all = Library.load(getApplicationContext());
            runOnUiThread(() -> {
                // 排过就接着上次的自定义顺序，没排过就从当前看到的顺序开始
                int mode = Order.hasCustom(this, key) ? Order.CUSTOM : Order.mode(this, key);
                songs = Order.songs(this, all, key, mode);
                ready = true;
                rows.notifyDataSetChanged();
            });
        }).start();
    }

    @Override
    public void onBackPressed() { leave(); }

    private void leave() {
        if (!changed) {
            finish();
            return;
        }
        new AlertDialog.Builder(this).setTitle("保存新的顺序？")
                .setNegativeButton("不保存", (d, i) -> finish())
                .setPositiveButton("保存", (d, i) -> save()).show();
    }

    private void save() {
        if (!ready) return;
        Order.setCustom(this, key, songs);
        PlayerService.reordered(this, songs);
        finish();
    }

    private void moveSong(int from, int to) {
        songs.add(to, songs.remove(from));
        changed = true;
        rows.notifyDataSetChanged();
    }

    private void menu(int pos) {
        new AlertDialog.Builder(this).setTitle(songs.get(pos).title)
                .setItems(new String[]{"移到最前", "移到最后", "移到第几位"}, (d, i) -> {
                    if (i == 0) jump(pos, 0);
                    else if (i == 1) jump(pos, songs.size() - 1);
                    else askPlace(pos);
                }).show();
    }

    private void jump(int from, int to) {
        moveSong(from, to);
        list.setSelection(Math.max(0, to - 2));
    }

    private void askPlace(int pos) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("1 到 " + songs.size());
        new AlertDialog.Builder(this).setTitle("移到第几位").setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, i) -> {
                    try {
                        int n = Integer.parseInt(input.getText().toString().trim());
                        jump(pos, Math.max(1, Math.min(songs.size(), n)) - 1);
                    } catch (NumberFormatException ignored) {
                        // 没填数字就不移动
                    }
                }).show();
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return songs.size(); }
        @Override public Object getItem(int i) { return songs.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.order_row, parent, false);
            Song s = songs.get(i);
            ((TextView) v.findViewById(R.id.order_number)).setText(String.valueOf(i + 1));
            ((TextView) v.findViewById(R.id.order_name)).setText(s.title);
            ((TextView) v.findViewById(R.id.order_sub)).setText(s.artist);
            v.setBackgroundColor(getColor(i == dragging ? R.color.art : R.color.bg));
            return v;
        }
    }
}
