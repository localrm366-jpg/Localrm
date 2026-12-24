package com.qingting.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;

/** 波形和两个可拖动的边界。位置都用毫秒表示。 */
public class WaveView extends View {
    interface OnChange { void changed(boolean startMoved, boolean finished); }

    static final int MIN_MS = 1000;
    final float[] peaks = new float[400];
    long total = 1, start, end, cursor = -1;
    OnChange listener;

    private final float dp = getResources().getDisplayMetrics().density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int grabbed;   // 0 无，1 开始，2 结束

    public WaveView(Context c, AttributeSet a) {
        super(c, a);
    }

    /** 边缘拖动时不要触发系统的返回手势；系统每侧最多让出 200dp，所以只圈住圆点一端。 */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (Build.VERSION.SDK_INT < 29) return;
        int w = getWidth(), h = getHeight(), side = (int) (60 * dp), tall = (int) Math.min(h, 195 * dp);
        setSystemGestureExclusionRects(Arrays.asList(
                new Rect(0, h - tall, side, h), new Rect(w - side, 0, w, tall)));
    }

    private float left() { return 36 * dp; }

    private float width() { return getWidth() - 72 * dp; }

    private float x(long ms) { return left() + width() * ms / total; }

    void setStart(long ms) { start = Math.max(0, Math.min(end - MIN_MS, ms)); invalidate(); }

    void setEnd(long ms) { end = Math.min(total, Math.max(start + MIN_MS, ms)); invalidate(); }

    @Override
    protected void onDraw(Canvas g) {
        int accent = getContext().getColor(R.color.accent), muted = getContext().getColor(R.color.muted);
        float a = x(start), b = x(end), h = getHeight(), mid = h / 2, room = mid - 14 * dp;
        paint.setColor(getContext().getColor(R.color.surface));
        g.drawRect(a, 0, b, h, paint);
        paint.setStrokeCap(Paint.Cap.ROUND);
        float gap = 4 * dp;
        int bars = Math.max(1, (int) (width() / gap));
        paint.setStrokeWidth(2.2f * dp);
        for (int i = 0; i < bars; i++) {
            float peak = 0;
            for (int k = i * peaks.length / bars; k <= Math.min(peaks.length - 1, (i + 1) * peaks.length / bars); k++) {
                peak = Math.max(peak, peaks[k]);
            }
            float px = left() + (i + .5f) * gap, y = Math.max(dp, peak * room);
            boolean in = px >= a && px <= b;
            paint.setColor(in ? accent : muted);
            paint.setAlpha(in ? 255 : 90);
            g.drawLine(px, mid - y, px, mid + y, paint);
        }
        paint.setColor(accent);
        paint.setStrokeWidth(2.5f * dp);
        for (float px : new float[]{a, b}) {
            g.drawLine(px, 0, px, h, paint);
            g.drawCircle(px, px == a ? h - 11 * dp : 11 * dp, 10 * dp, paint);
        }
        if (cursor >= 0) {
            paint.setColor(getContext().getColor(R.color.heart));
            g.drawLine(x(cursor), 0, x(cursor), h, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        long at = Math.round((double) (e.getX() - left()) / width() * total);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            // 抓离手指近的那一个；重叠时看手指在哪一侧
            float da = Math.abs(e.getX() - x(start)), db = Math.abs(e.getX() - x(end));
            grabbed = da < db || (da == db && e.getX() < x(start)) ? 1 : 2;
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        boolean up = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (grabbed == 1) setStart(at);
        else if (grabbed == 2) setEnd(at);
        if (listener != null) listener.changed(grabbed == 1, up);
        if (up) grabbed = 0;
        return true;
    }
}
