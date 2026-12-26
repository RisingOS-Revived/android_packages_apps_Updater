/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.BatteryManager;
import android.text.method.LinkMovementMethod;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;

import com.rising.updater.R;
import com.rising.updater.UpdatesListActivity;
import com.rising.updater.controller.UpdaterController;
import com.rising.updater.controller.UpdaterService;
import com.rising.updater.misc.Constants;
import com.rising.updater.misc.StringGenerator;
import com.rising.updater.misc.Utils;
import com.rising.updater.model.UpdateInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.stream.Stream;

/** The checks and dialogs of UpdatesListAdapter, for the new screen. Keep both in step. */
final class UpdateDialogs {

    private static final String TAG = "UpdateDialogs";

    private static final int BATTERY_PLUGGED_ANY = BatteryManager.BATTERY_PLUGGED_AC
            | BatteryManager.BATTERY_PLUGGED_USB
            | BatteryManager.BATTERY_PLUGGED_WIRELESS;

    private final UpdatesListActivity mActivity;
    private final UpdaterController mController;

    UpdateDialogs(UpdatesListActivity activity, UpdaterController controller) {
        mActivity = activity;
        mController = controller;
    }

    boolean isBusy() {
        return mController.hasActiveDownloads() || mController.isVerifyingUpdate()
                || mController.isInstallingUpdate();
    }

    void startDownloadWithWarning(String downloadId) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(mActivity);
        boolean warn = preferences.getBoolean(Constants.PREF_METERED_NETWORK_WARNING, true);
        if (!(Utils.isNetworkMetered(mActivity) && warn)) {
            mController.startDownload(downloadId);
            return;
        }

        View checkboxView = LayoutInflater.from(mActivity).inflate(R.layout.checkbox_view, null);
        CheckBox checkbox = checkboxView.findViewById(R.id.checkbox);
        checkbox.setText(R.string.checkbox_metered_network_warning);

        new AlertDialog.Builder(mActivity)
                .setTitle(R.string.update_over_metered_network_title)
                .setMessage(R.string.update_over_metered_network_message)
                .setView(checkboxView)
                .setPositiveButton(R.string.action_download, (dialog, which) -> {
                    if (checkbox.isChecked()) {
                        preferences.edit()
                                .putBoolean(Constants.PREF_METERED_NETWORK_WARNING, false)
                                .apply();
                    }
                    mController.startDownload(downloadId);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void resumeDownload(UpdateInfo update) {
        if (Utils.canInstall(update) || update.getFile().length() == update.getFileSize()) {
            mController.resumeDownload(update.getDownloadId());
        } else {
            mActivity.showSnackbar(R.string.snack_update_not_installable,
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG);
        }
    }

    void showDelete(String downloadId) {
        new AlertDialog.Builder(mActivity)
                .setTitle(R.string.confirm_delete_dialog_title)
                .setMessage(R.string.confirm_delete_dialog_message)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    mController.pauseDownload(downloadId);
                    mController.deleteUpdate(downloadId);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void showInstall(UpdateInfo update) {
        if (!isBatteryLevelOk()) {
            Resources resources = mActivity.getResources();
            new AlertDialog.Builder(mActivity)
                    .setTitle(R.string.dialog_battery_low_title)
                    .setMessage(resources.getString(R.string.dialog_battery_low_message_pct,
                            resources.getInteger(R.integer.battery_ok_percentage_discharging),
                            resources.getInteger(R.integer.battery_ok_percentage_charging)))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        if (isScratchMounted()) {
            new AlertDialog.Builder(mActivity)
                    .setTitle(R.string.dialog_scratch_mounted_title)
                    .setMessage(R.string.dialog_scratch_mounted_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        int message;
        try {
            message = Utils.isABUpdate(update.getFile())
                    ? R.string.apply_update_dialog_message_ab
                    : R.string.apply_update_dialog_message;
        } catch (IOException e) {
            Log.e(TAG, "Could not determine the type of the update");
            return;
        }

        String buildDate = StringGenerator.getDateLocalizedUTC(mActivity,
                DateFormat.MEDIUM, update.getTimestamp());
        String buildInfo = mActivity.getString(R.string.list_build_version_date,
                update.getVersion(), buildDate);
        new AlertDialog.Builder(mActivity)
                .setTitle(R.string.apply_update_dialog_title)
                .setMessage(mActivity.getString(message, buildInfo,
                        mActivity.getString(android.R.string.ok)))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    Utils.triggerUpdate(mActivity, update.getDownloadId());
                    maybeShowInfo();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void showCancelInstallation() {
        new AlertDialog.Builder(mActivity)
                .setMessage(R.string.cancel_installation_dialog_message)
                .setPositiveButton(android.R.string.ok, (dialog, which) ->
                        sendToService(UpdaterService.ACTION_INSTALL_STOP))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void sendToService(String action) {
        Intent intent = new Intent(mActivity, UpdaterService.class);
        intent.setAction(action);
        mActivity.startService(intent);
    }

    void showBlocked() {
        AlertDialog dialog = new AlertDialog.Builder(mActivity)
                .setTitle(R.string.blocked_update_dialog_title)
                .setPositiveButton(android.R.string.ok, null)
                .setMessage(R.string.blocked_update_dialog_message_custom)
                .show();
        TextView textView = dialog.findViewById(android.R.id.message);
        if (textView != null) {
            textView.setMovementMethod(LinkMovementMethod.getInstance());
        }
    }

    private void maybeShowInfo() {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(mActivity);
        if (preferences.getBoolean(Constants.HAS_SEEN_INFO_DIALOG, false)) {
            return;
        }
        new AlertDialog.Builder(mActivity)
                .setTitle(R.string.info_dialog_title)
                .setMessage(R.string.info_dialog_message)
                .setPositiveButton(R.string.info_dialog_ok, (dialog, which) -> preferences.edit()
                        .putBoolean(Constants.HAS_SEEN_INFO_DIALOG, true)
                        .apply())
                .show();
    }

    private boolean isBatteryLevelOk() {
        Intent intent = mActivity.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null || !intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)) {
            return true;
        }
        int percent = Math.round(100.f * intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) /
                intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int required = (plugged & BATTERY_PLUGGED_ANY) != 0 ?
                mActivity.getResources().getInteger(R.integer.battery_ok_percentage_charging) :
                mActivity.getResources().getInteger(R.integer.battery_ok_percentage_discharging);
        return percent >= required;
    }

    private static boolean isScratchMounted() {
        try (Stream<String> lines = Files.lines(Path.of("/proc/mounts"))) {
            return lines.anyMatch(x -> x.split(" ")[1].equals("/mnt/scratch"));
        } catch (IOException e) {
            return false;
        }
    }
}
