package com.tarek.tunedwallpaper;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public final class AppUpdater {

    private static final String REPO_API_URL =
            "https://api.github.com/repos/well-tuned/tuned-wallpaperManager/releases/latest";

    private AppUpdater() {
    }

    public static void checkForUpdates(Activity activity) {
        Toast.makeText(activity, "Checking for updates...", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(REPO_API_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "tuned-wallpaperManager-updater");

                int code = conn.getResponseCode();
                if (code != 200) {
                    showToast(activity, "Update check failed (HTTP " + code + ")");
                    return;
                }

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();

                JSONObject json = new JSONObject(sb.toString());
                String latestTag = json.optString("tag_name", "");
                String notes = json.optString("body", "Bug fixes and improvements.");
                String apkUrl = findApkUrl(json.optJSONArray("assets"));

                String currentVersion = getCurrentVersionName(activity);
                if (!isNewerVersion(latestTag, currentVersion)) {
                    showToast(activity, "You're up to date (v" + currentVersion + ")");
                    return;
                }

                if (apkUrl == null) {
                    showToast(activity, "New version " + latestTag + " found, but no APK attached.");
                    return;
                }

                String finalApkUrl = apkUrl;
                activity.runOnUiThread(() -> new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Update Available: " + latestTag)
                        .setMessage("Current: v" + currentVersion + "\n\n" + notes)
                        .setPositiveButton("Download & Install", (d, w) -> downloadAndInstall(activity, finalApkUrl, latestTag))
                        .setNegativeButton("Later", null)
                        .show());
            } catch (Exception ex) {
                showToast(activity, "Update check failed: " + ex.getMessage());
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }).start();
    }

    private static void downloadAndInstall(Activity activity, String apkUrl, String tag) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.getPackageManager().canRequestPackageInstalls()) {
            showToast(activity, "Allow 'Install unknown apps' for Tuned WallpaperManager, then try again.");
            Intent perm = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())
            );
            activity.startActivity(perm);
            return;
        }

        ProgressDialog progress = new ProgressDialog(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        progress.setTitle("Downloading " + tag);
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);

                int total = conn.getContentLength();
                File outFile = new File(activity.getCacheDir(), "update.apk");

                try (InputStream is = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(outFile)) {
                    byte[] buffer = new byte[8192];
                    long downloaded = 0;
                    int read;
                    while ((read = is.read(buffer)) != -1) {
                        fos.write(buffer, 0, read);
                        downloaded += read;
                        if (total > 0) {
                            int pct = (int) ((downloaded * 100L) / total);
                            activity.runOnUiThread(() -> progress.setProgress(pct));
                        }
                    }
                    fos.flush();
                }

                activity.runOnUiThread(() -> {
                    progress.dismiss();
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(
                            UpdateFileProvider.getUpdateUri("update.apk"),
                            "application/vnd.android.package-archive"
                    );
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(install);
                });
            } catch (Exception ex) {
                activity.runOnUiThread(() -> {
                    progress.dismiss();
                    Toast.makeText(activity, "Download failed: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                });
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }).start();
    }

    private static String findApkUrl(JSONArray assets) {
        if (assets == null) {
            return null;
        }
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null) {
                String name = asset.optString("name", "");
                if (name.endsWith(".apk")) {
                    return asset.optString("browser_download_url", null);
                }
            }
        }
        return null;
    }

    private static String getCurrentVersionName(Activity activity) {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.versionName == null ? "0.0.0" : info.versionName;
        } catch (Exception e) {
            return "0.0.0";
        }
    }

    private static boolean isNewerVersion(String latestTag, String currentVersion) {
        String latestClean = latestTag.replaceFirst("^[vV]", "").trim();
        String currentClean = currentVersion.replaceFirst("^[vV]", "").trim();
        if (latestClean.isEmpty() || latestClean.equals(currentClean)) {
            return false;
        }
        String[] lParts = latestClean.split("\\.");
        String[] cParts = currentClean.split("\\.");
        int max = Math.max(lParts.length, cParts.length);
        for (int i = 0; i < max; i++) {
            int l = i < lParts.length ? parseIntSafe(lParts[i]) : 0;
            int c = i < cParts.length ? parseIntSafe(cParts[i]) : 0;
            if (l != c) {
                return l > c;
            }
        }
        return false;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static void showToast(Activity activity, String msg) {
        activity.runOnUiThread(() -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show());
    }
}
