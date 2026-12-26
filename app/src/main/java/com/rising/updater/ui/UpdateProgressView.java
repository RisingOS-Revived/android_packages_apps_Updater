/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

import com.rising.updater.R;

/** Progress bar of the banner: a still wave, a flat line, a thick bar or a wave going back and forth. */
public class UpdateProgressView extends View {

    public enum Style { WAVE, FLAT, THICK, SEARCHING }

    private static final long SEARCH_CYCLE_MS = 1300;
    private static final float SEARCH_LENGTH = 0.3f;

    private final Paint mLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final float mDensity;
    private final float mStroke;
    private final float mWaveLength;
    private final float mAmplitude;
    private final int mTrackColor;

    private Style mStyle = Style.WAVE;
    private int mColor;
    private float mProgress;
    private float mSearchOffset = (1 - SEARCH_LENGTH) / 2;
    private ValueAnimator mAnimator;

    public UpdateProgressView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mDensity = getResources().getDisplayMetrics().density;
        mStroke = getResources().getDimension(R.dimen.ui_wave_stroke);
        mWaveLength = getResources().getDimension(R.dimen.ui_wave_length);
        mAmplitude = getResources().getDimension(R.dimen.ui_wave_amplitude);
        mTrackColor = context.getColor(R.color.ui_track);
        mColor = context.getColor(R.color.ui_progress_download);
        mLinePaint.setStyle(Paint.Style.STROKE);
        mLinePaint.setStrokeWidth(mStroke);
        mLinePaint.setStrokeCap(Paint.Cap.ROUND);
        mLinePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void set(Style style, int color, int percent) {
        mStyle = style;
        mColor = color;
        mProgress = Math.max(0, Math.min(100, percent)) / 100f;
        updateAnimator();
        invalidate();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        updateAnimator();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopAnimator();
    }

    private void updateAnimator() {
        // With system animations off, the wave rests in the middle
        if (mStyle != Style.SEARCHING || !isShown() || !ValueAnimator.areAnimatorsEnabled()) {
            stopAnimator();
            return;
        }
        if (mAnimator != null) {
            return;
        }
        mAnimator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator.setDuration(SEARCH_CYCLE_MS);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.addUpdateListener(animation -> {
            double cycle = (float) animation.getAnimatedValue() * 2 * Math.PI;
            mSearchOffset = (float) (0.5 - 0.5 * Math.cos(cycle)) * (1 - SEARCH_LENGTH);
            invalidate();
        });
        mAnimator.start();
    }

    private void stopAnimator() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
        mSearchOffset = (1 - SEARCH_LENGTH) / 2;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
            canvas.scale(-1, 1, getWidth() / 2f, 0);
        }
        if (mStyle == Style.THICK) {
            drawBar(canvas);
        } else if (mStyle == Style.SEARCHING) {
            drawLine(canvas, mSearchOffset, mSearchOffset + SEARCH_LENGTH, mAmplitude);
        } else {
            drawLine(canvas, 0, mProgress, mStyle == Style.WAVE ? mAmplitude : 0);
        }
    }

    private void drawBar(Canvas canvas) {
        float gap = 4 * mDensity;
        float height = getHeight();
        float split = (getWidth() - gap) * mProgress;
        float outer = height / 2;
        float inner = 3 * mDensity;
        if (mProgress <= 0) {
            drawSegment(canvas, 0, getWidth(), outer, outer, mTrackColor);
        } else if (mProgress >= 1) {
            drawSegment(canvas, 0, getWidth(), outer, outer, mColor);
        } else {
            drawSegment(canvas, 0, split, outer, inner, mColor);
            drawSegment(canvas, split + gap, getWidth(), inner, outer, mTrackColor);
        }
    }

    private void drawSegment(Canvas canvas, float left, float right, float startRadius,
            float endRadius, int color) {
        mPath.rewind();
        mPath.addRoundRect(left, 0, right, getHeight(), new float[] {
                startRadius, startRadius, endRadius, endRadius,
                endRadius, endRadius, startRadius, startRadius}, Path.Direction.CW);
        mFillPaint.setColor(color);
        canvas.drawPath(mPath, mFillPaint);
    }

    private void drawLine(Canvas canvas, float from, float to, float amplitude) {
        float edge = 3 * mDensity;
        float gap = 9 * mDensity;
        float middle = getHeight() / 2f;
        float length = getWidth() - 2 * edge;
        float start = edge + length * from;
        float end = Math.max(edge + length * to, start + 0.01f);

        mLinePaint.setColor(mTrackColor);
        if (start - gap > edge) {
            canvas.drawLine(edge, middle, start - gap, middle, mLinePaint);
        }
        if (end + gap < edge + length) {
            canvas.drawLine(end + gap, middle, edge + length, middle, mLinePaint);
        }

        mPath.rewind();
        mPath.moveTo(start, waveY(start - edge, middle, amplitude));
        for (float x = start + mDensity; x < end; x += mDensity) {
            mPath.lineTo(x, waveY(x - edge, middle, amplitude));
        }
        mPath.lineTo(end, waveY(end - edge, middle, amplitude));
        mLinePaint.setColor(mColor);
        canvas.drawPath(mPath, mLinePaint);

        mFillPaint.setColor(mColor);
        canvas.drawCircle(edge + length, middle, 1.5f * mDensity, mFillPaint);
    }

    private float waveY(float x, float middle, float amplitude) {
        return middle + amplitude * (float) Math.sin(2 * Math.PI * x / mWaveLength);
    }
}
