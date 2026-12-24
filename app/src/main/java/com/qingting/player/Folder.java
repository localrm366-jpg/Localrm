package com.qingting.player;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 歌曲文件夹。有两种：
 * path 为 null：自己新建的，手动挑歌；
 * path 不为 null：对应手机里的真实文件夹，里面增减歌曲会自动同步。
 */
final class Folder {
    final String id;
    String name;
    final String path;
    final Set<Long> songs = new LinkedHashSet<>();

    private static List<Folder> cache;   // 只在主线程访问

    private Folder(String id, String name, String path) {
        this.id = id;
        this.name = name;
        this.path = path;
    }

    boolean contains(Song s) {
        return path != null ? path.equals(s.dir) : songs.contains(s.id);
    }

    int count(List<Song> all) {
        int n = 0;
        for (Song s : all) if (contains(s)) n++;
        return n;
    }

    static List<Folder> list(Context c) {
        if (cache != null) return cache;
        List<Folder> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Store.folders(c));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Folder f = new Folder(o.getString("id"), o.getString("name"),
                        o.has("path") ? o.getString("path") : null);
                JSONArray s = o.getJSONArray("songs");
                for (int j = 0; j < s.length(); j++) f.songs.add(s.getLong(j));
                out.add(f);
            }
        } catch (JSONException e) {
            // 数据损坏时保留已读出的部分
        }
        cache = out;
        return out;
    }

    static Folder find(Context c, String id) {
        for (Folder f : list(c)) if (f.id.equals(id)) return f;
        return null;
    }

    static Folder add(Context c, String name, String path) {
        Folder f = new Folder(java.util.UUID.randomUUID().toString(), name, path);
        list(c).add(f);
        save(c);
        return f;
    }

    static void remove(Context c, Folder f) {
        list(c).remove(f);
        save(c);
        Order.forget(c, f.id);
    }

    static void save(Context c) {
        JSONArray a = new JSONArray();
        try {
            for (Folder f : list(c)) {
                JSONArray s = new JSONArray();
                for (Long id : f.songs) s.put(id.longValue());
                JSONObject o = new JSONObject();
                o.put("id", f.id);
                o.put("name", f.name);
                if (f.path != null) o.put("path", f.path);
                o.put("songs", s);
                a.put(o);
            }
        } catch (JSONException e) {
            return;
        }
        Store.setFolders(c, a.toString());
    }
}
