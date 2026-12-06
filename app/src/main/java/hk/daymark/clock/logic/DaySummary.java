package hk.daymark.clock.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

/** Upcoming alarm counts for a local calendar date. A snooze counts its alarm once. */
public final class DaySummary {
    public int ringing;
    public int skipped;
    public int ended;
    public final Map<String, Instant> naps = new HashMap<>();

    public static DaySummary forDate(State state, TicketBook book, LocalDate date, Instant now, ZoneId zone) {
        DaySummary result = new DaySummary();
        if (book != null) {
            for (Ticket t : book.pending.values()) {
                Instant due = Instant.ofEpochMilli(t.due);
                if (t.nap && due.isAfter(now) && due.atZone(zone).toLocalDate().equals(date)) {
                    result.naps.merge(t.alarm, due, (a, b) -> a.isBefore(b) ? a : b);
                }
            }
        }
        String key = date.toString();
        for (Alarm a : state.alarms) {
            if (!a.enabled) continue;
            if (result.naps.containsKey(a.id)) {
                result.ringing++;
                continue;
            }
            DayEval eval = DateRules.evaluateDay(a, state, date);
            boolean scheduled = eval.ringsByRule || DateRules.isScheduledSkip(a, state, date, eval);
            if (DateRules.isConsumed(a, key)) result.ended++;
            else if (scheduled) {
                if (!DateRules.triggerTime(a, date, zone).toInstant().isAfter(now)) result.ended++;
                else if (eval.ringsByRule) result.ringing++;
                else result.skipped++;
            }
        }
        return result;
    }
}
