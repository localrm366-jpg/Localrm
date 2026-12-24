package com.qingting.player;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.widget.RemoteViews;

/** 桌面组件：封面、歌名、上一首 / 播放 / 下一首 / 最爱。 */
public class Widget extends AppWidgetProvider {
    static final String FAV = "com.qingting.player.FAV";

    static PendingIntent favIntent(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Widget.class).setAction(FAV),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        if (FAV.equals(i.getAction())) {
            Store.toggleFav(c, Store.nowId(c));
            PlayerService.changed(c);
        } else {
            super.onReceive(c, i);
        }
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        update(c);
    }

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        ComponentName me = new ComponentName(c, Widget.class);
        if (m == null || m.getAppWidgetIds(me).length == 0) return;

        boolean playing = PlayerService.self != null && PlayerService.self.isPlaying();
        boolean fav = Store.isFav(c, Store.nowId(c));
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setTextViewText(R.id.w_title, Store.nowTitle(c));
        v.setTextViewText(R.id.w_artist, Store.nowArtist(c));
        v.setImageViewResource(R.id.w_play, playing ? R.drawable.ic_pause : R.drawable.ic_play);
        v.setContentDescription(R.id.w_play, playing ? "暂停" : "播放");
        v.setImageViewResource(R.id.w_fav, fav ? R.drawable.ic_heart : R.drawable.ic_heart_outline);
        v.setContentDescription(R.id.w_fav, fav ? "取消最爱" : "加入最爱");

        Bitmap cover = Store.cover(c);
        if (cover != null) v.setImageViewBitmap(R.id.w_art, rounded(cover, 256, 36));
        else v.setImageViewResource(R.id.w_art, R.drawable.art_empty);

        v.setOnClickPendingIntent(R.id.w_root, PlayerService.openApp(c));
        v.setOnClickPendingIntent(R.id.w_prev, PlayerService.pending(c, PlayerService.PREV));
        v.setOnClickPendingIntent(R.id.w_play, PlayerService.pending(c, PlayerService.TOGGLE));
        v.setOnClickPendingIntent(R.id.w_next, PlayerService.pending(c, PlayerService.NEXT));
        v.setOnClickPendingIntent(R.id.w_fav, favIntent(c));
        m.updateAppWidget(me, v);
    }

    /** 居中裁成方形并加圆角。 */
    private static Bitmap rounded(Bitmap src, int px, float radius) {
        int side = Math.min(src.getWidth(), src.getHeight());
        Bitmap square = Bitmap.createBitmap(src, (src.getWidth() - side) / 2,
                (src.getHeight() - side) / 2, side, side);
        Bitmap small = Bitmap.createScaledBitmap(square, px, px, true);
        Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        new Canvas(out).drawRoundRect(0, 0, px, px, radius, radius, p);
        return out;
    }
}
