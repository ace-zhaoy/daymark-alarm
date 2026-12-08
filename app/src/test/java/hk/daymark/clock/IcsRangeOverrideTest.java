package hk.daymark.clock;

import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

import hk.daymark.clock.logic.IcsParser;

import static org.junit.Assert.assertEquals;

public class IcsRangeOverrideTest {

    @Test
    public void longRunningDailySeriesExpandsTheSelectedWindowWithoutRestartingItsCount() throws Exception {
        String daily = "DTSTART;VALUE=DATE:19900101\nRRULE:FREQ=DAILY\nSUMMARY:Leave";
        assertEquals(8, parse("2026-12-08", daily).size());
        assertEquals(0, parse("2026-12-08", daily.replace("FREQ=DAILY", "FREQ=DAILY;COUNT=30")).size());
    }

    private static final String MASTER = "DTSTART;VALUE=DATE:20261207\nRRULE:FREQ=WEEKLY;COUNT=4\nSUMMARY:Leave";
    private static final String RANGE = "RECURRENCE-ID;VALUE=DATE;RANGE=THISANDFUTURE:";

    private TreeMap<String, List<String>> parse(String end, String... events) throws IcsParser.ParseException {
        return parseInZone(ZoneId.of("Asia/Hong_Kong"), end, events);
    }

    private TreeMap<String, List<String>> parseInZone(ZoneId zone, String end, String... events) throws IcsParser.ParseException {
        StringBuilder data = new StringBuilder("BEGIN:VCALENDAR\nVERSION:2.0\nPRODID:-//Daymark//EN\n");
        for (String event : events) {
            data.append("BEGIN:VEVENT\nUID:series\nDTSTAMP:20261101T000000Z\n")
                    .append(event).append("\nEND:VEVENT\n");
        }
        return IcsParser.parse(data.append("END:VCALENDAR\n").toString(), LocalDate.parse("2026-12-01"),
                LocalDate.parse(end), zone);
    }

    @Test
    public void rangeWithoutItsOwnRuleShiftsAllRemainingInstances() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER,
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261215");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-15", "2026-12-22", "2026-12-29")), dates.keySet());
        assertEquals(Arrays.asList("Leave"), dates.get("2026-12-29"));
    }

    @Test
    public void rangesUseOriginalIdsForExclusionsSingleEditsAndLaterChanges() throws Exception {
        TreeMap<String, List<String>> dates = parse("2027-01-31",
                MASTER + "\nEXDATE;VALUE=DATE:20261221\nRDATE;VALUE=DATE:20270104,20270111,20270118",
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261215\nSUMMARY:Shifted",
                "RECURRENCE-ID;VALUE=DATE:20261228\nDTSTART;VALUE=DATE:20261230\nSUMMARY:Single",
                RANGE + "20270104\nDTSTART;VALUE=DATE:20270107\nSEQUENCE:2\nSUMMARY:Later",
                RANGE + "20270104\nDTSTART;VALUE=DATE:20270105\nSEQUENCE:1",
                RANGE + "20270118\nSTATUS:CANCELLED");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-15", "2026-12-30",
                "2027-01-07", "2027-01-14")), dates.keySet());
        assertEquals(Arrays.asList("Single"), dates.get("2026-12-30"));
        assertEquals(Arrays.asList("Later"), dates.get("2027-01-14"));
    }

    @Test
    public void backwardsMoveIncludesOriginalsBeyondWindowAndInheritsDuration() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31",
                "DTSTART;VALUE=DATE:20270104\nDURATION:P2D\nRRULE:FREQ=WEEKLY;COUNT=2\nSUMMARY:Leave",
                RANGE + "20270104\nDTSTART;VALUE=DATE:20261223");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-23", "2026-12-24", "2026-12-30", "2026-12-31")), dates.keySet());
    }

    @Test
    public void timedRangeCanCrossMidnightAndChangeAnIgnoredMeetingIntoAMakeupDay() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31",
                "DTSTART;TZID=Asia/Hong_Kong:20261207T233000\nRRULE:FREQ=WEEKLY;COUNT=3\nSUMMARY:Meeting",
                "RECURRENCE-ID;RANGE=THISANDFUTURE:20261214T153000Z\n"
                        + "DTSTART;TZID=Asia/Hong_Kong:20261215T003000\nSUMMARY:补班");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-15", "2026-12-22")), dates.keySet());
    }

    @Test
    public void detachedDateListsModifyTheInheritedWeeklySet() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER,
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261215"
                        + "\nEXDATE;VALUE=DATE:20261222\nRDATE;VALUE=DATE:20261219");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-15", "2026-12-19", "2026-12-29")), dates.keySet());
    }

    @Test
    public void explicitReplacementRuleStillEndsAtNextRange() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER,
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261215\nRRULE:FREQ=DAILY;COUNT=12",
                RANGE + "20261221\nSTATUS:CANCELLED");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-15", "2026-12-16", "2026-12-17",
                "2026-12-18", "2026-12-19", "2026-12-20")), dates.keySet());
    }

    @Test
    public void singleEditAtTheRangeAnchorDoesNotUndoFutureEdits() throws Exception {
        String range = RANGE + "20261214\nDTSTART;VALUE=DATE:20261215\nSEQUENCE:1";
        String single = "RECURRENCE-ID;VALUE=DATE:20261214\nDTSTART;VALUE=DATE:20261217\nSEQUENCE:2";
        String stale = "RECURRENCE-ID;VALUE=DATE:20261214\nSTATUS:CANCELLED\nSEQUENCE:0";
        TreeSet<String> expected = new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-17", "2026-12-22", "2026-12-29"));
        assertEquals(expected, parse("2026-12-31", MASTER, single, range, stale).keySet());
        assertEquals(expected, parse("2026-12-31", MASTER, stale, range, single).keySet());
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-22", "2026-12-29")),
                parse("2026-12-31", MASTER, range, "RECURRENCE-ID;VALUE=DATE:20261214\nSTATUS:CANCELLED\nSEQUENCE:2").keySet());
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-15", "2026-12-22", "2026-12-29")),
                parse("2026-12-31", MASTER, range, stale).keySet());
    }

    @Test
    public void timedOverridesOfMultidayLeaveOnlyEmitTheirStartDay() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER + "\nDURATION:P3D",
                "RECURRENCE-ID;VALUE=DATE:20261214\nDTSTART:20261215T090000\nSUMMARY:补班",
                RANGE + "20261221\nDTSTART:20261222T090000\nSUMMARY:补班");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-08", "2026-12-09",
                "2026-12-15", "2026-12-22", "2026-12-29")), dates.keySet());
    }

    @Test
    public void explicitRdatesUseTheirWrittenStartsEvenWhenMasterExcludedTheShiftedInstance() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER + "\nEXDATE;VALUE=DATE:20261221",
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261215\nRDATE;VALUE=DATE:20261214,20261222,20261223"
                        + "\nEXDATE;VALUE=DATE:20261223");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-14", "2026-12-15", "2026-12-22", "2026-12-29")),
                dates.keySet());
    }

    @Test
    public void replacementDatesCanBeCancelledByTheirOwnIdAndTheAnchorByItsOriginalId() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER,
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261215\nRRULE:FREQ=DAILY;COUNT=4",
                "RECURRENCE-ID;VALUE=DATE:20261214\nSTATUS:CANCELLED\nSEQUENCE:2",
                "RECURRENCE-ID;VALUE=DATE:20261217\nSTATUS:CANCELLED");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-16", "2026-12-18")), dates.keySet());
    }

    @Test
    public void aLaterCancellationUsesTheOriginalIdForInheritedOccurrences() throws Exception {
        TreeMap<String, List<String>> dates = parse("2026-12-31", MASTER,
                RANGE + "20261214\nDTSTART;VALUE=DATE:20261222", RANGE + "20261221\nSTATUS:CANCELLED");
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-22")), dates.keySet());
    }

    @Test
    public void emptyRangeRuleInheritsTheMasterRule() throws Exception {
        assertEquals(parse("2026-12-31", MASTER, RANGE + "20261214\nDTSTART;VALUE=DATE:20261215"),
                parse("2026-12-31", MASTER, RANGE + "20261214\nDTSTART;VALUE=DATE:20261215\nRRULE:  "));
    }

    @Test
    public void localTimeRescheduleAcrossDstKeepsLaterMakeupDaysOnTheirLocalDates() throws Exception {
        TreeMap<String, List<String>> dates = parse("2027-03-30",
                "DTSTART;TZID=America/New_York:20270313T003000\nRRULE:FREQ=WEEKLY;COUNT=3\nSUMMARY:补班",
                "RECURRENCE-ID;RANGE=THISANDFUTURE:20270313T053000Z\nDTSTART;TZID=America/New_York:20270315T003000");
        assertEquals(new TreeSet<>(Arrays.asList("2027-03-15", "2027-03-22", "2027-03-29")), dates.keySet());
    }

    @Test
    public void utcSeriesUseAnAbsoluteShiftAcrossDstInTheirDisplayZone() throws Exception {
        TreeMap<String, List<String>> dates = parseInZone(ZoneId.of("America/New_York"), "2027-03-30",
                "DTSTART:20270313T053000Z\nRRULE:FREQ=WEEKLY;COUNT=3\nSUMMARY:补班",
                "RECURRENCE-ID;RANGE=THISANDFUTURE:20270313T053000Z\nDTSTART:20270315T033000Z");
        assertEquals(new TreeSet<>(Arrays.asList("2027-03-14", "2027-03-21", "2027-03-28")), dates.keySet());
    }

    @Test
    public void timedExdateInAnAllDayFeedUsesTheCalendarDateOnlyForAllDayEvents() throws Exception {
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-07", "2026-12-21", "2026-12-28")),
                parse("2026-12-31", MASTER + "\nEXDATE:20261213T233000Z").keySet());
        assertEquals(new TreeSet<>(Arrays.asList("2026-12-14")),
                parse("2026-12-31", "DTSTART:20261214T090000\nSUMMARY:补班\nEXDATE:20261214T100000").keySet());
    }
}
