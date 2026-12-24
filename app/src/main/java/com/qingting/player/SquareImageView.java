package com.qingting.player;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** 在可用空间里取最大的正方形，小屏手机也不会变形。 */
public class SquareImageView extends ImageView {
    public SquareImageView(Context c, AttributeSet a) {
        super(c, a);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int side = Math.min(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        setMeasuredDimension(side, side);
    }
}
