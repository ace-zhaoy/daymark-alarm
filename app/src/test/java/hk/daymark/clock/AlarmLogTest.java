package hk.daymark.clock;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import hk.daymark.clock.system.AlarmLog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AlarmLogTest {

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
