package hk.daymark.clock;

import android.content.Context;
import android.content.ContextWrapper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import hk.daymark.clock.system.AlarmLog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AlarmLogTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void legacyLogAndNextAppendKeepOnlyTheLatest300Events() throws Exception {
        Context context = new ContextWrapper(null) {
            @Override public Context createDeviceProtectedStorageContext() { return this; }
            @Override public File getFilesDir() { return folder.getRoot(); }
        };
        File log = folder.newFile("alarm_diag.log");
        List<String> previous = new ArrayList<>();
        for (int i = 0; i <= AlarmLog.MAX_LINES; i++) previous.add("event " + i);
        Files.write(log.toPath(), previous, StandardCharsets.UTF_8);

        assertEquals(previous.subList(1, previous.size()), AlarmLog.readLines(context));
        AlarmLog.d(context, "TEST", "next event");
        List<String> stored = Files.readAllLines(log.toPath(), StandardCharsets.UTF_8);
        assertEquals(AlarmLog.MAX_LINES, stored.size());
        assertEquals("event 2", stored.get(0));
        assertTrue(stored.get(stored.size() - 1).endsWith("[TEST] next event"));
    }

    @Test
    public void formatLineAndWall() {
        ZoneId hk = ZoneId.of("Asia/Hong_Kong");
        long ms = LocalDateTime.of(2026, 12, 4, 8, 55, 1, 234_000_000)
                .atZone(hk)
                .toInstant()
                .toEpochMilli();

        assertEquals("2026-12-04 08:55:01", AlarmLog.formatWall(ms, hk));
        String line = AlarmLog.formatLine(ms, hk, "FIRE_OK", "line1\nline2\rline3");
        assertEquals("12-04 08:55:01.234 [FIRE_OK] line1 line2 line3", line);
    }

    @Test
    public void shortIdFormatsCorrectly() {
        assertEquals("-", AlarmLog.shortId(null));
        assertEquals("-", AlarmLog.shortId(""));
        assertEquals("abc", AlarmLog.shortId("abc"));
        assertEquals("12345678", AlarmLog.shortId("12345678"));
        assertEquals("12345678", AlarmLog.shortId("1234567890abcdef"));
    }

    @Test
    public void trimLinesKeepsMostRecentEntries() {
        List<String> input = Arrays.asList("a", "b", "c", "d", "e");
        assertEquals(Arrays.asList("d", "e"), AlarmLog.trimLines(input, 2));
        assertEquals(input, AlarmLog.trimLines(input, 5));
        assertEquals(input, AlarmLog.trimLines(input, 10));
        assertTrue(AlarmLog.trimLines(input, 0).isEmpty());
        assertTrue(AlarmLog.trimLines(null, 5).isEmpty());
    }
}
