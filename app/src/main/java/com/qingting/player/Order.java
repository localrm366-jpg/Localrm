package com.qingting.player;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 每个列表各自的排列方式。key 为 ALL、FAV 或文件夹 id。 */
final class Order {
    static final String ALL = "all", FAV = "fav";
    static final int TITLE = 0, ARTIST = 1, RECENT = 2, CUSTOM = 3;

    // 整个曲库按歌手 / 时间排好的结果，避免每次刷新重排
    private static List<Song> sortedFrom, byArtist, byRecent;

    private Order() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("order", Context.MODE_PRIVATE);
    }

    static int mode(Context c, String key) { return p(c).getInt("mode:" + key, TITLE); }

    static void setMode(Context c, String key, int mode) {
        p(c).edit().putInt("mode:" + key, mode).apply();
    }

    static boolean hasCustom(Context c, String key) {
        return !p(c).getString("ids:" + key, "").isEmpty();
    }

    static List<Long> custom(Context c, String key) {
        List<Long> out = new ArrayList<>();
        for (String id : p(c).getString("ids:" + key, "").split(",")) {
            if (!id.isEmpty()) out.add(Long.parseLong(id));
        }
        return out;
    }

    /** 保存自定义顺序，并让这个列表使用它。 */
    static void setCustom(Context c, String key, List<Song> songs) {
        StringBuilder b = new StringBuilder();
        for (Song s : songs) b.append(s.id).append(',');
        p(c).edit().putString("ids:" + key, b.toString()).putInt("mode:" + key, CUSTOM).apply();
    }

    static void forget(Context c, String key) {
        p(c).edit().remove("ids:" + key).remove("mode:" + key).apply();
    }

    /** 某个列表里的全部歌曲，按它当前的方式排好。all 须已按歌名排序。 */
    static List<Song> songs(Context c, List<Song> all, String key) {
        return songs(c, all, key, mode(c, key));
    }

    static List<Song> songs(Context c, List<Song> all, String key, int mode) {
        Set<String> favs = key.equals(FAV) ? Store.favs(c) : null;
        Folder folder = key.equals(ALL) || key.equals(FAV) ? null : Folder.find(c, key);
        List<Song> out = new ArrayList<>();
        for (Song s : base(all, mode)) {
            if (favs != null && !favs.contains(String.valueOf(s.id))) continue;
            if (folder != null && !folder.contains(s)) continue;
            out.add(s);
        }
        if (mode == CUSTOM) {
            Map<Long, Integer> rank = new HashMap<>();
            for (Long id : custom(c, key)) rank.put(id, rank.size());
            // 新加进来、还没排过的歌放在最后
            out.sort(Comparator.comparingInt(s -> rank.getOrDefault(s.id, Integer.MAX_VALUE)));
        }
        return out;
    }

    private static List<Song> base(List<Song> all, int mode) {
        if (sortedFrom != all) {
            sortedFrom = all;
            byArtist = null;
            byRecent = null;
        }
        if (mode == ARTIST) {
            if (byArtist == null) {
                Collator zh = Collator.getInstance(Locale.CHINA);
                byArtist = new ArrayList<>(all);
                byArtist.sort((a, b) -> zh.compare(a.artist, b.artist));
            }
            return byArtist;
        }
        if (mode == RECENT) {
            if (byRecent == null) {
                byRecent = new ArrayList<>(all);
                byRecent.sort((a, b) -> Long.compare(b.added, a.added));
            }
            return byRecent;
        }
        return all;
    }
}
