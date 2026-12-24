package com.qingting.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 所有需要记住的东西：我的最爱、播放队列、播放位置、模式。只存在本机。 */
final class Store {
    static final int REPEAT_OFF = 0, REPEAT_ALL = 1, REPEAT_ONE = 2;

    private Store() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("player", Context.MODE_PRIVATE);
    }

    // ---- 我的最爱 ----
    static Set<String> favs(Context c) {
        return new HashSet<>(p(c).getStringSet("favs", new HashSet<>()));
    }

    static boolean isFav(Context c, long id) {
        return favs(c).contains(String.valueOf(id));
    }

    static void toggleFav(Context c, long id) {
        if (id < 0) return;
        Set<String> f = favs(c);
        String k = String.valueOf(id);
        if (!f.remove(k)) f.add(k);
        p(c).edit().putStringSet("favs", f).apply();
    }

    static void setFavs(Context c, Set<String> favs) {
        p(c).edit().putStringSet("favs", favs).apply();
    }

    // ---- 文件夹 ----
    static String folders(Context c) { return p(c).getString("folders", "[]"); }

    static void setFolders(Context c, String json) { p(c).edit().putString("folders", json).apply(); }

    // ---- 正在播放 ----
    static void saveNow(Context c, Song s) {
        p(c).edit().putLong("nowId", s.id).putString("nowTitle", s.title)
                .putString("nowArtist", s.artist).putInt("pos", 0).putLong("coverId", -1).apply();
    }

    static long nowId(Context c) { return p(c).getLong("nowId", -1); }

    static String nowTitle(Context c) { return p(c).getString("nowTitle", "还没有播放"); }

    static String nowArtist(Context c) { return p(c).getString("nowArtist", "点这里选一首歌"); }

    static int pos(Context c) { return p(c).getInt("pos", 0); }

    static void savePos(Context c, int ms) { p(c).edit().putInt("pos", ms).apply(); }

    // ---- 队列 ----
    static void saveQueue(Context c, List<Song> queue) {
        StringBuilder b = new StringBuilder();
        for (Song s : queue) b.append(s.id).append(',');
        p(c).edit().putString("queue", b.toString()).apply();
    }

    static List<Long> queue(Context c) {
        List<Long> out = new ArrayList<>();
        for (String s : p(c).getString("queue", "").split(",")) {
            if (!s.isEmpty()) out.add(Long.parseLong(s));
        }
        return out;
    }

    // ---- 模式 ----
    static boolean shuffle(Context c) { return p(c).getBoolean("shuffle", false); }

    static void setShuffle(Context c, boolean on) { p(c).edit().putBoolean("shuffle", on).apply(); }

    static int repeat(Context c) { return p(c).getInt("repeat", REPEAT_ALL); }

    static void setRepeat(Context c, int mode) { p(c).edit().putInt("repeat", mode).apply(); }

    // ---- 当前封面（给桌面组件用）----
    private static File coverFile(Context c) { return new File(c.getFilesDir(), "cover.jpg"); }

    static boolean writeCover(Context c, Bitmap b) {
        try (FileOutputStream out = new FileOutputStream(coverFile(c))) {
            return b.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (IOException e) {
            return false;
        }
    }

    static void setCoverId(Context c, long id) { p(c).edit().putLong("coverId", id).apply(); }

    static Bitmap cover(Context c) {
        long id = p(c).getLong("coverId", -1);
        if (id < 0 || id != nowId(c)) return null;
        return BitmapFactory.decodeFile(coverFile(c).getPath());
    }
}
