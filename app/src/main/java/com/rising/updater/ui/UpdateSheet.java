/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import com.rising.updater.R;

/** Bottom sheet with a title, a list that scrolls and up to two fixed buttons. */
final class UpdateSheet {

    final BottomSheetDialog dialog;

    private final LinearLayout mBody;
    private final View mRoot;

    UpdateSheet(Context context, CharSequence title) {
        dialog = new BottomSheetDialog(context, R.style.UiSheetTheme);
        mRoot = LayoutInflater.from(dialog.getContext()).inflate(R.layout.ui_sheet, null);
        mBody = mRoot.findViewById(R.id.ui_sheet_body);
        ((TextView) mRoot.findViewById(R.id.ui_sheet_title)).setText(title);
        dialog.setTitle(title);
        dialog.setContentView(mRoot);
        BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        behavior.setMaxHeight(
                Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.88f));
    }

    /** One line of the sheet. */
    static final class Row {
        final View view;
        private final TextView mDetail;
        private final SwitchCompat mSwitch;

        private Row(View view) {
            this.view = view;
            mDetail = view.findViewById(R.id.ui_row_detail);
            mSwitch = view.findViewById(R.id.ui_row_switch);
        }

        void setDetail(CharSequence detail) {
            mDetail.setText(detail);
            mDetail.setVisibility(View.VISIBLE);
        }

        boolean isChecked() {
            return mSwitch.isChecked();
        }

        /** Turns the row into a switch. */
        Row withSwitch(boolean checked) {
            mSwitch.setChecked(checked);
            mSwitch.setVisibility(View.VISIBLE);
            view.setOnClickListener(v -> mSwitch.toggle());
            view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host,
                        AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Switch.class.getName());
                    info.setCheckable(true);
                    info.setChecked(mSwitch.isChecked());
                }
            });
            return this;
        }
    }

    Row addRow(int icon, int circle, int onCircle, CharSequence title,
            View.OnClickListener listener) {
        Context context = mBody.getContext();
        View view = LayoutInflater.from(context).inflate(R.layout.ui_sheet_row, mBody, false);
        ImageView image = view.findViewById(R.id.ui_row_icon);
        image.setImageResource(icon);
        image.setImageTintList(ColorStateList.valueOf(context.getColor(onCircle)));
        image.setBackgroundTintList(ColorStateList.valueOf(context.getColor(circle)));
        ((TextView) view.findViewById(R.id.ui_row_title)).setText(title);
        if (listener != null) {
            view.setOnClickListener(listener);
        }
        mBody.addView(view);
        return new Row(view);
    }

    void addView(View view) {
        mBody.addView(view);
    }

    void setButtons(CharSequence cancel, View.OnClickListener onCancel, CharSequence confirm,
            View.OnClickListener onConfirm) {
        mRoot.findViewById(R.id.ui_sheet_buttons).setVisibility(View.VISIBLE);
        TextView cancelView = mRoot.findViewById(R.id.ui_sheet_cancel);
        cancelView.setText(cancel);
        cancelView.setOnClickListener(onCancel);
        if (confirm != null) {
            TextView confirmView = mRoot.findViewById(R.id.ui_sheet_confirm);
            confirmView.setText(confirm);
            confirmView.setOnClickListener(onConfirm);
            confirmView.setVisibility(View.VISIBLE);
        }
    }

    void show() {
        // Rows form one group: round outside, almost square between them
        int count = mBody.getChildCount();
        int gap = mBody.getResources().getDimensionPixelSize(R.dimen.ui_gap_items);
        for (int i = 0; i < count; i++) {
            View child = mBody.getChildAt(i);
            child.setBackgroundResource(count == 1 ? R.drawable.ui_bg_card
                    : i == 0 ? R.drawable.ui_bg_item_top
                    : i == count - 1 ? R.drawable.ui_bg_item_bottom
                    : R.drawable.ui_bg_item_middle);
            if (child.hasOnClickListeners()) {
                android.util.TypedValue value = new android.util.TypedValue();
                child.getContext().getTheme().resolveAttribute(
                        android.R.attr.selectableItemBackground, value, true);
                child.setForeground(child.getContext().getDrawable(value.resourceId));
            }
            if (i > 0) {
                ((ViewGroup.MarginLayoutParams) child.getLayoutParams()).topMargin = gap;
            }
        }
        dialog.show();
    }
}
