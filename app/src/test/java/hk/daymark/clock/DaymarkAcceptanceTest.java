package hk.daymark.clock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.logic.IcsParser;
import hk.daymark.clock.logic.ImportDiff;
import hk.daymark.clock.logic.WorkdayMatcher;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;
import hk.daymark.clock.system.ToneHelper;

import static org.junit.Assert.*;

public class DaymarkAcceptanceTest {
    private static final DateTimeFormatter LOCAL_MIN_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private String readFixture(String path) throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("fixtures/" + path)) {
            assertNotNull("Missing fixture: " + path, in);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Test
    public void testAllFiveIcsImportFixtures() throws Exception {
        JsonObject root = JsonParser.parseString(readFixture("import_expected.json")).getAsJsonObject();
        LocalDate from = LocalDate.parse(root.get("from").getAsString());
        LocalDate to = LocalDate.parse(root.get("to").getAsString());
        JsonObject files = root.getAsJsonObject("files");

        for (Map.Entry<String, JsonElement> entry : files.entrySet()) {
            String fileName = entry.getKey();
            JsonElement expectedEl = entry.getValue();
            String icsContent = readFixture("ics/" + fileName);

            if (expectedEl.isJsonNull()) {
                try {
                    IcsParser.parse(icsContent, from, to, ZoneId.of("Asia/Shanghai"));
                    fail("Expected ParseException for corrupt sample: " + fileName);
                } catch (IcsParser.ParseException expected) {
                    // Expected!
                }
            } else {
                TreeMap<String, List<String>> actual = IcsParser.parse(icsContent, from, to, ZoneId.of("Asia/Shanghai"));
                JsonObject expectedObj = expectedEl.getAsJsonObject();
                TreeMap<String, List<String>> expected = new TreeMap<>();
                for (Map.Entry<String, JsonElement> de : expectedObj.entrySet()) {
                    List<String> titles = new ArrayList<>();
                    for (JsonElement te : de.getValue().getAsJsonArray()) {
                        titles.add(te.getAsString());
                    }
                    expected.put(de.getKey(), titles);
                }
                assertEquals("Mismatch for ICS file: " + fileName, expected, actual);
            }
        }
    }

    @Test
    public void testAllThirtyDateRuleCases() throws Exception {
        JsonObject root = JsonParser.parseString(readFixture("date_rules.json")).getAsJsonObject();
        JsonObject sourcesJson = root.getAsJsonObject("sources");

        // Build all 3 fixture sources
        Map<String, Source> fixtureSources = new HashMap<>();
        for (Map.Entry<String, JsonElement> se : sourcesJson.entrySet()) {
            String srcId = se.getKey();
            JsonObject sj = se.getValue().getAsJsonObject();
            String fileRef = sj.get("file").getAsString();
            String ics;
            if (fileRef.endsWith("hk-sc.ics")) {
                ics = readFixture("hk-sc.ics");
            } else {
                String base = fileRef.substring(fileRef.lastIndexOf('/') + 1);
                ics = readFixture("ics/" + base);
            }
            LocalDate from = LocalDate.parse(sj.get("from").getAsString());
            LocalDate to = LocalDate.parse(sj.get("to").getAsString());
            TreeMap<String, List<String>> days = IcsParser.parse(ics, from, to, ZoneId.of("Asia/Shanghai"));

            Source src = new Source();
            src.id = srcId;
            src.kind = sj.get("kind").getAsString();
            src.title = srcId;
            src.from = from.toString();
            src.to = to.toString();
            src.days = days;
            src.readTimedWorkdays = true;
            if (sj.has("years")) {
                for (JsonElement ye : sj.getAsJsonArray("years")) {
                    src.years.add(ye.getAsInt());
                }
            }
            fixtureSources.put(srcId, src);
        }

        JsonArray cases = root.getAsJsonArray("cases");
        assertEquals(30, cases.size());

        for (JsonElement ce : cases) {
            JsonObject c = ce.getAsJsonObject();
            String id = c.get("id").getAsString();
            String purpose = c.get("purpose").getAsString();
            ZoneId zone = ZoneId.of(c.get("zone").getAsString());
            Instant now = LocalDateTime.parse(c.get("now").getAsString(), LOCAL_MIN_FMT).atZone(zone).toInstant();
            LocalDate viewDate = LocalDate.parse(c.get("viewDate").getAsString());

            State state = new State();
            state.sources.putAll(fixtureSources);
            if (c.has("shared")) {
                for (JsonElement le : c.getAsJsonArray("shared")) {
                    state.shared.add(parseLeave(le.getAsJsonObject()));
                }
            }

            Alarm alarm = parseAlarm(c.getAsJsonObject("alarm"));
            if (c.has("previous") && !c.get("previous").isJsonNull()) {
                Alarm prev = parseAlarm(c.getAsJsonObject("previous"));
                alarm = DateRules.prepareSave(prev, alarm, state, now, zone);
            }

            JsonObject exp = c.getAsJsonObject("expected");
            DayEval dayEval = DateRules.evaluateDay(alarm, state, viewDate);

            // 1. ringsByRule
            assertEquals(id + " (" + purpose + ") ringsByRule",
                    exp.get("ringsByRule").getAsBoolean(), dayEval.ringsByRule);

            // 2. reasonKinds
            List<String> expKinds = new ArrayList<>();
            for (JsonElement ke : exp.getAsJsonArray("reasonKinds")) {
                expKinds.add(ke.getAsString());
            }
            List<String> actKinds = new ArrayList<>();
            for (DayEval.ReasonKind rk : dayEval.reasonKinds()) {
                actKinds.add(rk.name());
            }
            assertEquals(id + " (" + purpose + ") reasonKinds", expKinds, actKinds);

            // 3. nextLocal
            DateRules.NextOccurrence next = DateRules.nextOccurrence(alarm, state, now, zone);
            if (exp.get("nextLocal").isJsonNull()) {
                assertNull(id + " (" + purpose + ") expected null nextLocal", next);
            } else {
                assertNotNull(id + " (" + purpose + ") expected non-null nextLocal", next);
                String actNext = next.trigger.withZoneSameInstant(zone).toLocalDateTime().format(LOCAL_MIN_FMT);
                assertEquals(id + " (" + purpose + ") nextLocal",
                        exp.get("nextLocal").getAsString(), actNext);
            }

            // 4. uncovered
            assertEquals(id + " (" + purpose + ") uncovered",
                    exp.get("uncovered").getAsBoolean(), dayEval.uncovered);

            // 5. suggestedOnceDate (when present)
            if (exp.has("suggestedOnceDate") && !exp.get("suggestedOnceDate").isJsonNull()) {
                LocalDate sug = DateRules.suggestedOnceDate(alarm, state, now, zone);
                assertEquals(id + " (" + purpose + ") suggestedOnceDate",
                        exp.get("suggestedOnceDate").getAsString(), sug.toString());
            }
        }
    }

    @Test
    public void testBundledHongKongPair() throws Exception {
        String sc = readFixture("hk-sc.ics");
        String tc = readFixture("hk-tc.ics");
        Source hk = HkOfficial.buildFromIcsPair(sc, tc, new TreeSet<>(Arrays.asList(2025, 2026, 2027)), 123456L);
        assertEquals(51, hk.days.size());
        assertEquals(new TreeSet<>(Arrays.asList(2025, 2026, 2027)), hk.years);
        assertEquals("農曆年初一", HkOfficial.localizeTitle(hk, "农历年初一", true));
        assertEquals("农历年初一", HkOfficial.localizeTitle(hk, "农历年初一", false));
        assertTrue(hk.follow);
        assertTrue(hk.readTimedWorkdays);
    }

    @Test
    public void testWorkdayMatcherStrictness() {
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("补班"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("補班"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("调休上班"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("調休上班"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("春节 补班 第1天/共2天"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("春节 补班 第2天/共2天"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("国庆节、中秋节 补班 第1天/共2天"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("國慶節、中秋節 調休上班"));
        assertTrue(WorkdayMatcher.isMakeupWorkdayTitle("劳动节补班"));

        assertFalse(WorkdayMatcher.isMakeupWorkdayTitle("补班安排会议"));
        assertFalse(WorkdayMatcher.isMakeupWorkdayTitle("春节假期"));
        assertFalse(WorkdayMatcher.isMakeupWorkdayTitle("年假"));
        assertFalse(WorkdayMatcher.isMakeupWorkdayTitle("上班"));
        assertFalse(WorkdayMatcher.isMakeupWorkdayTitle("五一调休"));
    }

    @Test
    public void testSubDailyRruleRejected() {
        String bad = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:h1\r\n"
                + "DTSTART:20270101T090000\r\nRRULE:FREQ=HOURLY;COUNT=3\r\nSUMMARY:补班\r\n"
                + "END:VEVENT\r\nEND:VCALENDAR\r\n";
        try {
            IcsParser.parse(bad, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), ZoneId.of("Asia/Shanghai"));
            fail("Expected ParseException for FREQ=HOURLY");
        } catch (IcsParser.ParseException expected) {
            // OK
        }
    }

    @Test
    public void testImportDiffAndReimportPreservesOutOfRange() throws Exception {
        String ics1 = readFixture("ics/示例排班.ics");
        String ics2 = readFixture("ics/示例排班-更新.ics");
        TreeMap<String, List<String>> d1 = IcsParser.parse(ics1, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), ZoneId.of("Asia/Shanghai"));
        TreeMap<String, List<String>> d2 = IcsParser.parse(ics2, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), ZoneId.of("Asia/Shanghai"));

        Source src = new Source();
        src.days.put("2026-10-01", Collections.singletonList("旧年假期"));
        ImportDiff.applyToSource(src, "2027-01-01", "2027-12-31", d1, 1000L);
        assertTrue(src.days.containsKey("2026-10-01"));
        assertTrue(src.days.containsKey("2027-01-06"));
        assertTrue(src.readTimedWorkdays);

        ImportDiff diff = ImportDiff.compare(src, "2027-01-01", "2027-12-31", d2);
        assertEquals(0, diff.added);
        assertEquals(1, diff.removed); // 2027-01-06 removed
        assertEquals(0, diff.changed);
        assertEquals(3, diff.retained);

        ImportDiff.applyToSource(src, "2027-01-01", "2027-12-31", d2, 2000L);
        assertTrue(src.days.containsKey("2026-10-01"));
        assertFalse(src.days.containsKey("2027-01-06"));
        assertTrue(src.days.containsKey("2027-01-31"));

        // Repeat import is idempotent
        ImportDiff diffRepeat = ImportDiff.compare(src, "2027-01-01", "2027-12-31", d2);
        assertEquals(0, diffRepeat.added);
        assertEquals(0, diffRepeat.removed);
        assertEquals(0, diffRepeat.changed);
        assertEquals(3, diffRepeat.retained);
    }

    @Test
    public void testSkipNextUndoAndBootPlanSanitization() throws Exception {
        State state = new State();
        Source hk = HkOfficial.buildFromIcsPair(
                readFixture("hk-sc.ics"), readFixture("hk-tc.ics"),
                new TreeSet<>(Arrays.asList(2025, 2026, 2027)), 1000L);
        state.sources.put(Source.HK_ID, hk);

        Source custom = new Source();
        custom.id = "custom-1";
        custom.kind = Source.KIND_URL;
        custom.title = "私人排班";
        custom.location = "https://private.example/cal?token=secret";
        custom.days.put("2027-01-05", Collections.singletonList("私密休假"));
        custom.days.put("2027-01-31", Collections.singletonList("春节 补班 第1天/共2天"));
        custom.days.put("2027-02-01", Arrays.asList("私密休假", "春节 补班 第2天/共2天"));
        state.sources.put(custom.id, custom);

        Alarm a = new Alarm();
        a.id = "a1";
        a.label = "上班";
        a.hour = 7;
        a.minute = 30;
        a.mask = Alarm.MASK_WORKDAYS;
        a.sources.add(Source.HK_ID);
        a.sources.add(custom.id);
        a.leaves.add(new Leave("l1", "2027-01-07", "2027-01-07", "看医生"));
        state.alarms.add(a);

        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Instant now = LocalDateTime.of(2026, 12, 31, 20, 46).atZone(zone).toInstant();
        TicketBook book = new TicketBook();

        // Next is 2027-01-04
        assertEquals(LocalDate.of(2027, 1, 4), DateRules.nextOccurrence(a, state, now, zone).date);

        // Skip next -> skips 2027-01-04; 01-05 is holiday; next becomes 2027-01-06!
        assertTrue(DateRules.skipNext(a, state, book, now, zone));
        assertTrue(DateRules.canUndoSkip(a, book, now, zone));
        assertEquals(LocalDate.of(2027, 1, 6), DateRules.nextOccurrence(a, state, now, zone).date);

        // Undo skip -> back to 2027-01-04!
        assertTrue(DateRules.undoSkip(a, book, now, zone));
        assertFalse(DateRules.canUndoSkip(a, book, now, zone));
        assertEquals(LocalDate.of(2027, 1, 4), DateRules.nextOccurrence(a, state, now, zone).date);

        // Boot plan strips secrets and maps days to [""] (holiday) vs ["补班"] (makeup), holiday wins if mixed
        State plan = DateRules.buildBootPlan(state, now, zone);
        Source planCustom = plan.sources.get("custom-1");
        assertNotNull(planCustom);
        assertEquals("", planCustom.location);
        assertEquals("", planCustom.title);
        assertEquals(Collections.singletonList(""), planCustom.days.get("2027-01-05"));
        assertEquals(Collections.singletonList("补班"), planCustom.days.get("2027-01-31"));
        assertEquals(Collections.singletonList(""), planCustom.days.get("2027-02-01")); // holiday wins over makeup
        assertEquals("", plan.alarms.get(0).leaves.get(0).name);
    }

    @Test
    public void testStableAlarmSortingAndCrescendoCurve() {
        State st = new State();
        Alarm a1 = new Alarm(); a1.id = "first21"; a1.hour = 21; a1.minute = 0;
        Alarm a2 = new Alarm(); a2.id = "first0730"; a2.hour = 7; a2.minute = 30;
        Alarm a3 = new Alarm(); a3.id = "second0730"; a3.hour = 7; a3.minute = 30; a3.enabled = false;
        st.alarms.addAll(Arrays.asList(a1, a2, a3));

        List<Alarm> sorted = st.sortedAlarms();
        assertEquals("first0730", sorted.get(0).id);
        assertEquals("second0730", sorted.get(1).id);
        assertEquals("first21", sorted.get(2).id);

        // The preview and the full alarm start at 5% of their target gain.
        assertEquals(0.0375f, ToneHelper.crescendoGain(75, 0, 3_000, true), 0.0001f);
        assertEquals(0.75f, ToneHelper.crescendoGain(75, 3_000, 3_000, true), 0.0001f);
        assertEquals(0.0375f, ToneHelper.crescendoGain(75, 0, 15_000, true), 0.0001f);
        assertEquals((float) (0.75 * Math.sqrt(0.05)), ToneHelper.crescendoGain(75, 7_500, 15_000, true), 0.0001f);
        assertEquals(0.75f, ToneHelper.crescendoGain(75, 15_000, 15_000, true), 0.001f);
        assertEquals(0.75f, ToneHelper.crescendoGain(75, 0, 15_000, false), 0.001f);
    }

    @Test
    public void testRepeatingLabelEditDoesNotRearmToday() {
        State st = new State();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Instant now = LocalDateTime.of(2027, 1, 5, 6, 0).atZone(zone).toInstant();

        Alarm prev = new Alarm();
        prev.id = "r1";
        prev.label = "上班";
        prev.hour = 7;
        prev.minute = 30;
        prev.mask = Alarm.MASK_WORKDAYS;
        prev.history.put("2027-01-05", "fired");

        Alarm edited = prev.copy();
        edited.label = "早起上班";
        Alarm saved = DateRules.prepareSave(prev, edited, st, now, zone);

        // Today (2027-01-05) remains consumed; next is tomorrow 2027-01-06!
        assertEquals(LocalDate.of(2027, 1, 6), DateRules.nextOccurrence(saved, st, now, zone).date);
    }

    private Alarm parseAlarm(JsonObject o) {
        Alarm a = new Alarm();
        a.id = o.get("id").getAsString();
        a.label = o.get("label").getAsString();
        a.date = o.get("date").getAsString();
        a.hour = o.get("hour").getAsInt();
        a.minute = o.get("minute").getAsInt();
        a.mask = o.get("mask").getAsInt();
        a.enabled = o.get("enabled").getAsBoolean();
        a.volume = o.get("volume").getAsInt();
        a.snooze = o.get("snooze").getAsInt();
        a.vibrate = o.get("vibrate").getAsBoolean();
        for (JsonElement se : o.getAsJsonArray("sources")) {
            a.sources.add(se.getAsString());
        }
        for (JsonElement le : o.getAsJsonArray("leaves")) {
            a.leaves.add(parseLeave(le.getAsJsonObject()));
        }
        JsonObject ov = o.getAsJsonObject("overrides");
        for (Map.Entry<String, JsonElement> e : ov.entrySet()) {
            a.overrides.put(e.getKey(), e.getValue().getAsBoolean());
        }
        JsonObject hist = o.getAsJsonObject("history");
        for (Map.Entry<String, JsonElement> e : hist.entrySet()) {
            a.history.put(e.getKey(), e.getValue().getAsString());
        }
        return a;
    }

    private Leave parseLeave(JsonObject o) {
        return new Leave(
                o.has("id") ? o.get("id").getAsString() : null,
                o.get("from").getAsString(),
                o.get("to").getAsString(),
                o.has("name") ? o.get("name").getAsString() : ""
        );
    }
}
