package com.termux.app.sly;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.termux.BuildConfig;
import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Checks GitHub Releases directly and installs a rebuilt SLY APK without an app store. */
public class AppUpdateChecker {

    private static final String REPO = "sneezerray/sly-terminal-ai";
    private static final String LATEST_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String RELEASES_URL = "https://api.github.com/repos/" + REPO + "/releases";
    private static final String BETA_TAG = "v0.1.0-beta";

    public static class UpdateInfo {
        public final String tag;
        public final String assetName;
        public final String url;
        public final String updatedAt;
        public final String notes;

        UpdateInfo(String tag, String assetName, String url, String updatedAt, String notes) {
            this.tag = tag;
            this.assetName = assetName;
            this.url = url;
            this.updatedAt = updatedAt;
            this.notes = notes;
        }

        public String key() { return tag + "|" + updatedAt; }
    }

    public interface Callback { void onResult(UpdateInfo info, Exception error); }

    private final Context context;
    private final SlyPrefs prefs;
    private final SlyNotifier notifier;
    private final OkHttpClient http = new OkHttpClient.Builder().build();
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static boolean foreground = true;

    public AppUpdateChecker(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new SlyPrefs(this.context);
        this.notifier = new SlyNotifier(this.context);
    }

    public static void setForeground(boolean value) { foreground = value; }

    public boolean isBeta() { return context.getPackageName().endsWith(".beta"); }

    private String localVersionName() {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? BuildConfig.VERSION_NAME : info.versionName;
        } catch (Exception e) {
            return BuildConfig.VERSION_NAME;
        }
    }

    /** Checks /releases/latest for production and /releases for the beta prerelease. */
    public void check(Callback cb) {
        exec.execute(() -> {
            try {
                UpdateInfo info = fetch();
                if (info != null && !foreground) {
                    notifier.alert(context.getString(R.string.sly_update_available),
                        "A newer SLY APK is ready. Open SLY to install it.");
                }
                post(cb, info, null);
            } catch (Exception e) {
                post(cb, null, e);
            }
        });
    }

    private UpdateInfo fetch() throws Exception {
        String body = get(isBeta() ? RELEASES_URL : LATEST_URL);
        JSONObject release;
        if (isBeta()) {
            JSONArray releases = new JSONArray(body);
            release = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject candidate = releases.optJSONObject(i);
                if (candidate == null) continue;
                String tag = candidate.optString("tag_name", "");
                if (BETA_TAG.equals(tag) || (candidate.optBoolean("prerelease") && tag.contains("beta"))) {
                    release = candidate;
                    break;
                }
            }
            if (release == null && releases.length() > 0) release = releases.optJSONObject(0);
            if (release == null) return null;
        } else {
            release = new JSONObject(body);
        }

        String tag = release.optString("tag_name", "");
        if (tag.isEmpty()) return null;
        String assetName = isBeta() ? "sly-universal-beta.apk" : "sly-universal-production.apk";
        JSONArray assets = release.optJSONArray("assets");
        String url = null;
        String updatedAt = "";
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                if (assetName.equals(asset.optString("name", ""))) {
                    url = asset.optString("browser_download_url", "");
                    updatedAt = asset.optString("updated_at", "");
                    break;
                }
            }
        }
        if (url == null || url.isEmpty()) return null;
        if (!isNewer(tag, updatedAt)) return null;
        return new UpdateInfo(tag, assetName, url, updatedAt, release.optString("body", ""));
    }

    private boolean isNewer(String remoteTag, String updatedAt) {
        String remote = remoteTag.startsWith("v") ? remoteTag.substring(1) : remoteTag;
        int cmp = compareVersions(remote, localVersionName());
        if (cmp > 0) return true;
        if (cmp < 0) return false;
        long remoteBuild = parseTimestamp(updatedAt);
        // Same tag but freshly replaced asset: treat it as an update during testing.
        return remoteBuild > 0 && remoteBuild > BuildConfig.SLY_BUILD_TIMESTAMP + 60000L;
    }

    private static int compareVersions(String a, String b) {
        String[] ap = a.split("-", 2);
        String[] bp = b.split("-", 2);
        String[] an = ap[0].split("\\.");
        String[] bn = bp[0].split("\\.");
        int n = Math.max(an.length, bn.length);
        for (int i = 0; i < n; i++) {
            int av = i < an.length ? number(an[i]) : 0;
            int bv = i < bn.length ? number(bn[i]) : 0;
            if (av != bv) return av > bv ? 1 : -1;
        }
        boolean aPre = ap.length > 1;
        boolean bPre = bp.length > 1;
        if (aPre == bPre) return 0;
        return aPre ? -1 : 1;
    }

    private static int number(String s) {
        try { return Integer.parseInt(s.trim()); }
        catch (Exception e) { return 0; }
    }

    private static long parseTimestamp(String value) {
        if (value == null || value.isEmpty()) return 0;
        String s = value;
        int dot = s.indexOf('.');
        int z = s.indexOf('Z');
        if (dot > 0 && z > dot) s = s.substring(0, dot) + "Z";
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.parse(s).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    private String get(String url) throws Exception {
        Request req = new Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SLY-Terminal-AI")
            .build();
        try (Response res = http.newCall(req).execute()) {
            String body = res.body() == null ? "" : res.body().string();
            if (!res.isSuccessful()) throw new RuntimeException("GitHub update check failed: HTTP " + res.code());
            return body;
        }
    }

    private void post(Callback cb, UpdateInfo info, Exception error) {
        if (cb == null) return;
        main.post(() -> cb.onResult(info, error));
    }

    /** Teal dialog shared by the main screen auto-check and the Settings manual button. */
    public void prompt(final Activity activity, final UpdateInfo info) {
        if (activity == null || info == null) return;
        prefs.setLastSeenUpdate(info.key());
        String when = parseTimestamp(info.updatedAt) > 0 ? info.updatedAt.replace('T', ' ').replace("Z", " UTC") : "recently";
        String message = "A rebuilt " + info.assetName + " is available (" + info.tag + ").\n\nAsset updated: " + when +
            "\n\nDownload and install it now?";
        new AlertDialog.Builder(activity)
            .setTitle(R.string.sly_update_available)
            .setMessage(message)
            .setPositiveButton(R.string.sly_download_install, (dialog, which) -> download(activity, info))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    public boolean canInstall(Activity activity) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.getPackageManager().canRequestPackageInstalls();
    }

    public void openInstallSettings(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.getPackageName())));
        } catch (Exception e) {
            Toast.makeText(activity, "Allow installs from unknown sources in Settings.", Toast.LENGTH_LONG).show();
        }
    }

    /** Streams the selected universal APK with live progress, then opens the installer. */
    public void download(final Activity activity, final UpdateInfo info) {
        if (!canInstall(activity)) {
            new AlertDialog.Builder(activity)
                .setTitle("Allow app installs")
                .setMessage("SLY needs permission to install the updated APK. Enable it for SLY in Settings, then tap Download & Install again.")
                .setPositiveButton("Open Settings", (dialog, which) -> openInstallSettings(activity))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
            return;
        }

        final ProgressDialog progress = ProgressDialog.show(activity,
            "Downloading SLY", "Preparing update...", false, false);
        progress.setMax(100);
        final File target = new File(context.getCacheDir(), "sly-update.apk");
        if (target.exists() && !target.delete()) {
            progress.dismiss();
            Toast.makeText(activity, "Could not prepare the update file.", Toast.LENGTH_SHORT).show();
            return;
        }

        exec.execute(() -> {
            try {
                Request req = new Request.Builder()
                    .url(info.url)
                    .header("User-Agent", "SLY-Terminal-AI")
                    .build();
                try (Response res = http.newCall(req).execute()) {
                    ResponseBody body = res.body();
                    if (!res.isSuccessful() || body == null)
                        throw new RuntimeException("Download failed: HTTP " + res.code());
                    long total = body.contentLength();
                    try (InputStream in = body.byteStream(); FileOutputStream out = new FileOutputStream(target)) {
                        byte[] buffer = new byte[8192];
                        long read = 0;
                        int count;
                        while ((count = in.read(buffer)) != -1) {
                            out.write(buffer, 0, count);
                            read += count;
                            if (total > 0) {
                                final int percent = (int) (read * 100 / total);
                                main.post(() -> {
                                    try { progress.setProgress(percent); } catch (Exception ignored) {}
                                });
                            }
                        }
                    }
                }
                main.post(() -> {
                    try { progress.dismiss(); } catch (Exception ignored) {}
                    install(activity, target);
                });
            } catch (Exception e) {
                main.post(() -> {
                    try { progress.dismiss(); } catch (Exception ignored) {}
                    String detail = e.getMessage() == null ? "Unknown download error" : e.getMessage();
                    Toast.makeText(activity, "Update download failed: " + detail, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void install(Activity activity, File apk) {
        if (!apk.exists() || apk.length() < 100000L) {
            Toast.makeText(activity, "Downloaded APK was incomplete. Please retry.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", apk);
            Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            activity.startActivity(intent);
        } catch (Exception e) {
            String detail = e.getMessage() == null ? "Unknown installer error" : e.getMessage();
            Toast.makeText(activity, "Could not open installer: " + detail, Toast.LENGTH_LONG).show();
        }
    }
}
