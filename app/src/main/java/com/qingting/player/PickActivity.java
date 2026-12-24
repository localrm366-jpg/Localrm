package com.qingting.player;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 一次勾选多首歌，放进「我的最爱」或某个文件夹。 */
public class PickActivity extends Activity {
    /** 文件夹 id；不传则表示我的最爱。 */
    static final String FOLDER = "folder";

    private final Set<Long> chosen = new LinkedHashSet<>();
    private List<Song> all = new ArrayList<>();
    private List<Song> shown = new ArrayList<>();
    private String query = "";
    private Folder folder;
    private TextView done;
    private final Rows rows = new Rows();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.pick);
        String id = getIntent().getStringExtra(FOLDER);
        if (id != null) {
            folder = Folder.find(this, id);
            if (folder == null) {
                finish();
                return;
            }
        }
        long[] kept = state == null ? null : state.getLongArray("chosen");
        if (kept != null) for (long k : kept) chosen.add(k);
        else if (folder != null) chosen.addAll(folder.songs);
        else for (String s : Store.favs(this)) chosen.add(Long.parseLong(s));

        ((TextView) findViewById(R.id.pick_title)).setText(folder == null ? "我的最爱" : folder.name);
        done = findViewById(R.id.pick_done);
        done.setOnClickListener(v -> save());
        findViewById(R.id.pick_close).setOnClickListener(v -> finish());

        ListView list = findViewById(R.id.pick_list);
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, pos, x) -> {
            Long song = shown.get(pos).id;
            if (!chosen.remove(song)) chosen.add(song);
            rows.notifyDataSetChanged();
            countDone();
        });
        ((EditText) findViewById(R.id.pick_search)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                query = e.toString().trim().toLowerCase(Locale.ROOT);
                filter();
            }
        });
        new Thread(() -> {
            List<Song> songs = Library.load(getApplicationContext());
            runOnUiThread(() -> {
                all = songs;
                filter();
                countDone();
            });
        }).start();
        countDone();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        long[] ids = new long[chosen.size()];
        int i = 0;
        for (Long id : chosen) ids[i++] = id;
        out.putLongArray("chosen", ids);
    }

    private void filter() {
        shown = new ArrayList<>();
        for (Song s : all) if (s.matches(query)) shown.add(s);
        rows.notifyDataSetChanged();
    }

    private void countDone() {
        int n = 0;
        for (Song s : all) if (chosen.contains(s.id)) n++;
        done.setText("完成（" + n + "）");
    }

    private void save() {
        if (folder != null) {
            folder.songs.clear();
            folder.songs.addAll(chosen);
            Folder.save(this);
        } else {
            Set<String> favs = new HashSet<>();
            for (Long id : chosen) favs.add(String.valueOf(id));
            Store.setFavs(this, favs);
            PlayerService.changed(this);
        }
        finish();
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return shown.get(i).id; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.pick_row, parent, false);
            Song s = shown.get(i);
            boolean on = chosen.contains(s.id);
            ((TextView) v.findViewById(R.id.pick_name)).setText(s.title);
            ((TextView) v.findViewById(R.id.pick_sub)).setText(s.artist);
            ImageView box = v.findViewById(R.id.pick_box);
            box.setImageResource(on ? R.drawable.ic_checked : R.drawable.ic_unchecked);
            box.setColorFilter(getColor(on ? R.color.accent : R.color.muted));
            box.setContentDescription(on ? "已选" : "未选");
            return v;
        }
    }
}
