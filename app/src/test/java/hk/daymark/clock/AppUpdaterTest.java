package hk.daymark.clock;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import hk.daymark.clock.model.UpdateInfo;
import hk.daymark.clock.system.AppUpdater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AppUpdaterTest {

    @Test
    public void parseAndValidateManifest() {
        String json = "{"
                + "\"versionCode\": 16,"
                + "\"versionName\": \"1.0.15\","
                + "\"minSdk\": 26,"
                + "\"sizeBytes\": 471040,"
                + "\"sha256\": \"abcd1234\","
                + "\"apkUrl\": \"https://daymark.zhaoy.uk/releases/daymark-1.0.15-direct-release.apk\","
                + "\"notes\": \"简体说明\","
                + "\"notesHant\": \"繁體說明\""
                + "}";
        UpdateInfo info = AppUpdater.parseManifest(json);
        assertNotNull(info);
        assertEquals(16, info.versionCode);
        assertEquals("1.0.15", info.versionName);
        assertEquals("简体说明", info.localizedNotes(false));
        assertEquals("繁體說明", info.localizedNotes(true));

        assertTrue(AppUpdater.hasUpdate(info, 15, 33));
        assertFalse(AppUpdater.hasUpdate(info, 16, 33));
        assertFalse(AppUpdater.hasUpdate(info, 17, 33));
        assertFalse(AppUpdater.hasUpdate(info, 15, 25));

        info.apkUrl = "http://daymark.zhaoy.uk/releases/daymark.apk";
        assertFalse(AppUpdater.hasUpdate(info, 15, 33));

        assertNull(AppUpdater.parseManifest("{not-json"));
        assertNull(AppUpdater.parseManifest(""));
    }

    @Test
    public void sha256VerificationWorks() throws Exception {
        File tmp = File.createTempFile("daymark-upd", ".apk");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write("hello-daymark".getBytes(StandardCharsets.UTF_8));
            }
            String hex = AppUpdater.sha256Hex(tmp);
            assertEquals(64, hex.length());
            assertTrue(AppUpdater.verifySha256(tmp, hex));
            assertTrue(AppUpdater.verifySha256(tmp, hex.toUpperCase()));
            assertFalse(AppUpdater.verifySha256(tmp, "0000000000000000000000000000000000000000000000000000000000000000"));
        } finally {
            tmp.delete();
        }
    }
}
