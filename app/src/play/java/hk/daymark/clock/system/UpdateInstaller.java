package hk.daymark.clock.system;

import android.app.Activity;

import java.io.File;

/**
 * Play-channel no-op installer stub without REQUEST_INSTALL_PACKAGES or FileProvider.
 */
public final class UpdateInstaller {
    private UpdateInstaller() {
    }

    static boolean isPending(File file) { return false; }

    public static boolean installOrRequestPermission(Activity activity, File apkFile) {
        return false;
    }

    public static void resumePendingInstallIfAllowed(Activity activity) {
    }
}
