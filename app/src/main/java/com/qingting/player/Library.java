package com.qingting.player;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Size;

import java.io.InputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 从系统媒体库读取本地音乐和封面。 */
final class Library {
    private Library() {}

    static List<Song> load(Context c) {
        List<Song> out = new ArrayList<>();
        String[] cols = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_ADDED
        };
        try (Cursor q = c.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                MediaStore.Audio.Media.IS_MUSIC + " != 0", null, null)) {
            while (q != null && q.moveToNext()) {
                String title = q.getString(2);
                String artist = q.getString(3);
                if (title == null || title.isEmpty()) title = "未命名";
                if (artist == null || artist.isEmpty() || artist.equals("<unknown>")) artist = "未知歌手";
                String file = q.getString(5);
                int slash = file == null ? -1 : file.lastIndexOf('/');
                String dir = slash > 0 ? file.substring(0, slash) : "";
                out.add(new Song(q.getLong(0), q.getLong(1), title, artist, q.getLong(4),
                        dir, q.getLong(6)));
            }
        } catch (RuntimeException e) {
            // 没有权限或存储不可用时，当作没有歌曲处理
            return new ArrayList<>();
        }
        Collator zh = Collator.getInstance(Locale.CHINA);
        out.sort((a, b) -> zh.compare(a.title, b.title));
        return out;
    }

    /** 读取封面，没有则返回 null。请在后台线程调用。 */
    static Bitmap art(Context c, Song s, int px) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                return c.getContentResolver().loadThumbnail(s.uri(), new Size(px, px), null);
            }
            Uri u = ContentUris.withAppendedId(
                    Uri.parse("content://media/external/audio/albumart"), s.albumId);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(u)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int sample = 1;
            while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= px) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            try (InputStream in = c.getContentResolver().openInputStream(u)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        } catch (Exception e) {
            return null;
        }
    }
}
