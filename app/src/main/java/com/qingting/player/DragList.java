package com.qingting.player;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.ListView;

/** 按住每行右侧的把手即可上下拖动；拖到边缘会自动滚动。 */
public class DragList extends ListView {
    interface Mover {
        void move(int from, int to);
        /** 正在拖动的行，-1 表示没有。 */
        void dragging(int position);
    }

    private final float dp = getResources().getDisplayMetrics().density;
    private Mover mover;
    private int dragged = -1;
    private float y;

    public DragList(Context c, AttributeSet a) {
        super(c, a);
    }

    void setMover(Mover m) { mover = m; }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && mover != null
                && e.getX() >= getWidth() - 64 * dp) {
            int at = pointToPosition(getWidth() / 2, (int) e.getY());
            if (at >= 0) {
                dragged = at;
                y = e.getY();
                mover.dragging(at);
                postOnAnimation(autoScroll);
                return true;
            }
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (dragged < 0) return super.onTouchEvent(e);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            y = e.getY();
            follow();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragged = -1;
            removeCallbacks(autoScroll);
            mover.dragging(-1);
        }
        return true;
    }

    private void follow() {
        int inside = (int) Math.max(0, Math.min(getHeight() - 1, y));
        int to = pointToPosition(getWidth() / 2, inside);
        if (to >= 0 && to != dragged) {
            int from = dragged;
            dragged = to;
            mover.move(from, to);
        }
    }

    private final Runnable autoScroll = new Runnable() {
        @Override public void run() {
            if (dragged < 0) return;
            float edge = 72 * dp;
            float over = y < edge ? y - edge : y > getHeight() - edge ? y - (getHeight() - edge) : 0;
            if (over != 0) {
                float speed = Math.max(-1, Math.min(1, over / edge)) * 14 * dp;
                scrollListBy(Math.round(speed));
                follow();
            }
            postOnAnimation(this);
        }
    };
}
