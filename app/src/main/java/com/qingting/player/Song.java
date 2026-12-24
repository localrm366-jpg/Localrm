package com.qingting.player;

import android.content.ContentUris;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.Locale;

/** 手机里的一首歌。 */
final class Song {
    final long id;
    final long albumId;
    final String title;
    final String artist;
    final long duration;
    final long added;   // 加入手机的时间（秒）
    final String dir;   // 所在文件夹的完整路径

    Song(long id, long albumId, String title, String artist, long duration, String dir, long added) {
        this.id = id;
        this.albumId = albumId;
        this.title = title;
        this.artist = artist;
        this.duration = duration;
        this.dir = dir;
        this.added = added;
    }

    /** query 须为小写；空字符串匹配全部。 */
    boolean matches(String query) {
        return query.isEmpty() || title.toLowerCase(Locale.ROOT).contains(query)
                || artist.toLowerCase(Locale.ROOT).contains(query);
    }

    Uri uri() {
        return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Song && ((Song) o).id == id;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(id);
    }
}
