package hk.daymark.clock.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

/** Compare the draft with the schedule without this leave. Existing exclusions never count twice. */
public final class LeaveImpact {
    public static final class Row {
        public final Alarm alarm;
        public int skipped;
        public int ringing;
        public DateRules.NextOccurrence recovery;

        Row(Alarm alarm) {
            this.alarm = alarm;
        }
    }

    public final List<Row> rows = new ArrayList<>();
    public int total;

    public static LeaveImpact calculate(State state, TicketBook book, Leave draft, Alarm editorAlarm, boolean shared,
                                        Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalDate from = LocalDate.parse(draft.from);
        LocalDate to = LocalDate.parse(draft.to);
        if (from.isBefore(today)) from = today;
        State baseline = new State();
        baseline.sources = state.sources;
        for (Leave l : state.shared) {
            if (!shared || !draft.id.equals(l.id)) baseline.shared.add(l);
        }
        if (shared) baseline.alarms.addAll(state.alarms);
        if (editorAlarm != null) {
            baseline.alarms.removeIf(a -> editorAlarm.id.equals(a.id));
            Alarm editing = editorAlarm.copy();
            if (!shared) editing.leaves.removeIf(l -> draft.id.equals(l.id));
            baseline.alarms.add(editing);
        }
        LeaveImpact result = new LeaveImpact();
        for (Alarm a : baseline.sortedAlarms()) {
            if (!a.enabled) continue;
            Row row = new Row(a);
            boolean applies = !shared || draft.appliesTo(a);
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                if (Thread.currentThread().isInterrupted()) throw new CancellationException();
                String day = d.toString();
                if (DateRules.isConsumed(a, day) || !DateRules.triggerTime(a, d, zone).toInstant().isAfter(now)
                        || !DateRules.evaluateDay(a, baseline, d).ringsByRule) continue;
                // An explicit "这天加响" remains stronger than leave.
                if (applies && !Boolean.TRUE.equals(a.overrides.get(day))) row.skipped++;
                else row.ringing++;
            }
            for (Ticket nap : book.pending.values()) {
                if (!nap.nap || nap.due <= now.toEpochMilli() || !a.id.equals(nap.alarm) || nap.scheduleVersion != a.scheduleVersion) continue;
                LocalDate businessDay = LocalDate.parse(nap.date);
                if (!DateRules.evaluateDay(a, baseline, businessDay).ringsByRule) continue;
                if (applies && draft.contains(businessDay) && !Boolean.TRUE.equals(a.overrides.get(nap.date))) row.skipped++;
                else if (draft.contains(Instant.ofEpochMilli(nap.due).atZone(zone).toLocalDate())) row.ringing++;
            }
            if (row.skipped > 0) row.recovery = DateRules.nextAfterDay(a, baseline, to, zone);
            result.total += row.skipped;
            result.rows.add(row);
        }
        return result;
    }
}
