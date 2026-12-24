package com.qingting.player;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 把收藏、文件夹、顺序和音效写进用户选的一个文件，通常在他的 Google 云端硬盘里。
 * 歌曲编号每台手机都不同，所以备份里用歌名、歌手和时长来认歌。
 */
final class Backup {
    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private Backup() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("backup", Context.MODE_PRIVATE);
    }

    static Uri target(Context c) {
        String s = p(c).getString("uri", null);
        return s == null ? null : Uri.parse(s);
    }

    static String status(Context c) {
        Uri u = target(c);
        if (u == null) return "还没有连接";
        boolean drive = u.getAuthority() != null && u.getAuthority().startsWith("com.google.android.apps.docs");
        String where = drive ? "已连接你的 Google 云端硬盘" : "已连接手机里的备份文件（不在 Google 账号里）";
        long at = p(c).getLong("at", 0);
        if (p(c).getBoolean("failed", false)) return where + "\n上次备份没有成功，请点「立即备份」重试";
        return at == 0 ? where : where + "\n上次备份：" + DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(at));
    }

    /** 记住文件位置。restore 为 true 时先把里面的内容合并进来。 */
    static void connect(Context any, Uri uri, boolean restore, Consumer<String> done) {
        Context c = any.getApplicationContext();
        try {
            c.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            done.accept("这个位置不允许自动备份，请换一个");
            return;
        }
        if (!restore) {
            remember(c, uri);
            now(c, ok -> done.accept(ok ? "已连接，以后会自动备份" : "连接了，但备份没有成功"));
            return;
        }
        io.execute(() -> {
            JSONObject read = null;
            try {
                read = new JSONObject(new String(
                        Updater.read(c.getContentResolver().openInputStream(uri)), StandardCharsets.UTF_8));
                if (!read.has("qingting")) read = null;
            } catch (IOException | JSONException | RuntimeException e) {
                read = null;
            }
            JSONObject json = read;
            List<Song> all = Library.load(c);
            main.post(() -> {
                if (json == null) {
                    done.accept("这不是清听的备份文件，或暂时读不到");
                    return;
                }
                try {
                    int missing = merge(c, json, all, true);
                    remember(c, uri);
                    PlayerService.soundChanged();
                    PlayerService.changed(c);
                    done.accept(missing == 0 ? "已恢复"
                            : "已恢复，有 " + missing + " 首歌这台手机里没有，放进来后会自动归位");
                } catch (JSONException e) {
                    done.accept("备份文件已损坏");
                }
            });
        });
    }

    private static void remember(Context c, Uri uri) {
        p(c).edit().putString("uri", uri.toString()).putLong("at", 0).putBoolean("failed", false)
                .putString("last", "").apply();
    }

    static void disconnect(Context c) {
        Uri u = target(c);
        if (u != null) {
            try {
                c.getContentResolver().releasePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // 权限早已失效
            }
        }
        p(c).edit().remove("uri").remove("at").remove("failed").remove("last").apply();
    }

    static void auto(Context c) { write(c, false, ok -> { }); }

    static void now(Context c, Consumer<Boolean> done) { write(c, true, done); }

    private static void write(Context any, boolean always, Consumer<Boolean> done) {
        Context c = any.getApplicationContext();
        Uri uri = target(c);
        if (uri == null) return;
        io.execute(() -> {
            List<Song> all = Library.load(c);
            main.post(() -> {
                String text;
                try {
                    // 读不到曲库时不写，免得用空内容盖掉好的备份
                    if (all.isEmpty()) {
                        done.accept(false);
                        return;
                    }
                    text = export(c, all).toString();
                } catch (JSONException e) {
                    done.accept(false);
                    return;
                }
                if (!always && text.equals(p(c).getString("last", ""))) return;
                io.execute(() -> {
                    boolean ok = save(c, uri, text);
                    main.post(() -> {
                        if (uri.equals(target(c))) {
                            SharedPreferences.Editor e = p(c).edit().putBoolean("failed", !ok);
                            if (ok) e.putLong("at", System.currentTimeMillis()).putString("last", text);
                            e.apply();
                        }
                        done.accept(ok);
                    });
                });
            });
        });
    }

    private static boolean save(Context c, Uri uri, String text) {
        try (OutputStream out = c.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) return false;
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    // ---------- 内容 ----------

    static JSONObject export(Context c, List<Song> all) throws JSONException {
        Map<Long, Song> byId = new HashMap<>();
        for (Song s : all) byId.put(s.id, s);
        JSONObject waiting = waiting(c);

        JSONArray favs = new JSONArray();
        Set<String> fav = Store.favs(c);
        for (Song s : all) if (fav.contains(String.valueOf(s.id))) favs.put(song(s));
        append(favs, waiting.optJSONArray("favs"));

        JSONArray folders = new JSONArray();
        for (Folder f : Folder.list(c)) {
            JSONArray songs = new JSONArray();
            for (Long id : f.songs) if (byId.containsKey(id)) songs.put(song(byId.get(id)));
            JSONObject w = folderNamed(waiting.optJSONArray("folders"), f.name);
            if (f.path == null && w != null) append(songs, w.optJSONArray("songs"));
            JSONObject o = new JSONObject().put("name", f.name).put("songs", songs)
                    .put("order", order(c, f.id, byId));
            if (f.path != null) o.put("path", f.path);
            folders.put(o);
        }

        JSONArray bands = new JSONArray();
        for (int db : Sound.bands(c)) bands.put((long) db);
        JSONObject sound = new JSONObject().put("on", Sound.on(c)).put("bands", bands);
        for (String k : new String[]{Sound.BASS, Sound.SURROUND, Sound.LOUD}) sound.put(k, Sound.level(c, k));

        return new JSONObject().put("qingting", 1).put("favs", favs).put("folders", folders)
                .put("orderAll", order(c, Order.ALL, byId)).put("orderFav", order(c, Order.FAV, byId))
                .put("sound", sound);
    }

    /** 合并进本机，返回这台手机里找不到的歌曲数。找不到的先记着，以后出现时再归位。 */
    static int merge(Context c, JSONObject in, List<Song> all, boolean everything) throws JSONException {
        Map<String, List<Song>> index = new HashMap<>();
        for (Song s : all) index.computeIfAbsent(s.title + "\n" + s.artist, k -> new ArrayList<>()).add(s);

        JSONArray lostFavs = new JSONArray();
        Set<String> favs = Store.favs(c);
        for (Song s : resolve(in.optJSONArray("favs"), index, lostFavs)) favs.add(String.valueOf(s.id));
        Store.setFavs(c, favs);

        JSONArray lostFolders = new JSONArray();
        JSONArray folders = in.optJSONArray("folders");
        int missing = lostFavs.length();
        for (int i = 0; folders != null && i < folders.length(); i++) {
            JSONObject o = folders.getJSONObject(i);
            String name = o.getString("name"), path = o.has("path") ? o.getString("path") : null;
            JSONArray lost = new JSONArray();
            List<Song> found = resolve(o.optJSONArray("songs"), index, lost);
            Folder f = null;
            for (Folder x : Folder.list(c)) {
                if (path == null ? x.path == null && x.name.equals(name) : path.equals(x.path)) f = x;
            }
            if (f == null && (everything || !found.isEmpty())) f = Folder.add(c, name, path);
            if (f != null && path == null) for (Song s : found) f.songs.add(s.id);
            if (f != null && everything) order(c, f.id, o.optJSONObject("order"), index);
            if (lost.length() > 0) {
                lostFolders.put(new JSONObject().put("name", name).put("songs", lost));
                missing += lost.length();
            }
        }
        Folder.save(c);

        if (everything) {
            order(c, Order.ALL, in.optJSONObject("orderAll"), index);
            order(c, Order.FAV, in.optJSONObject("orderFav"), index);
            JSONObject sound = in.optJSONObject("sound");
            if (sound != null) {
                JSONArray b = sound.getJSONArray("bands");
                int[] db = Sound.bands(c);
                for (int i = 0; i < db.length && i < b.length(); i++) {
                    db[i] = Math.max(-Sound.MAX_DB, Math.min(Sound.MAX_DB, b.getInt(i)));
                }
                Sound.setBands(c, db);
                for (String k : new String[]{Sound.BASS, Sound.SURROUND, Sound.LOUD}) {
                    Sound.setLevel(c, k, Math.max(0, Math.min(100, sound.optInt(k))));
                }
                Sound.setOn(c, sound.optBoolean("on"));
            }
        }
        p(c).edit().putString("waiting", missing == 0 ? "" : new JSONObject()
                .put("favs", lostFavs).put("folders", lostFolders).toString()).apply();
        return missing;
    }

    /** 曲库更新后，看看之前缺的歌是不是有了。 */
    static void settle(Context c, List<Song> all) {
        JSONObject w = waiting(c);
        if (w.length() == 0) return;
        try {
            merge(c, w, all, false);
        } catch (JSONException e) {
            p(c).edit().remove("waiting").apply();
        }
    }

    private static JSONObject waiting(Context c) {
        try {
            String s = p(c).getString("waiting", "");
            return s.isEmpty() ? new JSONObject() : new JSONObject(s);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static JSONObject song(Song s) throws JSONException {
        return new JSONObject().put("t", s.title).put("a", s.artist).put("d", s.duration);
    }

    private static List<Song> resolve(JSONArray in, Map<String, List<Song>> index, JSONArray lost)
            throws JSONException {
        List<Song> out = new ArrayList<>();
        for (int i = 0; in != null && i < in.length(); i++) {
            JSONObject o = in.getJSONObject(i);
            List<Song> same = index.get(o.getString("t") + "\n" + o.getString("a"));
            if (same == null) {
                if (lost != null) lost.put(o);
                continue;
            }
            Song best = same.get(0);   // 同名同歌手时取时长最接近的
            long d = o.optLong("d");
            for (Song s : same) if (Math.abs(s.duration - d) < Math.abs(best.duration - d)) best = s;
            out.add(best);
        }
        return out;
    }

    private static JSONObject order(Context c, String key, Map<Long, Song> byId) throws JSONException {
        JSONArray songs = new JSONArray();
        for (Long id : Order.custom(c, key)) if (byId.containsKey(id)) songs.put(song(byId.get(id)));
        return new JSONObject().put("mode", Order.mode(c, key)).put("songs", songs);
    }

    private static void order(Context c, String key, JSONObject o, Map<String, List<Song>> index)
            throws JSONException {
        if (o == null) return;
        List<Song> songs = resolve(o.optJSONArray("songs"), index, null);
        if (!songs.isEmpty()) Order.setCustom(c, key, songs);
        int mode = o.optInt("mode");
        if (mode >= Order.TITLE && mode < Order.CUSTOM || !songs.isEmpty()) Order.setMode(c, key, mode);
    }

    private static JSONObject folderNamed(JSONArray a, String name) {
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && name.equals(o.optString("name"))) return o;
        }
        return null;
    }

    private static void append(JSONArray to, JSONArray from) throws JSONException {
        for (int i = 0; from != null && i < from.length(); i++) to.put(from.get(i));
    }
}
