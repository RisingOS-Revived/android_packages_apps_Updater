/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import com.rising.updater.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Every maintainer writes the changelog in their own way, so one line of the file is one line on
 * screen. Only common markdown gets a shape: # title, - item, **bold** and `code`.
 */
final class ChangelogFormatter {

    private static final Pattern TITLE = Pattern.compile("^\\s*#{1,6}\\s+(.+)");
    private static final Pattern ITEM = Pattern.compile("^(\\s*)[-*+\u2022]\\s+(.+)");
    private static final Pattern INLINE = Pattern.compile("\\*\\*(\\S.*?)\\*\\*|`([^`]+)`");

    private ChangelogFormatter() {
    }

    /** Drops the blank lines around the text and nothing else. */
    static String clean(String text) {
        return text.replace("\r", "").replace("\uFEFF", "")
                .replaceAll("^(?:[ \\t]*\\n)+", "").replaceAll("\\s+$", "");
    }

    static CharSequence format(Context context, String text, int maxLines) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        float density = context.getResources().getDisplayMetrics().density;
        String[] lines = text.split("\n", -1);
        int count = Math.min(lines.length, maxLines);
        for (int i = 0; i < count; i++) {
            int start = out.length();
            Matcher title = TITLE.matcher(lines[i]);
            Matcher item = ITEM.matcher(lines[i]);
            if (title.find()) {
                appendInline(context, out, title.group(1));
                span(out, new StyleSpan(Typeface.BOLD), start);
                span(out, new ForegroundColorSpan(context.getColor(R.color.ui_text)), start);
            } else if (item.find()) {
                appendInline(context, out, item.group(2));
                int indent = Math.min(24, item.group(1).length() * 4);
                span(out, new DotSpan(Math.round(indent * density), density), start);
            } else {
                appendInline(context, out, lines[i]);
            }
            if (i < count - 1) {
                out.append('\n');
                if (lines[i].trim().isEmpty()) {
                    // Blank lines take half the height
                    span(out, new HalfLineSpan(), start);
                }
            }
        }
        return out;
    }

    private static void appendInline(Context context, SpannableStringBuilder out, String line) {
        Matcher matcher = INLINE.matcher(line);
        int last = 0;
        while (matcher.find()) {
            out.append(line, last, matcher.start());
            int start = out.length();
            if (matcher.group(1) != null) {
                out.append(matcher.group(1));
                span(out, new StyleSpan(Typeface.BOLD), start);
                span(out, new ForegroundColorSpan(context.getColor(R.color.ui_text)), start);
            } else {
                out.append(matcher.group(2));
                span(out, new TypefaceSpan("monospace"), start);
                span(out, new AbsoluteSizeSpan(context.getResources()
                        .getDimensionPixelSize(R.dimen.ui_text_footer)), start);
                span(out, new BackgroundColorSpan(context.getColor(R.color.ui_background)), start);
            }
            last = matcher.end();
        }
        out.append(line, last, line.length());
    }

    private static void span(SpannableStringBuilder out, Object what, int start) {
        out.setSpan(what, start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static final class HalfLineSpan implements android.text.style.LineHeightSpan {
        @Override
        public void chooseHeight(CharSequence text, int start, int end, int spanstartv,
                int lineHeight, Paint.FontMetricsInt fm) {
            fm.ascent /= 2;
            fm.top = fm.ascent;
            fm.descent /= 2;
            fm.bottom = fm.descent;
        }
    }

    private static final class DotSpan implements LeadingMarginSpan {
        private final int mIndent;
        private final float mDensity;

        DotSpan(int indent, float density) {
            mIndent = indent;
            mDensity = density;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return mIndent + Math.round(14 * mDensity);
        }

        @Override
        public void drawLeadingMargin(Canvas canvas, Paint paint, int x, int dir, int top,
                int baseline, int bottom, CharSequence text, int start, int end, boolean first,
                Layout layout) {
            if (!first) {
                return;
            }
            Paint.Style style = paint.getStyle();
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x + dir * (mIndent + 4 * mDensity),
                    baseline + paint.ascent() * 0.35f, 2 * mDensity, paint);
            paint.setStyle(style);
        }
    }
}
