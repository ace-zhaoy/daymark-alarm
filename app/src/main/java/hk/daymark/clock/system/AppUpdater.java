package hk.daymark.clock.system;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.gson.Gson;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import hk.daymark.clock.BuildConfig;
import hk.daymark.clock.R;
import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.model.UpdateInfo;
import hk.daymark.clock.ui.Ui;

/**
 * Cold-start & manual update checker with HTTPS-only download and SHA-256 verification.
 */
public final class AppUpdater {
    private static final int MANIFEST_CONNECT_MS = 8_000;
    private static final int MANIFEST_READ_MS = 12_000;
    private static final int MANIFEST_MAX_BYTES = 256 * 1024;
    private static final int APK_CONNECT_MS = 15_000;
    private static final int APK_READ_MS = 30_000;
    private static final long APK_MAX_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_REDIRECTS = 4;

    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Gson GSON = new Gson();
    private static final AtomicBoolean COLD_START_CHECKED = new AtomicBoolean(false);
    private static final AtomicBoolean MANUAL_BUSY = new AtomicBoolean(false);
    private static final AtomicReference<AtomicBoolean> ACTIVE_DOWNLOAD = new AtomicReference<>();
    private static final Set<File> ACTIVE_PARTS = ConcurrentHashMap.newKeySet();

    private AppUpdater() {
    }

    public static UpdateInfo parseManifest(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            UpdateInfo info = GSON.fromJson(json, UpdateInfo.class);
            return info != null && hasValidSha256(info.sha256) ? info : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean hasUpdate(UpdateInfo info, int currentVersionCode, int deviceSdk) {
        if (info == null) return false;
        if (info.versionCode <= currentVersionCode) return false;
        if (info.minSdk > 0 && deviceSdk < info.minSdk) return false;
        if (info.versionName == null || info.versionName.trim().isEmpty()) return false;
        if (info.apkUrl == null || !info.apkUrl.trim().toLowerCase(Locale.US).startsWith("https://")) {
            return false;
        }
        return hasValidSha256(info.sha256);
    }

    private static boolean hasValidSha256(String digest) {
        return digest != null && SHA256_HEX.matcher(digest.trim()).matches();
    }

    public static String sha256Hex(File file) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException("Missing file");
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            try (InputStream in = new FileInputStream(file)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    md.update(buf, 0, n);
                }
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    public static boolean verifySha256(File file, String expectedHex) throws IOException {
        if (file == null || !file.isFile()) return false;
        if (!hasValidSha256(expectedHex)) return false;
        String actual = sha256Hex(file);
        return actual.equalsIgnoreCase(expectedHex.trim());
    }

    public static String formatBytes(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024L * 1024L) {
            long kb = Math.max(1L, Math.round(bytes / 1024.0));
            return kb + " KB";
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    public static void checkOnColdStart(Activity activity) {
        if (!BuildConfig.ENABLE_IN_APP_UPDATE || activity == null) return;
        String manifestUrl = BuildConfig.UPDATE_MANIFEST_URL;
        if (manifestUrl == null || manifestUrl.trim().isEmpty()) return;
        if (!COLD_START_CHECKED.compareAndSet(false, true)) return;

        new Thread(() -> {
            try {
                UpdateInfo info = fetchManifest(manifestUrl);
                if (!hasUpdate(info, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)) return;
                if (info.versionCode == Prefs.getIgnoredUpdateVersion(activity)) return;
                postUi(activity, () -> showUpdateDialog(activity, info, false));
            } catch (Exception ignored) {
                // Silent failure on cold start
            }
        }, "daymark-update-cold").start();
    }

    public static void checkManually(Activity activity) {
        if (!BuildConfig.ENABLE_IN_APP_UPDATE || activity == null) return;
        String manifestUrl = BuildConfig.UPDATE_MANIFEST_URL;
        if (manifestUrl == null || manifestUrl.trim().isEmpty()) return;
        if (!MANUAL_BUSY.compareAndSet(false, true)) return;

        Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                UpdateInfo info = fetchManifest(manifestUrl);
                if (info == null) {
                    postUi(activity, () -> Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_SHORT).show());
                    return;
                }
                if (hasUpdate(info, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)) {
                    postUi(activity, () -> showUpdateDialog(activity, info, true));
                } else {
                    postUi(activity, () -> Toast.makeText(
                            activity,
                            activity.getString(R.string.update_latest, BuildConfig.VERSION_NAME),
                            Toast.LENGTH_SHORT
                    ).show());
                }
            } catch (Exception e) {
                postUi(activity, () -> Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_SHORT).show());
            } finally {
                MANUAL_BUSY.set(false);
            }
        }, "daymark-update-manual").start();
    }

    public static void resumePendingInstallIfAllowed(Activity activity) {
        if (!BuildConfig.ENABLE_IN_APP_UPDATE || activity == null) return;
        UpdateInstaller.resumePendingInstallIfAllowed(activity);
    }

    private static UpdateInfo fetchManifest(String manifestUrl) throws IOException {
        HttpURLConnection conn = openHttps(manifestUrl, MANIFEST_CONNECT_MS, MANIFEST_READ_MS, true);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            try (InputStream in = conn.getInputStream()) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MANIFEST_MAX_BYTES) {
                        throw new IOException("Manifest too large");
                    }
                    baos.write(buf, 0, n);
                }
            }
            return parseManifest(baos.toString(StandardCharsets.UTF_8.name()));
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openHttps(String initialUrl, int connectMs, int readMs, boolean noCache) throws IOException {
        String current = initialUrl;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (current == null || !current.toLowerCase(Locale.US).startsWith("https://")) {
                throw new IOException("HTTPS required");
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestProperty("User-Agent", "Daymark/" + BuildConfig.VERSION_NAME + " Android");
            if (noCache) {
                conn.setUseCaches(false);
                conn.setRequestProperty("Cache-Control", "no-cache");
            }
            int status = conn.getResponseCode();
            if (status == HttpURLConnection.HTTP_MOVED_PERM
                    || status == HttpURLConnection.HTTP_MOVED_TEMP
                    || status == HttpURLConnection.HTTP_SEE_OTHER
                    || status == 307
                    || status == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("Empty redirect");
                }
                current = new URL(new URL(current), loc.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static void showUpdateDialog(Activity activity, UpdateInfo info, boolean manual) {
        if (!isAlive(activity)) return;
        boolean tc = Prefs.isTraditionalChinese(activity);
        StringBuilder msg = new StringBuilder();
        if (info.sizeBytes > 0) {
            msg.append(activity.getString(R.string.update_size, formatBytes(info.sizeBytes)));
        }
        String notes = info.localizedNotes(tc);
        if (!notes.isEmpty()) {
            if (msg.length() > 0) msg.append("\n\n");
            msg.append(notes);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_found_title, info.versionName))
                .setMessage(msg.toString())
                .setPositiveButton(R.string.update_now, (d, w) -> startInAppDownload(activity, info))
                .setNegativeButton(R.string.update_later, null);

        if (!manual) {
            builder.setNeutralButton(R.string.update_ignore, (d, w) ->
                    Prefs.setIgnoredUpdateVersion(activity, info.versionCode));
        }
        builder.show();
    }

    static AtomicBoolean beginDownload() {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        return ACTIVE_DOWNLOAD.compareAndSet(null, cancelled) ? cancelled : null;
    }

    static void cancelDownload(AtomicBoolean cancelled) {
        cancelled.set(true);
        ACTIVE_DOWNLOAD.compareAndSet(cancelled, null);
    }

    static boolean completeDownload(AtomicBoolean cancelled) {
        return ACTIVE_DOWNLOAD.compareAndSet(cancelled, null) && !cancelled.get();
    }

    private static boolean claimCompletion(Activity activity, AlertDialog dialog, AtomicBoolean cancelled) {
        boolean current = completeDownload(cancelled);
        if (!isAlive(activity)) return false;
        dismissQuietly(dialog);
        return current;
    }

    private static void finishDownload(Activity activity, AlertDialog dialog, AtomicBoolean cancelled, Runnable action) {
        activity.runOnUiThread(() -> {
            if (claimCompletion(activity, dialog, cancelled)) action.run();
        });
    }

    static void cleanDownloadCache(File dir, File target, long now) {
        File[] entries = dir.listFiles();
        if (entries == null) return;
        long cutoff = now - TimeUnit.DAYS.toMillis(7);
        for (File file : entries) {
            if (file.equals(target) || ACTIVE_PARTS.contains(file) || UpdateInstaller.isPending(file)) continue;
            String name = file.getName();
            if (name.endsWith(".part") || (name.endsWith(".apk") && file.lastModified() < cutoff)) file.delete();
        }
    }

    private static void startInAppDownload(Activity activity, UpdateInfo info) {
        if (!isAlive(activity)) return;
        AtomicBoolean cancelled = beginDownload();
        if (cancelled == null) return;

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(activity, 20);
        box.setPadding(pad, Ui.dp(activity, 12), pad, Ui.dp(activity, 8));

        TextView statusTv = new TextView(activity);
        statusTv.setText(activity.getString(R.string.update_downloading, 0));
        statusTv.setTextSize(14);
        box.addView(statusTv);

        ProgressBar pb = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setIndeterminate(info.sizeBytes <= 0);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(activity, 12);
        box.addView(pb, plp);

        AlertDialog progressDlg = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_found_title, info.versionName))
                .setView(box)
                .setCancelable(false)
                .setNegativeButton(R.string.cancel, (d, w) -> {
                    cancelDownload(cancelled);
                })
                .create();
        progressDlg.show();

        new Thread(() -> {
            File dir = new File(activity.getCacheDir(), "updates");
            dir.mkdirs();
            String name = "daymark-" + info.versionCode + "-" + UUID.randomUUID();
            File partFile = new File(dir, name + ".apk.part");
            File finalFile = new File(dir, "daymark-" + info.versionCode + "-" + info.sha256.trim().toLowerCase(Locale.ROOT) + ".apk");
            ACTIVE_PARTS.add(partFile);
            cleanDownloadCache(dir, finalFile, System.currentTimeMillis());

            HttpURLConnection conn = null;
            try {
                conn = openHttps(info.apkUrl, APK_CONNECT_MS, APK_READ_MS, false);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                long contentLen = conn.getContentLengthLong();
                long totalExpected = contentLen > 0 ? contentLen : info.sizeBytes;
                if (totalExpected > APK_MAX_BYTES) {
                    throw new IOException("APK exceeds size limit");
                }

                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(partFile)) {
                    byte[] buf = new byte[16384];
                    long downloaded = 0;
                    int lastPct = -1;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled.get()) {
                            partFile.delete();
                            return;
                        }
                        downloaded += n;
                        if (downloaded > APK_MAX_BYTES) {
                            throw new IOException("APK exceeds size limit");
                        }
                        out.write(buf, 0, n);
                        if (totalExpected > 0) {
                            int pct = (int) Math.min(100L, (downloaded * 100L) / totalExpected);
                            if (pct != lastPct) {
                                lastPct = pct;
                                long dlSnap = downloaded;
                                postUi(activity, () -> {
                                    pb.setIndeterminate(false);
                                    pb.setProgress(pct);
                                    statusTv.setText(activity.getString(R.string.update_downloading, pct)
                                            + " (" + formatBytes(dlSnap) + ")");
                                });
                            }
                        }
                    }
                }

                if (cancelled.get()) {
                    partFile.delete();
                    return;
                }

                postUi(activity, () -> {
                    pb.setIndeterminate(true);
                    statusTv.setText(R.string.update_verifying);
                });

                if (!verifySha256(partFile, info.sha256)) {
                    finishDownload(activity, progressDlg, cancelled,
                            () -> showFailedDialog(activity, info, activity.getString(R.string.update_verify_failed)));
                    return;
                }
                if (cancelled.get()) return;
                Files.move(partFile.toPath(), finalFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                activity.runOnUiThread(() -> {
                    if (claimCompletion(activity, progressDlg, cancelled)) {
                        UpdateInstaller.installOrRequestPermission(activity, finalFile);
                    }
                });
            } catch (Exception e) {
                finishDownload(activity, progressDlg, cancelled,
                        () -> showFailedDialog(activity, info, activity.getString(R.string.update_download_failed)));
            } finally {
                partFile.delete();
                ACTIVE_PARTS.remove(partFile);
                if (conn != null) conn.disconnect();
            }
        }, "daymark-update-dl").start();
    }

    private static void showFailedDialog(Activity activity, UpdateInfo info, String message) {
        if (!isAlive(activity)) return;
        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_found_title, info.versionName))
                .setMessage(message)
                .setPositiveButton(R.string.update_open_browser, (d, w) -> {
                    String target = (info.apkUrl != null && info.apkUrl.startsWith("https://"))
                            ? info.apkUrl
                            : info.releaseUrl;
                    if (target != null && !target.isEmpty()) {
                        try {
                            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
                        } catch (Exception ignored) {
                        }
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void dismissQuietly(AlertDialog dlg) {
        try {
            if (dlg != null && dlg.isShowing()) dlg.dismiss();
        } catch (Exception ignored) {
        }
    }

    private static boolean isAlive(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static void postUi(Activity activity, Runnable action) {
        if (!isAlive(activity)) return;
        activity.runOnUiThread(() -> {
            if (isAlive(activity)) action.run();
        });
    }
}
