/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemProperties;
import android.text.Layout;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;
import androidx.preference.PreferenceManager;

import com.rising.updater.R;
import com.rising.updater.UpdatesCheckReceiver;
import com.rising.updater.UpdatesListActivity;
import com.rising.updater.controller.UpdaterController;
import com.rising.updater.controller.UpdaterService;
import com.rising.updater.misc.BuildInfoUtils;
import com.rising.updater.misc.Constants;
import com.rising.updater.misc.StringGenerator;
import com.rising.updater.misc.Utils;
import com.rising.updater.model.Update;
import com.rising.updater.model.UpdateInfo;
import com.rising.updater.model.UpdateStatus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The System update screen. It only reads the state of UpdaterController, draws it and calls the
 * same actions as before.
 */
public final class UpdateScreen {

    /** What stays in the activity. */
    public interface Callbacks {
        void onCheckForUpdates();

        void onInstallFromFile();
    }

    private enum State {
        INSTALLED, INSTALL_PAUSED, INSTALLING, VERIFYING, DOWNLOADING, DOWNLOAD_PAUSED, FAILED,
        READY, BLOCKED, AVAILABLE, CHECKING, UP_TO_DATE
    }

    private static final String TAG = "UpdateScreen";
    private static final String PROP_CODE = "ro.rising.code";
    private static final int CHANGELOG_PREVIEW_LINES = 40;
    private static final long BAR_COLOR_MS = 200;
    private static final long STATE_FADE_MS = 260;

    private final UpdatesListActivity mActivity;
    private final UpdaterController mController;
    private final UpdateDialogs mDialogs;
    private final Callbacks mCallbacks;

    private final View mBanner;
    private final ImageView mStateIcon;
    private final TextView mStateLabel;
    private final NumberView mNumber;
    private final TextView mMessage;
    private final View mProgressBlock;
    private final UpdateProgressView mProgress;
    private final TextView mFooterStart;
    private final TextView mFooterEnd;
    private final NumberView mAndroidNumber;
    private final NumberView mPatchNumber;
    private final View mActions;
    private final View mPrimary;
    private final ImageView mPrimaryIcon;
    private final TextView mPrimaryText;
    private final ImageButton mSecondary;

    private final Map<String, String> mSecurityPatches = new HashMap<>();

    private State mState;
    private UpdateInfo mUpdate;
    /** Package of the running build, kept after the restart. */
    private UpdateInfo mLeftover;
    private boolean mChecking;
    private ScreenExtras mExtras;
    private UpdateSheet mSheet;
    private ValueAnimator mBarAnimator;
    private boolean mBarRaised;

    public UpdateScreen(UpdatesListActivity activity, Callbacks callbacks) {
        mActivity = activity;
        mCallbacks = callbacks;
        mController = UpdaterController.getInstance(activity);
        mDialogs = new UpdateDialogs(activity, mController);

        mBanner = activity.findViewById(R.id.ui_banner_content);
        mStateIcon = activity.findViewById(R.id.ui_state_icon);
        mStateLabel = activity.findViewById(R.id.ui_state_label);
        mNumber = activity.findViewById(R.id.ui_number);
        mMessage = activity.findViewById(R.id.ui_message);
        mProgressBlock = activity.findViewById(R.id.ui_progress_block);
        mProgress = activity.findViewById(R.id.ui_progress);
        mFooterStart = activity.findViewById(R.id.ui_footer_start);
        mFooterEnd = activity.findViewById(R.id.ui_footer_end);
        mAndroidNumber = activity.findViewById(R.id.ui_android_number);
        mPatchNumber = activity.findViewById(R.id.ui_patch_number);
        mActions = activity.findViewById(R.id.ui_actions);
        mPrimary = activity.findViewById(R.id.ui_primary);
        mPrimaryIcon = activity.findViewById(R.id.ui_primary_icon);
        mPrimaryText = activity.findViewById(R.id.ui_primary_text);
        mSecondary = activity.findViewById(R.id.ui_secondary);

        // With a big font some messages need a third line: the card may grow, but never shrinks back
        mBanner.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                v.setMinimumHeight(Math.max(v.getMinimumHeight(), b - t)));
        setUpFrame();
        mAndroidNumber.setText(Build.VERSION.RELEASE, "", 0);
        renderPatch();
    }

    // ---- Frame: insets, top bar and the space behind the buttons ----

    private void setUpFrame() {
        View root = mActivity.findViewById(R.id.main_container);
        View topBar = mActivity.findViewById(R.id.ui_top_bar);
        View actionsContainer = mActivity.findViewById(R.id.ui_actions_container);
        NestedScrollView scroll = mActivity.findViewById(R.id.ui_scroll);
        ImageButton back = mActivity.findViewById(R.id.ui_back_button);
        ImageButton menu = mActivity.findViewById(R.id.ui_menu_button);

        WindowCompat.setDecorFitsSystemWindows(mActivity.getWindow(), false);
        int barHeight = mActivity.getResources().getDimensionPixelSize(R.dimen.ui_top_bar_height);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            int margin = mActivity.getResources().getDimensionPixelSize(R.dimen.ui_screen_margin);
            topBar.setPadding(bars.left, bars.top, bars.right, 0);
            scroll.setPadding(margin + bars.left, bars.top + barHeight, margin + bars.right,
                    scroll.getPaddingBottom());
            actionsContainer.setPadding(bars.left, actionsContainer.getPaddingTop(), bars.right,
                    bars.bottom);
            return insets;
        });
        actionsContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (scroll.getPaddingBottom() != b - t) {
                scroll.post(() -> scroll.setPadding(scroll.getPaddingLeft(),
                        scroll.getPaddingTop(), scroll.getPaddingRight(), b - t));
            }
        });

        int background = mActivity.getColor(R.color.ui_background);
        actionsContainer.setBackground(fade(background, 0.45f));
        mActivity.findViewById(R.id.ui_changelog_fade)
                .setBackground(fade(mActivity.getColor(R.color.ui_card), 1f));

        back.setOnClickListener(v -> mActivity.getOnBackPressedDispatcher().onBackPressed());
        menu.setOnClickListener(v -> showSettings());
        scroll.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener)
                (v, x, y, oldX, oldY) -> setBarRaised(topBar, back, menu,
                        y > 4 * mActivity.getResources().getDisplayMetrics().density));
    }

    private static GradientDrawable fade(int color, float solidFrom) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        drawable.setColors(new int[] {ColorUtils.setAlphaComponent(color, 0), color, color},
                new float[] {0f, solidFrom, 1f});
        return drawable;
    }

    private void setBarRaised(View bar, ImageButton back, ImageButton menu, boolean raised) {
        if (raised == mBarRaised) {
            return;
        }
        mBarRaised = raised;
        float from = raised ? 0f : 1f;
        if (mBarAnimator != null) {
            from = (float) mBarAnimator.getAnimatedValue();
            mBarAnimator.cancel();
        }
        int[] rest = {mActivity.getColor(R.color.ui_background),
                mActivity.getColor(R.color.ui_pill), mActivity.getColor(R.color.ui_on_pill)};
        int[] up = {mActivity.getColor(R.color.ui_bar),
                mActivity.getColor(R.color.ui_bar_pill), mActivity.getColor(R.color.ui_on_bar_pill)};
        ArgbEvaluator evaluator = new ArgbEvaluator();
        mBarAnimator = ValueAnimator.ofFloat(from, raised ? 1f : 0f);
        mBarAnimator.setDuration(BAR_COLOR_MS);
        mBarAnimator.addUpdateListener(animation -> {
            float value = (float) animation.getAnimatedValue();
            bar.setBackgroundColor((int) evaluator.evaluate(value, rest[0], up[0]));
            ColorStateList pill = ColorStateList.valueOf(
                    (int) evaluator.evaluate(value, rest[1], up[1]));
            ColorStateList icon = ColorStateList.valueOf(
                    (int) evaluator.evaluate(value, rest[2], up[2]));
            for (ImageButton button : new ImageButton[] {back, menu}) {
                button.setBackgroundTintList(pill);
                button.setImageTintList(icon);
            }
        });
        mBarAnimator.start();
    }

    // ---- Data that comes from the activity ----

    public void setChecking(boolean checking) {
        mChecking = checking;
        render();
    }

    /** The optional security_patch of each update. Without it, the installed patch stays. */
    public void readSecurityPatches(File json) {
        mSecurityPatches.clear();
        try {
            JSONArray updates = new JSONObject(new String(Files.readAllBytes(json.toPath()),
                    StandardCharsets.UTF_8)).getJSONArray("response");
            for (int i = 0; i < updates.length(); i++) {
                JSONObject update = updates.optJSONObject(i);
                if (update != null) {
                    mSecurityPatches.put(ScreenExtras.getString(update, "md5"),
                            ScreenExtras.getString(update, "security_patch"));
                }
            }
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Could not read the security patches", e);
        }
    }

    /** Loads the changelog and the maintainer. They are only refreshed on a check. */
    public void loadExtras(boolean refresh) {
        ScreenExtras.load(mActivity, refresh, extras -> {
            if (mActivity.isDestroyed()) {
                return;
            }
            mExtras = extras;
            renderChangelog();
            renderMaintainer();
        });
    }

    public void destroy() {
        if (mSheet != null) {
            mSheet.dialog.dismiss();
        }
    }

    // ---- State ----

    private State getState(UpdateInfo update) {
        String id = update.getDownloadId();
        UpdateStatus status = update.getStatus();
        int persistent = update.getPersistentStatus();
        // isInstallingUpdate() is also true when only the restart is missing
        if (mController.isWaitingForReboot(id)) {
            return State.INSTALLED;
        } else if (status == UpdateStatus.INSTALLATION_SUSPENDED) {
            return State.INSTALL_PAUSED;
        } else if (mController.isInstallingUpdate(id)) {
            return State.INSTALLING;
        } else if (mController.isVerifyingUpdate(id)) {
            return State.VERIFYING;
        } else if (mController.isDownloading(id)) {
            return State.DOWNLOADING;
        } else if (status == UpdateStatus.PAUSED_ERROR) {
            return State.FAILED;
        } else if (persistent == UpdateStatus.Persistent.INCOMPLETE) {
            return State.DOWNLOAD_PAUSED;
        } else if (!Utils.canInstall(update)) {
            return State.BLOCKED;
        } else if (status == UpdateStatus.VERIFICATION_FAILED
                || status == UpdateStatus.INSTALLATION_FAILED) {
            return State.FAILED;
        } else if (persistent == UpdateStatus.Persistent.VERIFIED) {
            return State.READY;
        }
        return State.AVAILABLE;
    }

    private static int getRank(State state, UpdateInfo update) {
        switch (state) {
            case INSTALLED:
            case INSTALL_PAUSED:
            case INSTALLING:
                return 0;
            case VERIFYING:
            case DOWNLOADING:
            case DOWNLOAD_PAUSED:
                return 1;
            default:
                if (update.getPersistentStatus() == UpdateStatus.Persistent.INCOMPLETE) {
                    return 1;
                }
                return Update.LOCAL_ID.equals(update.getDownloadId()) ? 2 : 3;
        }
    }

    private void findState() {
        mUpdate = null;
        mLeftover = null;
        mState = mChecking ? State.CHECKING : State.UP_TO_DATE;
        int bestRank = Integer.MAX_VALUE;
        for (UpdateInfo update : mController.getUpdates()) {
            State state = getState(update);
            boolean local = Update.LOCAL_ID.equals(update.getDownloadId());
            boolean verified = update.getPersistentStatus() == UpdateStatus.Persistent.VERIFIED;
            if (local && !verified && state != State.INSTALLED) {
                // A deleted import stays in the controller until the list is loaded again
                continue;
            }
            if (state == State.BLOCKED && verified && !local) {
                // Already installed: the phone is up to date, only the file is left
                mLeftover = update;
                continue;
            }
            int rank = getRank(state, update);
            if (rank < bestRank || (rank == bestRank
                    && update.getTimestamp() > mUpdate.getTimestamp())) {
                bestRank = rank;
                mUpdate = update;
                mState = state;
            }
        }
        // The file may be gone already when only the restart is missing
        if (bestRank > 0 && PreferenceManager.getDefaultSharedPreferences(mActivity)
                .getString(Constants.PREF_NEEDS_REBOOT_ID, null) != null) {
            mUpdate = null;
            mState = State.INSTALLED;
        }
    }

    // ---- Drawing ----

    /** Reads the state again and draws everything. */
    public void render() {
        State oldState = mState;
        findState();
        drawBanner();
        drawActions();
        renderPatch();
        renderChangelog();
        renderMaintainer();
        mBanner.setVisibility(View.VISIBLE);
        mActions.setVisibility(View.VISIBLE);
        if (oldState != null && oldState != mState) {
            mBanner.setAlpha(0f);
            mBanner.animate().alpha(1f).setDuration(STATE_FADE_MS).start();
        }
    }

    /** Only the number, the bar and the footer. */
    public void renderProgress(String downloadId) {
        UpdateInfo update = mController.getUpdate(downloadId);
        if (update == null || mUpdate != update || getState(update) != mState) {
            render();
            return;
        }
        drawNumbers();
    }

    private void drawBanner() {
        int icon;
        int circle;
        int onCircle;
        int label;
        CharSequence message = "";
        switch (mState) {
            case INSTALLED:
                label = R.string.ui_state_installed;
                message = mActivity.getString(R.string.ui_restart_to_finish);
                break;
            case INSTALL_PAUSED:
                label = R.string.ui_state_install_paused;
                break;
            case INSTALLING:
                label = R.string.ui_state_installing;
                break;
            case VERIFYING:
                label = R.string.ui_state_verifying;
                break;
            case DOWNLOADING:
                label = R.string.ui_state_downloading;
                break;
            case DOWNLOAD_PAUSED:
                label = R.string.ui_state_download_paused;
                break;
            case FAILED:
                label = R.string.ui_state_failed;
                message = mActivity.getString(getErrorText());
                break;
            case READY:
                label = R.string.ui_state_ready;
                message = Utils.isABDevice()
                        ? mActivity.getString(R.string.ui_keep_using_while_installing)
                        : getBuildDate(mUpdate.getTimestamp());
                break;
            case BLOCKED:
                label = R.string.ui_state_blocked;
                message = mActivity.getString(R.string.snack_update_not_installable);
                break;
            case AVAILABLE:
                label = R.string.ui_state_available;
                message = getBuildDate(mUpdate.getTimestamp()) + "\n"
                        + mActivity.getString(R.string.ui_size_to_download,
                                Formatter.formatShortFileSize(mActivity, mUpdate.getFileSize()));
                break;
            case CHECKING:
                label = R.string.ui_state_checking;
                break;
            default:
                label = R.string.ui_state_up_to_date;
                message = getBuildDate(BuildInfoUtils.getBuildDateTimestamp()) + "\n"
                        + getLastCheck();
                break;
        }
        switch (mState) {
            case INSTALL_PAUSED:
            case INSTALLING:
                icon = mState == State.INSTALLING ? R.drawable.ic_ui_phone : R.drawable.ic_ui_pause;
                circle = R.color.ui_status_install;
                onCircle = R.color.ui_on_status_install;
                break;
            case VERIFYING:
            case DOWNLOADING:
            case AVAILABLE:
            case DOWNLOAD_PAUSED:
                icon = mState == State.DOWNLOAD_PAUSED
                        ? R.drawable.ic_ui_pause : R.drawable.ic_ui_download;
                circle = R.color.ui_status_download;
                onCircle = R.color.ui_on_status_download;
                break;
            case FAILED:
            case BLOCKED:
                icon = R.drawable.ic_ui_close;
                circle = R.color.settingslib_materialColorErrorContainer;
                onCircle = R.color.settingslib_materialColorOnErrorContainer;
                break;
            case CHECKING:
                icon = R.drawable.ic_ui_sync;
                circle = R.color.ui_status_check;
                onCircle = R.color.ui_on_status_check;
                break;
            default:
                icon = R.drawable.ic_ui_check;
                circle = R.color.ui_status_ok;
                onCircle = R.color.ui_on_status_ok;
                break;
        }
        mStateIcon.setImageResource(icon);
        mStateIcon.setImageTintList(ColorStateList.valueOf(mActivity.getColor(onCircle)));
        mStateIcon.setBackgroundTintList(ColorStateList.valueOf(mActivity.getColor(circle)));
        setTextIfChanged(mStateLabel, mActivity.getString(label));
        setTextIfChanged(mMessage, message);
        // Never GONE: the card keeps the same height in every state
        boolean progress = TextUtils.isEmpty(message);
        mMessage.setVisibility(progress ? View.INVISIBLE : View.VISIBLE);
        mProgressBlock.setVisibility(progress ? View.VISIBLE : View.INVISIBLE);
        drawNumbers();
    }

    private void drawNumbers() {
        String start = "";
        String end = "";
        switch (mState) {
            case DOWNLOADING:
            case DOWNLOAD_PAUSED: {
                boolean paused = mState == State.DOWNLOAD_PAUSED;
                mNumber.setText(String.valueOf(mUpdate.getProgress()), "%", 2);
                UpdateProgressView.Style style = paused ? UpdateProgressView.Style.FLAT
                        : mUpdate.getStatus() == UpdateStatus.STARTING
                        ? UpdateProgressView.Style.SEARCHING : UpdateProgressView.Style.WAVE;
                mProgress.set(style, mActivity.getColor(R.color.ui_progress_download),
                        mUpdate.getProgress());
                start = getDownloadedSize();
                if (paused) {
                    end = mActivity.getString(R.string.ui_paused);
                } else if (mUpdate.getEta() > 0) {
                    end = StringGenerator.formatETA(mActivity, mUpdate.getEta() * 1000);
                }
                break;
            }
            case INSTALLING:
            case INSTALL_PAUSED:
                mNumber.setText(String.valueOf(mUpdate.getInstallProgress()), "%", 2);
                mProgress.set(UpdateProgressView.Style.THICK,
                        mActivity.getColor(R.color.ui_progress_install),
                        mUpdate.getInstallProgress());
                if (!mController.isInstallingABUpdate()) {
                    start = mActivity.getString(R.string.dialog_prepare_zip_message);
                } else if (mUpdate.getFinalizing()) {
                    start = mActivity.getString(R.string.finalizing_package);
                } else {
                    start = mActivity.getString(R.string.ui_keep_using);
                }
                if (mState == State.INSTALL_PAUSED) {
                    end = mActivity.getString(R.string.ui_paused);
                }
                break;
            case VERIFYING:
                drawVersion();
                mProgress.set(UpdateProgressView.Style.SEARCHING,
                        mActivity.getColor(R.color.ui_progress_download), 0);
                break;
            case CHECKING:
                drawVersion();
                mProgress.set(UpdateProgressView.Style.SEARCHING,
                        mActivity.getColor(R.color.ui_progress_check), 0);
                start = mActivity.getString(R.string.ui_looking);
                break;
            default:
                drawVersion();
                mProgress.set(UpdateProgressView.Style.FLAT,
                        mActivity.getColor(R.color.ui_progress_download), 0);
                break;
        }
        setTextIfChanged(mFooterStart, start);
        setTextIfChanged(mFooterEnd, end);
    }

    private void drawVersion() {
        String number;
        String code;
        if (mUpdate != null && Update.LOCAL_ID.equals(mUpdate.getDownloadId())) {
            // The version of an imported file is not known
            mNumber.setText(mUpdate.getName(), "", 5);
            return;
        } else if (mUpdate != null) {
            // "9-elefthería"
            String version = mUpdate.getVersion() == null ? "" : mUpdate.getVersion();
            int dash = version.indexOf('-');
            number = dash < 0 ? version : version.substring(0, dash);
            code = dash < 0 ? "" : version.substring(dash + 1);
        } else if (mState == State.INSTALLED) {
            number = "";
            code = "";
        } else {
            number = BuildInfoUtils.getBuildVersion();
            code = SystemProperties.get(PROP_CODE);
        }
        mNumber.setText(TextUtils.isEmpty(number.trim())
                ? mActivity.getString(R.string.ui_name)
                : mActivity.getString(R.string.ui_version, number.trim()), code.trim(), 5);
    }

    private int getErrorText() {
        switch (mUpdate.getStatus()) {
            case VERIFICATION_FAILED:
                return R.string.snack_download_verification_failed;
            case INSTALLATION_FAILED:
                return R.string.installing_update_error;
            default:
                return R.string.snack_download_failed;
        }
    }

    private String getBuildDate(long timestamp) {
        return mActivity.getString(R.string.ui_build_from,
                StringGenerator.getDateLocalizedUTC(mActivity, DateFormat.LONG, timestamp));
    }

    private String getLastCheck() {
        long lastCheck = PreferenceManager.getDefaultSharedPreferences(mActivity)
                .getLong(Constants.PREF_LAST_UPDATE_CHECK, -1);
        if (lastCheck <= 0) {
            return mActivity.getString(R.string.ui_never_checked);
        }
        return mActivity.getString(R.string.ui_checked,
                StringGenerator.getDateLocalized(mActivity, DateFormat.LONG, lastCheck / 1000),
                StringGenerator.getTimeLocalized(mActivity, lastCheck / 1000));
    }

    private String getDownloadedSize() {
        long length = mUpdate.getFile() == null ? 0 : mUpdate.getFile().length();
        Formatter.BytesResult done = Formatter.formatBytes(mActivity.getResources(), length,
                Formatter.FLAG_SHORTER);
        Formatter.BytesResult total = Formatter.formatBytes(mActivity.getResources(),
                mUpdate.getFileSize(), Formatter.FLAG_SHORTER);
        // "1.2 of 2.8 GB", but "800 MB of 2.8 GB"
        return mActivity.getString(R.string.list_download_progress_newer,
                done.units.equals(total.units) ? done.value
                        : Formatter.formatShortFileSize(mActivity, length),
                Formatter.formatShortFileSize(mActivity, mUpdate.getFileSize()));
    }

    private void renderPatch() {
        String patch = mUpdate == null ? null : mSecurityPatches.get(mUpdate.getDownloadId());
        if (!setPatch(patch)) {
            if (!setPatch(Build.VERSION.SECURITY_PATCH)) {
                mPatchNumber.setText(Build.VERSION.SECURITY_PATCH, "", 0);
            }
        }
    }

    private boolean setPatch(String patch) {
        if (TextUtils.isEmpty(patch)) {
            return false;
        }
        try {
            LocalDate date = LocalDate.parse(patch);
            Locale locale = StringGenerator.getCurrentLocale(mActivity);
            mPatchNumber.setText(DateTimeFormatter.ofPattern("MMM", locale).format(date),
                    String.valueOf(date.getYear()), 5);
            return true;
        } catch (DateTimeParseException e) {
            Log.w(TAG, "Invalid security patch " + patch);
            return false;
        }
    }

    private static void setTextIfChanged(TextView view, CharSequence text) {
        // Setting the same text again would repeat the accessibility announcement
        if (!TextUtils.equals(view.getText(), text)) {
            view.setText(text);
        }
    }

    // ---- Buttons ----

    private void drawActions() {
        boolean idle = !mDialogs.isBusy();
        String id = mUpdate == null ? null : mUpdate.getDownloadId();
        UpdateInfo update = mUpdate;
        View.OnClickListener delete = v -> mDialogs.showDelete(id);
        View.OnClickListener stop = v -> mDialogs.showCancelInstallation();
        switch (mState) {
            case INSTALLED:
                setPrimary(R.drawable.ic_ui_restart, R.string.ui_action_restart, true, v ->
                        mActivity.getSystemService(PowerManager.class).reboot(null));
                hideSecondary();
                break;
            case INSTALL_PAUSED:
                setPrimary(R.drawable.ic_ui_play, R.string.action_resume, true, v ->
                        mDialogs.sendToService(UpdaterService.ACTION_INSTALL_RESUME));
                setSecondary(R.drawable.ic_ui_close, R.string.action_cancel, stop);
                break;
            case INSTALLING:
                if (mController.isInstallingABUpdate()) {
                    setPrimary(R.drawable.ic_ui_pause, R.string.action_pause, true, v ->
                            mDialogs.sendToService(UpdaterService.ACTION_INSTALL_SUSPEND));
                    setSecondary(R.drawable.ic_ui_close, R.string.action_cancel, stop);
                } else {
                    setPrimary(R.drawable.ic_ui_close, R.string.action_cancel, true, stop);
                    hideSecondary();
                }
                break;
            case VERIFYING:
                setPrimary(0, R.string.ui_action_install, false, null);
                hideSecondary();
                break;
            case DOWNLOADING:
                setPrimary(R.drawable.ic_ui_pause, R.string.action_pause, true, v ->
                        mController.pauseDownload(id));
                setSecondary(R.drawable.ic_ui_close, R.string.action_cancel, delete);
                break;
            case DOWNLOAD_PAUSED:
                setPrimary(R.drawable.ic_ui_play, R.string.action_resume, idle, v ->
                        mDialogs.resumeDownload(update));
                setSecondary(R.drawable.ic_ui_close, R.string.action_cancel, delete);
                break;
            case FAILED:
                drawFailedActions(update, idle, delete);
                break;
            case READY:
                setPrimary(0, R.string.ui_action_install, idle, v -> mDialogs.showInstall(update));
                hideSecondary();
                break;
            case BLOCKED:
                if (update.getPersistentStatus() == UpdateStatus.Persistent.VERIFIED) {
                    setPrimary(R.drawable.ic_ui_delete, R.string.action_delete, idle, delete);
                } else {
                    setPrimary(0, R.string.action_info, idle, v -> mDialogs.showBlocked());
                }
                hideSecondary();
                break;
            case AVAILABLE:
                setPrimary(R.drawable.ic_ui_download, R.string.action_download, idle, v ->
                        mDialogs.startDownloadWithWarning(id));
                setImportButton();
                break;
            case CHECKING:
                setPrimary(0, R.string.ui_action_checking, false, null);
                hideSecondary();
                break;
            default:
                setPrimary(R.drawable.ic_ui_sync, R.string.ui_action_check, true, v -> {
                    vibrate(v);
                    mCallbacks.onCheckForUpdates();
                });
                setImportButton();
                break;
        }
    }

    private void drawFailedActions(UpdateInfo update, boolean idle, View.OnClickListener delete) {
        if (update.getStatus() == UpdateStatus.INSTALLATION_FAILED) {
            setPrimary(0, R.string.ui_action_install, idle, v -> mDialogs.showInstall(update));
            hideSecondary();
        } else if (update.getPersistentStatus() == UpdateStatus.Persistent.INCOMPLETE) {
            setPrimary(R.drawable.ic_ui_play, R.string.action_resume, idle, v ->
                    mDialogs.resumeDownload(update));
            setSecondary(R.drawable.ic_ui_close, R.string.action_cancel, delete);
        } else {
            // Verification failed, or the download never started: there is nothing to resume
            setPrimary(R.drawable.ic_ui_download, R.string.action_download, idle, v ->
                    mDialogs.startDownloadWithWarning(update.getDownloadId()));
            setImportButton();
        }
    }

    private void setPrimary(int icon, int text, boolean enabled, View.OnClickListener listener) {
        mPrimaryIcon.setVisibility(icon == 0 ? View.GONE : View.VISIBLE);
        if (icon != 0) {
            mPrimaryIcon.setImageResource(icon);
        }
        setTextIfChanged(mPrimaryText, mActivity.getString(text));
        mPrimary.setOnClickListener(listener);
        mPrimary.setClickable(enabled);
        mPrimary.setEnabled(enabled);
        mPrimary.setAccessibilityDelegate(BUTTON_DELEGATE);
    }

    private static final View.AccessibilityDelegate BUTTON_DELEGATE =
            new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.Button.class.getName());
                }
            };

    private void setSecondary(int icon, int description, View.OnClickListener listener) {
        mSecondary.setImageResource(icon);
        mSecondary.setContentDescription(mActivity.getString(description));
        mSecondary.setOnClickListener(listener);
        mSecondary.setVisibility(View.VISIBLE);
    }

    private void setImportButton() {
        setSecondary(R.drawable.ic_ui_folder, R.string.ui_install_from_file, v -> {
            vibrate(v);
            mCallbacks.onInstallFromFile();
        });
    }

    private void hideSecondary() {
        mSecondary.setVisibility(View.GONE);
    }

    private static void vibrate(View view) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }

    // ---- Changelog ----

    private void renderChangelog() {
        View section = mActivity.findViewById(R.id.ui_changelog_section);
        String changelog = mExtras == null ? null : mExtras.changelog;
        section.setVisibility(changelog == null ? View.GONE : View.VISIBLE);
        if (changelog == null || changelog.equals(section.getTag())) {
            return;
        }
        section.setTag(changelog);

        TextView text = mActivity.findViewById(R.id.ui_changelog_text);
        View fade = mActivity.findViewById(R.id.ui_changelog_fade);
        View toggle = mActivity.findViewById(R.id.ui_changelog_toggle);
        text.setText(ChangelogFormatter.format(mActivity, changelog, CHANGELOG_PREVIEW_LINES));
        toggle.setOnClickListener(v -> showChangelog(changelog));
        int bottomPadding = Math.round(
                17 * mActivity.getResources().getDisplayMetrics().density);
        text.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or,
                    int ob) {
                Layout layout = text.getLayout();
                if (layout == null) {
                    return;
                }
                if (!changelog.equals(section.getTag())) {
                    text.removeOnLayoutChangeListener(this);
                    return;
                }
                int needed = text.getPaddingTop() + layout.getHeight() + bottomPadding;
                int visibility = needed > text.getMaxHeight() ? View.VISIBLE : View.GONE;
                int padding = visibility == View.VISIBLE ? 0 : bottomPadding;
                if (toggle.getVisibility() != visibility || text.getPaddingBottom() != padding) {
                    text.post(() -> {
                        // Cut text runs to the edge, under the fade
                        text.setPadding(text.getPaddingLeft(), text.getPaddingTop(),
                                text.getPaddingRight(), padding);
                        toggle.setVisibility(visibility);
                        fade.setVisibility(visibility);
                    });
                }
            }
        });
    }

    private void showChangelog(String changelog) {
        UpdateSheet sheet = openSheet(R.string.ui_changelog);
        TextView text = new TextView(sheet.dialog.getContext(), null, 0, R.style.UiText);
        int horizontal = mActivity.getResources().getDimensionPixelSize(R.dimen.ui_banner_padding);
        int vertical = mActivity.getResources().getDimensionPixelSize(R.dimen.ui_info_padding);
        text.setPadding(horizontal, vertical, horizontal, vertical);
        text.setLineHeight(((TextView) mActivity.findViewById(R.id.ui_changelog_text))
                .getLineHeight());
        text.setText(ChangelogFormatter.format(mActivity, changelog, Integer.MAX_VALUE));
        text.setLayoutParams(new ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.addView(text);
        sheet.setButtons(mActivity.getString(R.string.ui_close), v -> sheet.dialog.dismiss(),
                null, null);
        sheet.show();
    }

    // ---- Maintainer ----

    private void renderMaintainer() {
        String name = mExtras == null ? "" : mExtras.maintainer;
        // A name from somewhere else never gets this photo
        boolean showAvatar = !name.isEmpty() && mExtras.avatar != null;
        if (name.isEmpty()) {
            name = ScreenExtras.getName(Utils.getMaintainer());
        }
        String telegram = mExtras == null || mExtras.telegram.isEmpty()
                ? nonNull(Utils.getTelegram()) : mExtras.telegram;

        mActivity.findViewById(R.id.ui_maintainer_section)
                .setVisibility(name.isEmpty() ? View.GONE : View.VISIBLE);
        if (name.isEmpty()) {
            return;
        }
        setTextIfChanged(mActivity.findViewById(R.id.ui_maintainer_name), name);
        setTextIfChanged(mActivity.findViewById(R.id.ui_maintainer_device),
                SystemProperties.get(Constants.PROP_DEVICE));
        setTextIfChanged(mActivity.findViewById(R.id.ui_maintainer_initial),
                new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.ROOT));

        ImageView avatar = mActivity.findViewById(R.id.ui_maintainer_avatar);
        avatar.setVisibility(showAvatar ? View.VISIBLE : View.GONE);
        if (showAvatar) {
            RoundedBitmapDrawable round = RoundedBitmapDrawableFactory.create(
                    mActivity.getResources(), mExtras.avatar);
            round.setCircular(true);
            avatar.setImageDrawable(round);
        }

        TextView group = mActivity.findViewById(R.id.ui_maintainer_group);
        group.setVisibility(telegram.isEmpty() ? View.GONE : View.VISIBLE);
        group.setOnClickListener(v -> openLink(telegram));
        if (group.getCompoundDrawablesRelative()[0] == null) {
            android.graphics.drawable.Drawable icon =
                    mActivity.getDrawable(R.drawable.ic_ui_telegram).mutate();
            int size = Math.round(18 * mActivity.getResources().getDisplayMetrics().density);
            icon.setBounds(0, 0, size, size);
            icon.setTint(mActivity.getColor(R.color.ui_on_status_download));
            group.setCompoundDrawablesRelative(icon, null, null, null);
        }

        View card = mActivity.findViewById(R.id.ui_maintainer_card);
        boolean hasLinks = !nonNull(Utils.getForum()).isEmpty()
                || !nonNull(Utils.getRecovery()).isEmpty()
                || !nonNull(Utils.getPaypal()).isEmpty();
        card.setOnClickListener(hasLinks ? v -> showLinks() : null);
        card.setClickable(hasLinks);
    }

    private void showLinks() {
        UpdateSheet sheet = openSheet(R.string.ui_maintainer);
        addLink(sheet, R.drawable.ic_forum, R.string.ui_link_forum, Utils.getForum());
        addLink(sheet, R.drawable.ic_recovery, R.string.ui_link_recovery, Utils.getRecovery());
        addLink(sheet, R.drawable.ic_paypal, R.string.ui_link_paypal, Utils.getPaypal());
        sheet.show();
    }

    private void addLink(UpdateSheet sheet, int icon, int title, String link) {
        if (nonNull(link).isEmpty()) {
            return;
        }
        sheet.addRow(icon, R.color.ui_status_neutral, R.color.ui_on_status_neutral,
                mActivity.getString(title), v -> {
                    sheet.dialog.dismiss();
                    openLink(link);
                });
    }

    private void openLink(String link) {
        try {
            mActivity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "No app to open " + link, e);
        }
    }

    private static String nonNull(String text) {
        return text == null ? "" : text.trim();
    }

    // ---- Sheets ----

    private UpdateSheet openSheet(int title) {
        if (mSheet != null) {
            mSheet.dialog.dismiss();
        }
        mSheet = new UpdateSheet(mActivity, mActivity.getString(title));
        return mSheet;
    }

    /** Asks before installing an imported file. Leaving without an answer is the same as Cancel. */
    public void showImported(String fileName, UpdateInfo update, Runnable install,
            Runnable cancel) {
        UpdateSheet sheet = openSheet(R.string.ui_install_from_file);
        sheet.addRow(R.drawable.ic_ui_folder, R.color.ui_status_install,
                        R.color.ui_on_status_install,
                        TextUtils.isEmpty(fileName) ? update.getVersion() : fileName, null)
                .setDetail(Formatter.formatShortFileSize(mActivity, update.getFileSize()));
        sheet.setButtons(mActivity.getString(android.R.string.cancel), v -> sheet.dialog.cancel(),
                mActivity.getString(R.string.local_update_import_install), v -> {
                    sheet.dialog.dismiss();
                    install.run();
                });
        sheet.dialog.setOnCancelListener(dialog -> cancel.run());
        sheet.show();
    }

    /** Same options, rules and storage as UpdatesActivity.showPreferencesDialog(). */
    private void showSettings() {
        UpdateSheet sheet = openSheet(R.string.ui_settings);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(mActivity);

        String[] intervals = mActivity.getResources().getStringArray(
                R.array.menu_auto_updates_check_interval_entries);
        int[] interval = {Utils.getUpdateCheckSetting(mActivity)};
        UpdateSheet.Row check = sheet.addRow(R.drawable.ic_ui_sync, R.color.ui_status_check,
                R.color.ui_on_status_check, mActivity.getString(R.string.menu_auto_updates_check),
                null);
        check.setDetail(intervals[interval[0]]);
        check.view.setOnClickListener(v -> new AlertDialog.Builder(mActivity)
                .setTitle(R.string.menu_auto_updates_check)
                .setSingleChoiceItems(intervals, interval[0], (dialog, which) -> {
                    interval[0] = which;
                    check.setDetail(intervals[which]);
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        UpdateSheet.Row autoDelete = sheet.addRow(R.drawable.ic_ui_delete,
                R.color.ui_status_neutral, R.color.ui_on_status_neutral,
                mActivity.getString(R.string.menu_auto_delete_updates), null)
                .withSwitch(prefs.getBoolean(Constants.PREF_AUTO_DELETE_UPDATES, false));
        UpdateSheet.Row metered = sheet.addRow(R.drawable.ic_ui_wifi,
                R.color.ui_status_download, R.color.ui_on_status_download,
                mActivity.getString(R.string.menu_metered_network_warning), null)
                .withSwitch(prefs.getBoolean(Constants.PREF_METERED_NETWORK_WARNING,
                        prefs.getBoolean(Constants.PREF_MOBILE_DATA_WARNING, true)));
        UpdateSheet.Row perfMode = !Utils.isABDevice() ? null : sheet.addRow(
                R.drawable.ic_ui_phone, R.color.ui_status_install, R.color.ui_on_status_install,
                mActivity.getString(R.string.menu_ab_perf_mode), null)
                .withSwitch(prefs.getBoolean(Constants.PREF_AB_PERF_MODE, false));
        UpdateSheet.Row recovery = addRecoveryRow(sheet);
        addUpdateRows(sheet);

        sheet.dialog.setOnDismissListener(dialog -> {
            SharedPreferences.Editor editor = prefs.edit()
                    .putInt(Constants.PREF_AUTO_UPDATES_CHECK_INTERVAL, interval[0])
                    .putBoolean(Constants.PREF_AUTO_DELETE_UPDATES, autoDelete.isChecked())
                    .putBoolean(Constants.PREF_METERED_NETWORK_WARNING, metered.isChecked());
            if (perfMode != null) {
                editor.putBoolean(Constants.PREF_AB_PERF_MODE, perfMode.isChecked());
            }
            editor.apply();

            if (Utils.isUpdateCheckEnabled(mActivity)) {
                UpdatesCheckReceiver.scheduleRepeatingUpdatesCheck(mActivity);
            } else {
                UpdatesCheckReceiver.cancelRepeatingUpdatesCheck(mActivity);
                UpdatesCheckReceiver.cancelUpdatesCheck(mActivity);
            }
            if (perfMode != null) {
                mController.setPerformanceMode(perfMode.isChecked());
            }
            if (recovery != null && Utils.isRecoveryUpdateExecPresent()) {
                SystemProperties.set(Constants.UPDATE_RECOVERY_PROPERTY,
                        String.valueOf(recovery.isChecked()));
            }
        });
        sheet.show();
    }

    private UpdateSheet.Row addRecoveryRow(UpdateSheet sheet) {
        if (mActivity.getResources().getBoolean(R.bool.config_hideRecoveryUpdate)) {
            return null;
        }
        UpdateSheet.Row row = sheet.addRow(R.drawable.ic_ui_shield, R.color.ui_status_patch,
                R.color.ui_on_status_patch, mActivity.getString(R.string.menu_update_recovery),
                null);
        if (Utils.isRecoveryUpdateExecPresent()) {
            return row.withSwitch(
                    SystemProperties.getBoolean(Constants.UPDATE_RECOVERY_PROPERTY, false));
        }
        // Without the script the recovery is always updated, so the switch is locked
        row.withSwitch(true);
        row.view.setOnClickListener(v -> Toast.makeText(mActivity.getApplicationContext(),
                R.string.toast_forced_update_recovery, Toast.LENGTH_SHORT).show());
        return row;
    }

    /** What used to be in the menu of the item, plus the two old floating buttons. */
    private void addUpdateRows(UpdateSheet sheet) {
        if (mState != State.UP_TO_DATE && !mChecking) {
            addAction(sheet, R.drawable.ic_ui_sync, R.string.ui_action_check,
                    mCallbacks::onCheckForUpdates);
        }
        if (mSecondary.getVisibility() != View.VISIBLE || !TextUtils.equals(
                mSecondary.getContentDescription(),
                mActivity.getString(R.string.ui_install_from_file))) {
            addAction(sheet, R.drawable.ic_ui_folder, R.string.ui_install_from_file,
                    mCallbacks::onInstallFromFile);
        }

        UpdateInfo update = mUpdate != null ? mUpdate : mLeftover;
        if (update == null) {
            return;
        }
        if (update.getPersistentStatus() == UpdateStatus.Persistent.VERIFIED) {
            addAction(sheet, R.drawable.ic_ui_folder, R.string.menu_export_update, () ->
                    mActivity.exportUpdate(update));
        }
        if (update.getAvailableOnline()) {
            addAction(sheet, R.drawable.ic_ui_download, R.string.menu_copy_url, () ->
                    Utils.addToClipboard(mActivity,
                            mActivity.getString(R.string.label_download_url),
                            update.getDownloadUrl(),
                            mActivity.getString(R.string.toast_download_url_copied)));
        }
        State state = getState(update);
        if (update == mLeftover || state == State.READY || state == State.DOWNLOADING
                || state == State.DOWNLOAD_PAUSED || (state == State.FAILED
                && update.getPersistentStatus() != UpdateStatus.Persistent.UNKNOWN)) {
            addAction(sheet, R.drawable.ic_ui_delete, R.string.menu_delete_update, () ->
                    mDialogs.showDelete(update.getDownloadId()));
        }
    }

    private void addAction(UpdateSheet sheet, int icon, int title, Runnable action) {
        sheet.addRow(icon, R.color.ui_status_neutral, R.color.ui_on_status_neutral,
                mActivity.getString(title), v -> {
                    sheet.dialog.dismiss();
                    action.run();
                });
    }
}
