/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.rising.updater.R;

/**
 * A big text followed by a small one on the same baseline, always in one line. When they do not fit,
 * the small one shrinks first and only then the big one. Nothing is cut.
 */
public class NumberView extends View {

    private static final float MIN_SMALL_SCALE = 0.65f;

    private final TextPaint mBigPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mSmallPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float mBigSize;
    private final float mSmallSize;

    private String mBig = "";
    private String mSmall = "";
    private float mGap;

    public NumberView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mBigSize = getResources().getDimension(R.dimen.ui_text_number);
        mSmallSize = getResources().getDimension(R.dimen.ui_text_label);

        String family = null;
        try (TypedArray a = context.obtainStyledAttributes(attrs,
                new int[] {android.R.attr.fontFamily})) {
            family = a.getString(0);
        }
        Typeface typeface = Typeface.create(family, Typeface.NORMAL);
        mBigPaint.setTypeface(typeface);
        mBigPaint.setLetterSpacing(-0.04f);
        mBigPaint.setColor(context.getColor(R.color.ui_text));
        mSmallPaint.setTypeface(typeface);
        mSmallPaint.setColor(context.getColor(R.color.ui_text_secondary));
    }

    public void setText(String big, String small, int gapDp) {
        float gap = gapDp * getResources().getDisplayMetrics().density;
        if (big.equals(mBig) && small.equals(mSmall) && gap == mGap) {
            return;
        }
        mBig = big;
        mSmall = small;
        mGap = gap;
        setContentDescription(gapDp > 2 ? (big + " " + small).trim() : big + small);
        fitText(getWidth());
        invalidate();
    }

    private float textWidth() {
        return mBigPaint.measureText(mBig)
                + (mSmall.isEmpty() ? 0 : mGap + mSmallPaint.measureText(mSmall));
    }

    private void fitText(int width) {
        mBigPaint.setTextSize(mBigSize);
        mSmallPaint.setTextSize(mSmallSize);
        if (width <= 0 || textWidth() <= width) {
            return;
        }
        float small = mSmallPaint.measureText(mSmall);
        if (small > 0) {
            float left = width - (textWidth() - small);
            mSmallPaint.setTextSize(
                    mSmallSize * Math.max(MIN_SMALL_SCALE, Math.min(1f, left / small)));
        }
        float total = textWidth();
        if (total > width) {
            // 0.98: glyph widths do not scale exactly with the text size
            float scale = 0.98f * (width - mGap) / (total - mGap);
            mBigPaint.setTextSize(mBigPaint.getTextSize() * scale);
            mSmallPaint.setTextSize(mSmallPaint.getTextSize() * scale);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Based on the full size, so shrinking the text never changes the height
        int height = Math.round(mBigSize * 40f / 37f);
        setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fitText(w);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        // Same baseline for every size
        float baseline = getHeight() / 2f + mBigSize * 0.35f;
        float bigWidth = mBigPaint.measureText(mBig);
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
            float x = getWidth() - bigWidth;
            canvas.drawText(mBig, x, baseline, mBigPaint);
            canvas.drawText(mSmall, x - mGap - mSmallPaint.measureText(mSmall), baseline,
                    mSmallPaint);
        } else {
            canvas.drawText(mBig, 0, baseline, mBigPaint);
            canvas.drawText(mSmall, bigWidth + mGap, baseline, mSmallPaint);
        }
    }
}
