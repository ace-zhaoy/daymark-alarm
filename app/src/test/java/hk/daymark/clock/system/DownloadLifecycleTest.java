package hk.daymark.clock.system;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

public class DownloadLifecycleTest {
    @Rule public TemporaryFolder cache = new TemporaryFolder();

    @Test
    public void cancelDuringVerificationPreventsLateInstallAndLeavesRetryInControl() {
        AtomicBoolean first = AppUpdater.beginDownload();
        assertNotNull(first);
        assertNull(AppUpdater.beginDownload());
        AppUpdater.cancelDownload(first);
        AtomicBoolean retry = AppUpdater.beginDownload();
        assertNotNull(retry);
        assertFalse(AppUpdater.completeDownload(first));
        assertTrue(AppUpdater.completeDownload(retry));
        assertFalse(AppUpdater.completeDownload(retry));
    }

    @Test
    public void cleanAbandonedDownloadsAndKeepRecentAndRequestedApks() throws Exception {
        File part = cache.newFile("old.apk.part");
        File old = cache.newFile("old.apk");
        File recent = cache.newFile("recent.apk");
        File target = cache.newFile("current.apk");
        long now = System.currentTimeMillis();
        long previousWeek = now - TimeUnit.DAYS.toMillis(8);
        assertTrue(old.setLastModified(previousWeek));
        assertTrue(target.setLastModified(previousWeek));

        AppUpdater.cleanDownloadCache(cache.getRoot(), target, now);
        assertFalse(part.exists());
        assertFalse(old.exists());
        assertTrue(target.exists());
        assertTrue(recent.exists());
    }
}
