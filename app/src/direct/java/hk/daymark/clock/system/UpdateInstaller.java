package hk.daymark.clock.system;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;

import hk.daymark.clock.R;

/**
 * Direct-channel package installer using FileProvider + REQUEST_INSTALL_PACKAGES.
 */
public final class UpdateInstaller {
    private static volatile File pendingInstallFile;

    private UpdateInstaller() {
    }

    static boolean isPending(File file) { return file.equals(pendingInstallFile); }

    public static boolean installOrRequestPermission(Activity activity, File apkFile) {
        if (activity == null || apkFile == null || !apkFile.exists()) return false;
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            pendingInstallFile = apkFile;
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.update_perm_title)
                        .setMessage(R.string.update_perm_hint)
                        .setPositiveButton(R.string.update_perm_go, (d, w) -> {
                            Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            try {
                                activity.startActivity(permIntent);
                            } catch (Exception ignored) {
                            }
                        })
                        .setNegativeButton(R.string.cancel, (d, w) -> pendingInstallFile = null)
                        .show();
            }
            return false;
        }
        pendingInstallFile = null;
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(intent);
        return true;
    }

    public static void resumePendingInstallIfAllowed(Activity activity) {
        File file = pendingInstallFile;
        if (activity == null || file == null || !file.exists()) return;
        if (Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls()) {
            pendingInstallFile = null;
            installOrRequestPermission(activity, file);
        }
    }
}
