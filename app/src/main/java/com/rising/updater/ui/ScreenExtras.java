/*
 * Copyright (C) 2026 The RisingOS_Revived Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.rising.updater.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.text.TextUtils;
import android.util.Log;

import com.rising.updater.R;
import com.rising.updater.misc.Constants;
import com.rising.updater.misc.Utils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Changelog and maintainer, which only decorate the screen. The cache is delivered first and the
 * network later. A failure here is only logged.
 */
final class ScreenExtras {

    private static final String TAG = "ScreenExtras";
    private static final int TIMEOUT_MS = 10000;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();

    /** Changelog text, or null when there is none. */
    String changelog;
    /** Name, group and photo always come from the same entry of the device list. */
    String maintainer = "";
    String telegram = "";
    Bitmap avatar;

    private ScreenExtras() {
    }

    static String getDevice() {
        // Same as Utils.getServerURL()
        return SystemProperties.get(Constants.PROP_NEXT_DEVICE,
                SystemProperties.get(Constants.PROP_DEVICE));
    }

    /**
     * Same rule as the list of updates: everything is downloaded on the first check, kept, and
     * only downloaded again on the next check.
     *
     * @param refresh true when the app is looking for updates, false to use what is saved and only
     *                download what is missing
     */
    static void load(Context context, boolean refresh, Consumer<ScreenExtras> callback) {
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File changelog = new File(app.getCacheDir(), "changelog.txt");
            File devices = new File(app.getCacheDir(), "devices.json");
            ScreenExtras cached = read(app, changelog, devices, false, false);
            main.post(() -> callback.accept(cached));

            // One at a time, so nothing is downloaded twice when the screen is recreated
            NETWORK.execute(() -> {
                if (refresh || !changelog.exists()) {
                    download(Utils.getChangelogURL(app), changelog);
                }
                if (refresh || !devices.exists()) {
                    download(app.getString(R.string.updater_devices_url), devices);
                }
                ScreenExtras fresh = read(app, changelog, devices, true, refresh);
                main.post(() -> callback.accept(fresh));
            });
        }).start();
    }

    private static ScreenExtras read(Context context, File changelog, File devices,
            boolean fetchAvatar, boolean refreshAvatar) {
        ScreenExtras extras = new ScreenExtras();
        try {
            if (changelog.exists()) {
                String text = ChangelogFormatter.clean(readText(changelog));
                extras.changelog = text.isEmpty() ? null : text;
            }
            if (devices.exists()) {
                JSONObject device = findDevice(new JSONArray(readText(devices)));
                if (device != null) {
                    extras.maintainer = getName(getString(device, "maintainer"));
                    extras.telegram = getString(device, "telegram");
                    extras.avatar = getAvatar(context, getString(device, "maintainer_avatar"),
                            fetchAvatar, refreshAvatar);
                }
            }
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Could not read the cached files", e);
        }
        return extras;
    }

    private static JSONObject findDevice(JSONArray list) {
        String codename = getDevice();
        String variant = SystemProperties.get(Constants.PROP_PACKAGE_TYPE);
        JSONObject first = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject device = list.optJSONObject(i);
            if (device == null || !getString(device, "codename").equalsIgnoreCase(codename)) {
                continue;
            }
            if (getString(device, "variant").equals(variant)) {
                return device;
            }
            if (first == null) {
                first = device;
            }
        }
        return first;
    }

    static String getString(JSONObject object, String name) {
        return object.isNull(name) ? "" : object.optString(name).trim();
    }

    /** A placeholder is the same as no name. */
    static String getName(String maintainer) {
        String name = maintainer == null ? "" : maintainer.trim();
        return "unknown".equalsIgnoreCase(name) ? "" : name;
    }

    private static Bitmap getAvatar(Context context, String address, boolean fetch,
            boolean refresh) {
        if (TextUtils.isEmpty(address)) {
            return null;
        }
        int size = context.getResources().getDimensionPixelSize(R.dimen.ui_avatar);
        String url = Uri.parse(address).buildUpon()
                .appendQueryParameter("s", String.valueOf(size)).build().toString();
        // The name depends on the address, so an old photo never shows up for someone else
        File file = new File(context.getCacheDir(),
                "avatar_" + Integer.toHexString(url.hashCode()));
        if (fetch && (refresh || !file.exists())) {
            download(url, file);
        }
        if (!file.exists()) {
            return null;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        int smallest = Math.min(options.outWidth, options.outHeight);
        options.inSampleSize = Math.max(1, smallest / size);
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return null;
        }
        int side = Math.min(bitmap.getWidth(), bitmap.getHeight());
        return Bitmap.createBitmap(bitmap, (bitmap.getWidth() - side) / 2,
                (bitmap.getHeight() - side) / 2, side, side);
    }

    private static String readText(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static void download(String address, File destination) {
        File temporary = null;
        HttpURLConnection connection = null;
        try {
            URL url = new URL(address);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Only https is accepted");
            }
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("Server replied with " + connection.getResponseCode());
            }
            temporary = File.createTempFile("extra", null, destination.getParentFile());
            try (InputStream in = connection.getInputStream();
                    OutputStream out = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                int total = 0;
                for (int read; (read = in.read(buffer)) > 0;) {
                    total += read;
                    if (total > MAX_BYTES) {
                        throw new IOException("File is too big");
                    }
                    out.write(buffer, 0, read);
                }
            }
            if (!temporary.renameTo(destination)) {
                throw new IOException("Could not save " + destination.getName());
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Could not download " + destination.getName(), e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            if (temporary != null) {
                //noinspection ResultOfMethodCallIgnored
                temporary.delete();
            }
        }
    }
}
