package com.qingting.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.text.InputType;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final LruCache<Long, Bitmap> thumbs = new LruCache<>(200);
    private final Set<Long> noThumb = new HashSet<>();
    private final Runnable onPlayer = this::refresh;

    private List<Song> all = new ArrayList<>();
    private List<Song> shown = new ArrayList<>();
    private Set<String> favs = new HashSet<>();
    private static final int ALL = 0, FAV = 1, FOLDERS = 2;
    private int tab = ALL;
    private String openFolder;          // 正在查看的文件夹 id；null 表示在看文件夹列表
    private List<Folder> folders = new ArrayList<>();
    private ListView list;
    private boolean loaded, seeking, asked;
    private String query = "";
    private long coverShown = -2;

    private final Songs adapter = new Songs();
    private final FolderRows folderAdapter = new FolderRows();
    private TextView update, tabFolder, barTitle, barSort, barA, barB;
    private View bar;
    private TextView tabAll, tabFav, empty, grant, miniTitle, miniArtist, nowTitle, nowArtist, timeNow, timeAll;
    private ImageView miniArt, miniPlay, nowArt, nowPlay, nowFav, nowShuffle, nowRepeat;
    private View mini, nowPanel;
    private SeekBar seek;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        tabAll = findViewById(R.id.tab_all);
        tabFav = findViewById(R.id.tab_fav);
        empty = findViewById(R.id.empty);
        grant = findViewById(R.id.grant);
        mini = findViewById(R.id.mini);
        miniArt = findViewById(R.id.mini_art);
        miniTitle = findViewById(R.id.mini_title);
        miniArtist = findViewById(R.id.mini_artist);
        miniPlay = findViewById(R.id.mini_play);
        nowPanel = findViewById(R.id.now);
        nowArt = findViewById(R.id.now_art);
        nowTitle = findViewById(R.id.now_title);
        nowArtist = findViewById(R.id.now_artist);
        nowPlay = findViewById(R.id.now_play);
        nowFav = findViewById(R.id.now_fav);
        nowShuffle = findViewById(R.id.now_shuffle);
        nowRepeat = findViewById(R.id.now_repeat);
        timeNow = findViewById(R.id.time_now);
        timeAll = findViewById(R.id.time_all);
        seek = findViewById(R.id.seek);
        miniArt.setClipToOutline(true);
        nowArt.setClipToOutline(true);

        tabFolder = findViewById(R.id.tab_folder);
        bar = findViewById(R.id.bar);
        barTitle = findViewById(R.id.bar_title);
        barSort = findViewById(R.id.bar_sort);
        barSort.setOnClickListener(v -> sortMenu());
        barA = findViewById(R.id.bar_a);
        barB = findViewById(R.id.bar_b);

        list = findViewById(R.id.list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            hideKeyboard();
            if (showingFolders()) show(FOLDERS, folders.get(pos).id);
            else PlayerService.playList(this, shown, shown.get(pos));
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            if (showingFolders()) folderMenu(folders.get(pos));
            else songMenu(shown.get(pos));
            return true;
        });

        tabAll.setOnClickListener(v -> show(ALL, null));
        tabFav.setOnClickListener(v -> show(FAV, null));
        tabFolder.setOnClickListener(v -> show(FOLDERS, null));
        barTitle.setOnClickListener(v -> { if (openFolder != null) show(FOLDERS, null); });
        grant.setOnClickListener(v -> askPermission());
        findViewById(R.id.open_settings).setOnClickListener(v -> {
            hideKeyboard();
            startActivity(new Intent(this, SettingsActivity.class));
        });
        update = findViewById(R.id.update);
        update.setOnClickListener(v -> Updater.install(this));
        findViewById(R.id.open_sound).setOnClickListener(v -> openSound());
        findViewById(R.id.now_clip).setOnClickListener(v -> {
            long id = Store.nowId(this);
            for (Song s : all) if (s.id == id) { clip(s); return; }
        });
        findViewById(R.id.now_sound).setOnClickListener(v -> openSound());
        findViewById(R.id.add_widget).setOnClickListener(v -> addWidget());
        ((EditText) findViewById(R.id.search)).addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                query = e.toString().trim().toLowerCase(Locale.ROOT);
                filter();
            }
        });

        mini.setOnClickListener(v -> { hideKeyboard(); showNow(true); });
        // 滑动切歌：封面跟着手指走，松手后按距离或速度决定切换还是弹回。返回 false，单击照常。
        View.OnTouchListener onSwipe = (v, e) -> { swipeTouch(e); return false; };
        mini.setOnTouchListener(onSwipe);
        nowArt.setOnTouchListener(onSwipe);
        nowTitle.setOnTouchListener(onSwipe);
        nowArtist.setOnTouchListener(onSwipe);
        nowPanel.setOnTouchListener(onSwipe);   // 整个播放页都能滑；进度条和按钮自己处理触摸
        findViewById(R.id.now_close).setOnClickListener(v -> showNow(false));
        miniPlay.setOnClickListener(v -> toggle());
        nowPlay.setOnClickListener(v -> toggle());
        findViewById(R.id.mini_next).setOnClickListener(v -> PlayerService.send(this, PlayerService.NEXT));
        findViewById(R.id.now_next).setOnClickListener(v -> PlayerService.send(this, PlayerService.NEXT));
        findViewById(R.id.now_prev).setOnClickListener(v -> PlayerService.send(this, PlayerService.PREV));
        nowFav.setOnClickListener(v -> toggleFav(Store.nowId(this)));
        nowShuffle.setOnClickListener(v -> {
            boolean on = !Store.shuffle(this);
            if (PlayerService.self != null) PlayerService.self.setShuffle(on);
            else Store.setShuffle(this, on);
            toast(on ? "随机播放：开" : "随机播放：关");
            refresh();
        });
        nowRepeat.setOnClickListener(v -> {
            int mode = (Store.repeat(this) + 1) % 3;
            Store.setRepeat(this, mode);
            toast(new String[]{"播完列表后停止", "列表循环", "单曲循环"}[mode]);
            refresh();
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int ms, boolean byUser) {
                if (byUser) timeNow.setText(time(ms));
            }
            @Override public void onStartTrackingTouch(SeekBar b) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar b) {
                seeking = false;
                if (PlayerService.self != null) PlayerService.self.seek(b.getProgress());
                else Store.savePos(MainActivity.this, b.getProgress());
            }
        });

        if (state != null) {
            tab = state.getInt("tab", ALL);
            openFolder = state.getString("folder");
            showNow(state.getBoolean("now"));
        }
        if (!hasPermission()) askPermission();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putString("folder", openFolder);
        out.putBoolean("now", nowPanel.getVisibility() == View.VISIBLE);
    }

    @Override
    protected void onStart() {
        super.onStart();
        PlayerService.listeners.add(onPlayer);
        reload();
        refresh();
        main.post(tick);
        Updater.check(this, false);
    }

    @Override
    protected void onStop() {
        PlayerService.listeners.remove(onPlayer);
        main.removeCallbacks(tick);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (nowPanel.getVisibility() == View.VISIBLE) showNow(false);
        else if (openFolder != null) show(FOLDERS, null);
        else super.onBackPressed();
    }

    // ---------- 权限 ----------

    private static String audioPermission() {
        return Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private boolean hasPermission() {
        return checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermission() {
        if (asked && !shouldShowRequestPermissionRationale(audioPermission())) {
            // 已被永久拒绝，只能去系统设置里打开
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        requestPermissions(Build.VERSION.SDK_INT >= 33
                ? new String[]{audioPermission(), Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{audioPermission()}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        asked = true;
        reload();
    }

    // ---------- 列表 ----------

    private void reload() {
        if (!hasPermission()) {
            filter();
            return;
        }
        io.execute(() -> {
            List<Song> songs = Library.load(getApplicationContext());
            main.post(() -> {
                all = songs;
                loaded = true;
                Backup.settle(this, songs);
                refresh();
            });
        });
    }

    private void filter() {
        favs = Store.favs(this);
        Folder open = openFolder == null ? null : Folder.find(this, openFolder);
        if (open == null) openFolder = null;
        List<Song> out = new ArrayList<>();
        for (Song s : Order.songs(this, all, listKey())) if (s.matches(query)) out.add(s);
        shown = out;
        folders = new ArrayList<>();
        for (Folder f : Folder.list(this)) {
            if (query.isEmpty() || f.name.toLowerCase(Locale.ROOT).contains(query)) folders.add(f);
        }
        BaseAdapter wanted = showingFolders() ? folderAdapter : adapter;
        if (list.getAdapter() != wanted) list.setAdapter(wanted);
        else wanted.notifyDataSetChanged();

        tabAll.setSelected(tab == ALL);
        tabFav.setSelected(tab == FAV);
        tabFolder.setSelected(tab == FOLDERS);
        paintBar(open);
        boolean nothing = showingFolders() ? folders.isEmpty() : out.isEmpty();
        boolean allowed = hasPermission();
        grant.setVisibility(allowed ? View.GONE : View.VISIBLE);
        empty.setVisibility(nothing ? View.VISIBLE : View.GONE);
        if (!allowed) empty.setText("需要读取音乐的权限，才能列出手机里的歌");
        else if (!loaded) empty.setText("正在读取歌曲");
        else if (all.isEmpty()) empty.setText("手机里还没有音乐文件。\n把 MP3、FLAC 等文件放进 Music 或 Download 文件夹，再回到这里。");
        else if (!query.isEmpty()) empty.setText(showingFolders() ? "没有找到相关文件夹" : "没有找到相关歌曲");
        else if (tab == FAV) empty.setText("还没有最爱的歌。\n点上面的「选择歌曲」一次勾选多首，或点歌曲右边的爱心。");
        else if (open == null) empty.setText("还没有文件夹。\n「新建」可以自己挑歌；「从手机添加」可以加入手机里已有的音乐文件夹。");
        else if (open.path != null) empty.setText("手机里的这个文件夹没有歌曲了");
        else empty.setText("文件夹是空的，点上面的「选择歌曲」加入");
    }

    private void toggleFav(long id) {
        Store.toggleFav(this, id);
        toast(Store.isFav(this, id) ? "已加入我的最爱" : "已从我的最爱移除");
        PlayerService.changed(this);
    }

    /** 当前列表在 Order 里的名字。 */
    private String listKey() {
        return tab == FAV ? Order.FAV : openFolder != null ? openFolder : Order.ALL;
    }

    private void sortMenu() {
        String key = listKey();
        new AlertDialog.Builder(this).setTitle("歌曲顺序")
                .setSingleChoiceItems(new String[]{"按歌名", "按歌手", "最近加入手机的在前", "自定义（拖动调整）"},
                        Order.mode(this, key), (d, mode) -> {
                            d.dismiss();
                            if (mode == Order.CUSTOM) {
                                hideKeyboard();
                                startActivity(new Intent(this, OrderActivity.class)
                                        .putExtra(OrderActivity.KEY, key));
                                return;
                            }
                            Order.setMode(this, key, mode);
                            PlayerService.reordered(this, Order.songs(this, all, key));
                            filter();
                            list.setSelection(0);
                        })
                .setNegativeButton("取消", null).show();
    }

    private boolean showingFolders() { return tab == FOLDERS && openFolder == null; }

    private void show(int newTab, String folder) {
        tab = newTab;
        openFolder = folder;
        filter();
        list.setSelection(0);
    }

    /** 标签下面的一行：当前位置和可用操作。 */
    private void paintBar(Folder open) {
        bar.setVisibility(hasPermission() ? View.VISIBLE : View.GONE);
        barSort.setVisibility(showingFolders() || shown.isEmpty() ? View.GONE : View.VISIBLE);
        barB.setVisibility(tab == FOLDERS ? View.VISIBLE : View.GONE);
        if (tab == ALL) {
            barTitle.setText(shown.size() + " 首");
        } else if (tab == FAV) {
            barTitle.setText(shown.size() + " 首");
            barA.setText("选择歌曲");
            barA.setOnClickListener(v -> pick(null));
        } else if (open == null) {
            barTitle.setText(folders.size() + " 个");
            barA.setText("新建");
            barA.setOnClickListener(v -> askName("新建文件夹", "", name -> {
                Folder f = Folder.add(this, name, null);
                show(FOLDERS, f.id);
                pick(f);
            }));
            barB.setText("从手机添加");
            barB.setOnClickListener(v -> addPhoneFolders());
        } else {
            barTitle.setText("‹ " + open.name);
            barA.setText("选择歌曲");
            barA.setOnClickListener(v -> pick(open));
            barB.setText("更多");
            barB.setOnClickListener(v -> folderMenu(open));
        }
        // 手机文件夹的内容自动同步，不能手动挑歌
        barA.setVisibility(tab == ALL || (open != null && open.path != null) ? View.GONE : View.VISIBLE);
    }

    private void pick(Folder f) {
        hideKeyboard();
        Intent i = new Intent(this, PickActivity.class);
        if (f != null) i.putExtra(PickActivity.FOLDER, f.id);
        startActivity(i);
    }

    // ---------- 菜单和对话框 ----------

    private void songMenu(Song s) {
        Folder open = openFolder == null ? null : Folder.find(this, openFolder);
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add(Store.isFav(this, s.id) ? "从我的最爱移除" : "加入我的最爱");
        acts.add(() -> toggleFav(s.id));
        names.add("加入文件夹");
        acts.add(() -> addToFolder(s));
        names.add("剪辑");
        acts.add(() -> clip(s));
        if (open != null && open.path == null) {
            names.add("移出「" + open.name + "」");
            acts.add(() -> {
                open.songs.remove(s.id);
                Folder.save(this);
                filter();
            });
        }
        new AlertDialog.Builder(this).setTitle(s.title)
                .setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run()).show();
    }

    private void addToFolder(Song s) {
        List<Folder> own = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Folder f : Folder.list(this)) {
            if (f.path == null) {
                own.add(f);
                names.add(f.name);
            }
        }
        names.add("＋ 新建文件夹");
        new AlertDialog.Builder(this).setTitle("加入文件夹")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    if (i < own.size()) putInto(own.get(i), s);
                    else askName("新建文件夹", "", name -> putInto(Folder.add(this, name, null), s));
                }).show();
    }

    private void putInto(Folder f, Song s) {
        f.songs.add(s.id);
        Folder.save(this);
        toast("已加入「" + f.name + "」");
        filter();
    }

    private void folderMenu(Folder f) {
        new AlertDialog.Builder(this).setTitle(f.name)
                .setItems(new String[]{"重命名", "删除文件夹"}, (d, i) -> {
                    if (i == 0) {
                        askName("重命名", f.name, name -> {
                            f.name = name;
                            Folder.save(this);
                            filter();
                        });
                    } else {
                        new AlertDialog.Builder(this).setTitle("删除「" + f.name + "」？")
                                .setMessage("只从清听里移除，手机里的歌曲文件不会被删除。")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("删除", (x, y) -> {
                                    Folder.remove(this, f);
                                    filter();
                                }).show();
                    }
                }).show();
    }

    private void askName(String title, String old, Consumer<String> then) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("文件夹名称");
        input.setText(old);
        input.setSelection(old.length());
        FrameLayout box = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(this).setTitle(title).setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, i) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) toast("请输入名称");
                    else then.accept(name);
                }).show();
    }

    /** 列出手机里含有音乐、还没添加过的文件夹，可多选。 */
    private void addPhoneFolders() {
        TreeMap<String, Integer> count = new TreeMap<>();
        for (Song s : all) if (!s.dir.isEmpty()) count.merge(s.dir, 1, Integer::sum);
        for (Folder f : Folder.list(this)) if (f.path != null) count.remove(f.path);
        if (count.isEmpty()) {
            toast(all.isEmpty() ? "手机里还没有音乐文件" : "含音乐的文件夹都已添加");
            return;
        }
        List<String> paths = new ArrayList<>(count.keySet());
        String[] names = new String[paths.size()];
        for (int i = 0; i < names.length; i++) {
            String p = paths.get(i);
            names[i] = lastPart(p) + "（" + count.get(p) + " 首）\n" + p.replace("/storage/emulated/0/", "");
        }
        boolean[] on = new boolean[names.length];
        new AlertDialog.Builder(this).setTitle("选择手机里的文件夹")
                .setMultiChoiceItems(names, on, (d, i, checked) -> on[i] = checked)
                .setNegativeButton("取消", null)
                .setPositiveButton("添加", (d, w) -> {
                    for (int i = 0; i < on.length; i++) {
                        if (on[i]) Folder.add(this, lastPart(paths.get(i)), paths.get(i));
                    }
                    filter();
                }).show();
    }

    private static String lastPart(String path) {
        return path.equals("/storage/emulated/0") ? "手机存储" : path.substring(path.lastIndexOf('/') + 1);
    }

    private final class FolderRows extends BaseAdapter {
        @Override public int getCount() { return folders.size(); }
        @Override public Object getItem(int i) { return folders.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.folder_row, parent, false);
            Folder f = folders.get(i);
            ((TextView) v.findViewById(R.id.folder_name)).setText(f.name);
            ((TextView) v.findViewById(R.id.folder_sub)).setText(
                    f.count(all) + " 首" + (f.path == null ? "" : " · 手机文件夹"));
            v.findViewById(R.id.folder_more).setOnClickListener(x -> folderMenu(f));
            return v;
        }
    }

    private final class Songs extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return shown.get(i).id; }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) {
                v = getLayoutInflater().inflate(R.layout.row, parent, false);
                v.findViewById(R.id.row_art).setClipToOutline(true);
            }
            Song s = shown.get(i);
            TextView title = v.findViewById(R.id.row_title);
            TextView sub = v.findViewById(R.id.row_sub);
            ImageView heart = v.findViewById(R.id.row_fav);
            boolean fav = favs.contains(String.valueOf(s.id));
            title.setText(s.title);
            title.setTextColor(getColor(s.id == Store.nowId(MainActivity.this) ? R.color.accent : R.color.ink));
            sub.setText(s.artist + " · " + time(s.duration));
            paintHeart(heart, fav);
            heart.setOnClickListener(x -> toggleFav(s.id));
            v.findViewById(R.id.row_more).setOnClickListener(x -> songMenu(s));
            bindThumb(v.findViewById(R.id.row_art), s);
            return v;
        }
    }

    private void bindThumb(ImageView view, Song s) {
        view.setTag(s.id);
        Bitmap hit = thumbs.get(s.id);
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        view.setImageResource(R.drawable.art_empty);
        if (noThumb.contains(s.id)) return;
        io.execute(() -> {
            if (!Long.valueOf(s.id).equals(view.getTag())) return;   // 已经滑走
            Bitmap b = Library.art(getApplicationContext(), s, 144);
            main.post(() -> {
                if (b == null) {
                    noThumb.add(s.id);
                    return;
                }
                thumbs.put(s.id, b);
                if (Long.valueOf(s.id).equals(view.getTag())) view.setImageBitmap(b);
            });
        });
    }

    // ---------- 正在播放 ----------

    private void toggle() {
        PlayerService.send(this, PlayerService.TOGGLE);
    }

    private void showNow(boolean show) {
        nowPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) refresh();
    }

    private long duration() {
        PlayerService p = PlayerService.self;
        if (p != null && p.current() != null) return p.current().duration;
        long id = Store.nowId(this);
        for (Song s : all) if (s.id == id) return s.duration;
        return 0;
    }

    private void refresh() {
        filter();
        update.setVisibility(Updater.readyVersion == null ? View.GONE : View.VISIBLE);
        update.setText("新版 " + Updater.readyVersion + " 已下载，点这里更新");
        long id = Store.nowId(this);
        mini.setVisibility(id < 0 ? View.GONE : View.VISIBLE);
        if (id < 0) return;

        boolean playing = PlayerService.self != null && PlayerService.self.isPlaying();
        miniTitle.setText(Store.nowTitle(this));
        nowTitle.setText(Store.nowTitle(this));
        miniArtist.setText(Store.nowArtist(this));
        nowArtist.setText(Store.nowArtist(this));
        for (ImageView b : new ImageView[]{miniPlay, nowPlay}) {
            b.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            b.setContentDescription(playing ? "暂停" : "播放");
        }
        paintHeart(nowFav, favs.contains(String.valueOf(id)));

        boolean shuffle = Store.shuffle(this);
        int repeat = Store.repeat(this);
        nowShuffle.setColorFilter(getColor(shuffle ? R.color.accent : R.color.muted));
        nowShuffle.setContentDescription(shuffle ? "关闭随机播放" : "打开随机播放");
        nowRepeat.setImageResource(repeat == Store.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        nowRepeat.setColorFilter(getColor(repeat == Store.REPEAT_OFF ? R.color.muted : R.color.accent));

        if (coverShown != id) {
            Bitmap cover = Store.cover(this);
            if (cover != null) {
                miniArt.setImageBitmap(cover);
                nowArt.setImageBitmap(cover);
                coverShown = id;
            } else {
                miniArt.setImageResource(R.drawable.art_empty);
                nowArt.setImageResource(R.drawable.art_empty);
                coverShown = -2;
            }
        }
        showProgress();
    }

    private void showProgress() {
        if (seeking) return;
        int max = (int) duration();
        int at = PlayerService.self != null && PlayerService.self.current() != null
                ? PlayerService.self.position() : Store.pos(this);
        seek.setMax(Math.max(1, max));
        seek.setProgress(at);
        String now = time(at), whole = time(max);
        if (!now.contentEquals(timeNow.getText())) timeNow.setText(now);
        if (!whole.contentEquals(timeAll.getText())) timeAll.setText(whole);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (nowPanel.getVisibility() == View.VISIBLE) showProgress();
            main.postDelayed(this, 500);
        }
    };

    private void clip(Song s) {
        startActivity(new Intent(this, ClipActivity.class).putExtra(ClipActivity.ID, s.id)
                .putExtra(ClipActivity.TITLE, s.title).putExtra(ClipActivity.ARTIST, s.artist)
                .putExtra(ClipActivity.DURATION, s.duration));
    }

    // ---------- 滑动切歌的手势和动画 ----------
    private float downX, downY;
    private boolean dragging;
    private View dragArt;
    private VelocityTracker velocity;

    private void swipeTouch(MotionEvent e) {
        float dp = getResources().getDisplayMetrics().density;
        if (velocity == null) velocity = VelocityTracker.obtain();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                dragging = false;
                dragArt = nowPanel.getVisibility() == View.VISIBLE ? nowArt : miniArt;
                velocity.clear();
                velocity.addMovement(e);
                break;
            case MotionEvent.ACTION_MOVE: {
                velocity.addMovement(e);
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!dragging && Math.abs(dx) > 12 * dp && Math.abs(dx) > 1.5f * Math.abs(dy)) dragging = true;
                if (dragging) {
                    dragArt.setTranslationX(dx);
                    dragArt.setAlpha(1 - Math.min(.5f, Math.abs(dx) / nowPanel.getWidth()));
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                velocity.addMovement(e);
                velocity.computeCurrentVelocity(1000);
                float dx = e.getRawX() - downX, vx = velocity.getXVelocity();
                boolean was = dragging;
                dragging = false;
                if (!was) break;
                float width = nowPanel.getWidth();
                boolean flick = e.getActionMasked() == MotionEvent.ACTION_UP
                        && Math.abs(vx) > 800 * dp && Math.signum(vx) == Math.signum(dx);
                boolean far = Math.abs(dx) > Math.max(72 * dp, width * .25f);
                View art = dragArt;
                if (flick || far) {
                    int dir = dx < 0 ? -1 : 1;   // -1 向左：下一首；1 向右：上一首
                    art.animate().translationX(-dir * width).alpha(0).setDuration(140).withEndAction(() -> {
                        PlayerService.send(this, dir < 0 ? PlayerService.NEXT : PlayerService.PREV);
                        art.setTranslationX(dir * width);   // 新封面从另一侧滑入
                        art.animate().translationX(0).alpha(1).setDuration(220).start();
                    }).start();
                } else {
                    art.animate().translationX(0).alpha(1).setDuration(180).start();
                }
                break;
            }
        }
    }

    private void openSound() {
        hideKeyboard();
        startActivity(new Intent(this, SoundActivity.class));
    }

    // ---------- 桌面组件 ----------

    private void addWidget() {
        AppWidgetManager m = getSystemService(AppWidgetManager.class);
        boolean ok = m != null && m.isRequestPinAppWidgetSupported()
                && m.requestPinAppWidget(new ComponentName(this, Widget.class), null, null);
        if (!ok) toast("请长按桌面空白处，在「小组件」里找到「清听」");
    }

    // ---------- 小工具 ----------

    private void paintHeart(ImageView v, boolean fav) {
        v.setImageResource(fav ? R.drawable.ic_heart : R.drawable.ic_heart_outline);
        v.setColorFilter(getColor(fav ? R.color.heart : R.color.muted));
        v.setContentDescription(fav ? "取消最爱" : "加入最爱");
    }

    private static String time(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600
                ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        im.hideSoftInputFromWindow(mini.getWindowToken(), 0);
        findViewById(R.id.search).clearFocus();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
