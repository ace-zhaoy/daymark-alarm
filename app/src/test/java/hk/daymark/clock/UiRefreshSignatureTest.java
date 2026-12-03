package hk.daymark.clock;

import org.junit.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.TicketBook;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class UiRefreshSignatureTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private State sampleState() {
        State st = new State();
        Alarm a = new Alarm();
        a.id = "work1";
        a.label = "上班";
        a.hour = 7;
        a.minute = 30;
        a.mask = 127;
        a.enabled = true;
        st.alarms.add(a);
        st.normalize();
        return st;
    }

    @Test
    public void normalMinuteTickDoesNotChangeSignature() {
        State st = sampleState();
        TicketBook book = new TicketBook();
        Instant t1 = ZonedDateTime.of(2026, 12, 4, 2, 51, 0, 0, ZONE).toInstant();
        Instant t2 = ZonedDateTime.of(2026, 12, 4, 2, 52, 0, 0, ZONE).toInstant();

        for (int tab = 0; tab <= 3; tab++) {
            String s1 = DateRules.rootDisplaySignature(tab, st, book, 10L, true, t1, ZONE);
            String s2 = DateRules.rootDisplaySignature(tab, st, book, 10L, true, t2, ZONE);
            assertEquals("Tab " + tab + " should not rebuild on ordinary minute tick", s1, s2);
        }
    }

    @Test
    public void alarmMinuteBoundaryChangesAlarmsAndCalendarOnly() {
        State st = sampleState();
        TicketBook book = new TicketBook();
        Instant before = ZonedDateTime.of(2026, 12, 4, 7, 29, 0, 0, ZONE).toInstant();
        Instant atBoundary = ZonedDateTime.of(2026, 12, 4, 7, 30, 0, 0, ZONE).toInstant();

        assertNotEquals(
                DateRules.rootDisplaySignature(0, st, book, 10L, true, before, ZONE),
                DateRules.rootDisplaySignature(0, st, book, 10L, true, atBoundary, ZONE)
        );
        assertNotEquals(
                DateRules.rootDisplaySignature(1, st, book, 10L, true, before, ZONE),
                DateRules.rootDisplaySignature(1, st, book, 10L, true, atBoundary, ZONE)
        );
        assertEquals(
                DateRules.rootDisplaySignature(2, st, book, 10L, true, before, ZONE),
                DateRules.rootDisplaySignature(2, st, book, 10L, true, atBoundary, ZONE)
        );
        assertEquals(
                DateRules.rootDisplaySignature(3, st, book, 10L, true, before, ZONE),
                DateRules.rootDisplaySignature(3, st, book, 10L, true, atBoundary, ZONE)
        );
    }

    @Test
    public void midnightRolloverChangesAllTabs() {
        State st = sampleState();
        TicketBook book = new TicketBook();
        Instant beforeMidnight = ZonedDateTime.of(2026, 12, 4, 23, 59, 0, 0, ZONE).toInstant();
        Instant afterMidnight = ZonedDateTime.of(2026, 12, 5, 0, 0, 0, 0, ZONE).toInstant();

        for (int tab = 0; tab <= 3; tab++) {
            assertNotEquals("Tab " + tab + " must refresh at midnight rollover",
                    DateRules.rootDisplaySignature(tab, st, book, 10L, true, beforeMidnight, ZONE),
                    DateRules.rootDisplaySignature(tab, st, book, 10L, true, afterMidnight, ZONE));
        }
    }

    @Test
    public void stateVersionBumpChangesSignature() {
        State st = sampleState();
        TicketBook book = new TicketBook();
        Instant now = ZonedDateTime.of(2026, 12, 4, 2, 51, 0, 0, ZONE).toInstant();

        for (int tab = 0; tab <= 3; tab++) {
            assertNotEquals(
                    DateRules.rootDisplaySignature(tab, st, book, 10L, true, now, ZONE),
                    DateRules.rootDisplaySignature(tab, st, book, 11L, true, now, ZONE)
            );
        }
    }
}
