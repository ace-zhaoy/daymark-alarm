package hk.daymark.clock.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.DayEval.Reason;
import hk.daymark.clock.model.DayEval.ReasonKind;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

public final class DateRules {
    private static final int MAX_SEARCH_DAYS = 1500;

    private DateRules() {
    }

    public static class SkippedBefore {
        public final LocalDate date;
        public final DayEval eval;

        public SkippedBefore(LocalDate date, DayEval eval) {
            this.date = date;
            this.eval = eval;
        }
    }

    public static class NextOccurrence {
        public final LocalDate date;
        public final ZonedDateTime trigger;
        public final DayEval eval;
        public final SkippedBefore skippedBefore;
        public final boolean uncovered;

        public NextOccurrence(LocalDate date, ZonedDateTime trigger, DayEval eval,
                              SkippedBefore skippedBefore, boolean uncovered) {
            this.date = date;
            this.trigger = trigger;
            this.eval = eval;
            this.skippedBefore = skippedBefore;
            this.uncovered = uncovered;
        }
    }

    public static boolean isHkUncovered(Alarm alarm, State state, LocalDate date) {
        if (alarm == null || !alarm.enabled || date == null || !alarm.usesHongKong()) {
            return false;
        }
        Source hk = state != null && state.sources != null ? state.sources.get(Source.HK_ID) : null;
        if (hk == null || hk.years == null || hk.years.isEmpty()) {
            return true;
        }
        return !hk.years.contains(date.getYear());
    }

    public static DayEval evaluateDay(Alarm alarm, State state, LocalDate date) {
        alarm.normalize();
        boolean uncovered = isHkUncovered(alarm, state, date);

        // Layer 1: Alarm disabled
        if (!alarm.enabled) {
            return new DayEval(false, Collections.singletonList(new Reason(ReasonKind.OFF, "", "", "")), false);
        }

        String dayKey = date.toString();

        // Layer 2: Explicit per-day override
        if (alarm.overrides.containsKey(dayKey)) {
            Boolean choice = alarm.overrides.get(dayKey);
            if (Boolean.TRUE.equals(choice)) {
                return new DayEval(true, Collections.singletonList(new Reason(ReasonKind.EXTRA, "", "", "")), uncovered);
            } else if (Boolean.FALSE.equals(choice)) {
                return new DayEval(false, Collections.singletonList(new Reason(ReasonKind.SKIP, "", "", "")), uncovered);
            }
        }

        // For one-time alarms on dates other than their scheduled date, they are simply not scheduled (REST)
        if (alarm.isOnce() && !dayKey.equals(alarm.date)) {
            return new DayEval(false, Collections.singletonList(new Reason(ReasonKind.REST, "", "", "")), uncovered);
        }

        // Layer 3: Private leave, shared leave, holiday sources
        List<Reason> skipReasons = new ArrayList<>();

        for (Leave l : alarm.leaves) {
            if (l.contains(date)) {
                skipReasons.add(new Reason(ReasonKind.LEAVE, "", "", l.name != null ? l.name : ""));
            }
        }

        if (state != null && state.shared != null) {
            for (Leave l : state.shared) {
                if (l.appliesTo(alarm) && l.contains(date)) {
                    skipReasons.add(new Reason(ReasonKind.SHARED, Source.SHARED_ID, "", l.name != null ? l.name : ""));
                }
            }
        }

        List<Reason> makeupReasons = new ArrayList<>();
        if (state != null && state.sources != null) {
            for (String srcId : alarm.sources) {
                if (Source.SHARED_ID.equals(srcId)) continue;
                Source src = state.sources.get(srcId);
                if (src == null || src.days == null) continue;
                List<String> titles = src.days.get(dayKey);
                if (titles == null || titles.isEmpty()) continue;
                for (String title : titles) {
                    if (Source.HK_ID.equals(srcId) || !WorkdayMatcher.isMakeupWorkdayTitle(title)) {
                        skipReasons.add(new Reason(ReasonKind.HOLIDAY, srcId, src.title, title));
                    } else if (!alarm.isOnce()) {
                        makeupReasons.add(new Reason(ReasonKind.MAKEUP, srcId, src.title, title));
                    }
                }
            }
        }

        if (!skipReasons.isEmpty()) {
            return new DayEval(false, skipReasons, uncovered);
        }

        // Layer 4: Makeup workday for repeating alarms
        if (!alarm.isOnce() && !makeupReasons.isEmpty()) {
            return new DayEval(true, makeupReasons, uncovered);
        }

        // Layer 5: Normal once date or weekday bitmask
        if (alarm.isOnce()) {
            if (dayKey.equals(alarm.date)) {
                return new DayEval(true, Collections.singletonList(new Reason(ReasonKind.NORMAL, "", "", "")), uncovered);
            }
            return new DayEval(false, Collections.singletonList(new Reason(ReasonKind.REST, "", "", "")), uncovered);
        } else {
            int bit = 1 << (date.getDayOfWeek().getValue() - 1);
            if ((alarm.mask & bit) != 0) {
                return new DayEval(true, Collections.singletonList(new Reason(ReasonKind.NORMAL, "", "", "")), uncovered);
            }
            return new DayEval(false, Collections.singletonList(new Reason(ReasonKind.REST, "", "", "")), uncovered);
        }
    }

    public static ZonedDateTime triggerTime(LocalDate date, int hour, int minute, ZoneId zone) {
        return ZonedDateTime.of(date, LocalTime.of(hour, minute), zone);
    }

    public static ZonedDateTime triggerTime(Alarm alarm, LocalDate date, ZoneId zone) {
        Integer minutes = alarm.isOnce() || alarm.occurrenceTimes == null
                ? null : alarm.occurrenceTimes.get(date.toString());
        if (minutes != null && minutes >= 0 && minutes < 24 * 60) {
            return triggerTime(date, minutes / 60, minutes % 60, zone);
        }
        return triggerTime(date, alarm.hour, alarm.minute, zone);
    }

    /** Bind the edit to the occurrence shown, even if the form stayed open across a ring. */
    public static boolean changeNextTime(Alarm alarm, State state, LocalDate date, int hour,
                                         int minute, Instant now, ZoneId zone) {
        if (alarm == null || alarm.isOnce() || !triggerTime(date, hour, minute, zone).toInstant().isAfter(now)) return false;
        NextOccurrence next = nextOccurrence(alarm, state, now, zone);
        if (next == null || !next.date.equals(date)) return false;
        if (hour == alarm.hour && minute == alarm.minute) alarm.occurrenceTimes.remove(date.toString());
        else alarm.occurrenceTimes.put(date.toString(), hour * 60 + minute);
        // The regular ticket token includes its due time. Other dates' active rings and naps stay valid.
        return true;
    }

    public static boolean needsOnceDate(Alarm alarm, Instant now, ZoneId zone) {
        if (alarm == null || !alarm.isOnce() || alarm.enabled) return false;
        if (isConsumed(alarm, alarm.date)) return true;
        try {
            return !triggerTime(alarm, LocalDate.parse(alarm.date), zone).toInstant().isAfter(now);
        } catch (java.time.DateTimeException e) {
            return true;
        }
    }

    public static Alarm reuseOnce(Alarm previous, State state, LocalDate date, int hour, int minute,
                                  boolean forceRing, Instant now, ZoneId zone) {
        if (!needsOnceDate(previous, now, zone) || !triggerTime(date, hour, minute, zone).toInstant().isAfter(now)) return null;
        Alarm draft = previous.copy();
        draft.enabled = true;
        draft.date = date.toString();
        draft.hour = hour;
        draft.minute = minute;
        draft.overrides.clear();
        if (forceRing) draft.overrides.put(draft.date, true);
        if (!evaluateDay(draft, state, date).ringsByRule) return null;
        Alarm saved = prepareSave(previous, draft, state, now, zone);
        saved.undoDate = null;
        saved.undoChoice = null;
        return saved;
    }

    /**
     * Whether this alarm would normally ring on the given date (by weekday mask, one-time date,
     * or makeup workday) ignoring holiday/leave exclusions. Used by calendar markers and the
     * 5-day strip so rest-day holidays (e.g. Saturday Boxing Day for a Mon-Fri alarm) are not
     * shown as skipped.
     */
    public static boolean isScheduledBase(Alarm alarm, State state, LocalDate date) {
        if (alarm == null || date == null) return false;
        String dayKey = date.toString();
        if (alarm.isOnce()) {
            return dayKey.equals(alarm.date);
        }
        int bit = 1 << (date.getDayOfWeek().getValue() - 1);
        if ((alarm.mask & bit) != 0) {
            return true;
        }
        if (state != null && state.sources != null && alarm.sources != null) {
            for (String srcId : alarm.sources) {
                if (Source.SHARED_ID.equals(srcId) || Source.HK_ID.equals(srcId)) continue;
                Source src = state.sources.get(srcId);
                if (src == null || src.days == null) continue;
                List<String> titles = src.days.get(dayKey);
                if (titles == null) continue;
                for (String t : titles) {
                    if (WorkdayMatcher.isMakeupWorkdayTitle(t)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static boolean isConsumed(Alarm alarm, String dayKey) {
        alarm.normalize();
        return alarm.history.containsKey(dayKey) && !alarm.rearmedDates.contains(dayKey);
    }

    public static boolean isScheduledSkip(Alarm a, State state, LocalDate date, DayEval eval) {
        if (!isSkipReason(eval.primaryKind())) return false;
        return isScheduledBase(a, state, date)
                || (Boolean.TRUE.equals(a.undoChoice) && date.toString().equals(a.undoDate));
    }

    public static NextOccurrence nextOccurrence(Alarm alarm, State state, Instant now, ZoneId zone) {
        alarm.normalize();
        if (!alarm.enabled) {
            return null;
        }

        LocalDate today = now.atZone(zone).toLocalDate();

        if (alarm.isOnce()) {
            TreeSet<LocalDate> candidates = new TreeSet<>();
            if (alarm.date != null && !alarm.date.isEmpty()) {
                try {
                    candidates.add(LocalDate.parse(alarm.date));
                } catch (Exception ignored) {
                }
            }
            for (Map.Entry<String, Boolean> e : alarm.overrides.entrySet()) {
                if (Boolean.TRUE.equals(e.getValue())) {
                    try {
                        candidates.add(LocalDate.parse(e.getKey()));
                    } catch (Exception ignored) {
                    }
                }
            }

            SkippedBefore firstSkip = null;
            for (LocalDate d : candidates) {
                String dk = d.toString();
                ZonedDateTime trig = triggerTime(alarm, d, zone);
                if (!trig.toInstant().isAfter(now)) continue;
                if (isConsumed(alarm, dk)) continue;

                DayEval eval = evaluateDay(alarm, state, d);
                if (eval.ringsByRule) {
                    return new NextOccurrence(d, trig, eval, firstSkip, eval.uncovered);
                } else if (firstSkip == null && isSkipReason(eval.primaryKind())) {
                    firstSkip = new SkippedBefore(d, eval);
                }
            }
            return null;
        }

        // Repeating alarm: check up to MAX_SEARCH_DAYS plus any extra overrides beyond
        SkippedBefore firstSkip = null;
        for (int i = 0; i <= MAX_SEARCH_DAYS; i++) {
            LocalDate d = today.plusDays(i);
            String dk = d.toString();
            ZonedDateTime trig = triggerTime(alarm, d, zone);
            if (!trig.toInstant().isAfter(now)) continue;
            if (isConsumed(alarm, dk)) continue;

            DayEval eval = evaluateDay(alarm, state, d);
            if (eval.ringsByRule) {
                return new NextOccurrence(d, trig, eval, firstSkip, eval.uncovered);
            }
            if (firstSkip == null && isSkipReason(eval.primaryKind())) {
                if (eval.primaryKind() == ReasonKind.SKIP || wouldRingWithoutSkip(alarm, state, d)) {
                    firstSkip = new SkippedBefore(d, eval);
                }
            }
        }

        // Also check far-future explicit extra overrides beyond MAX_SEARCH_DAYS
        LocalDate horizon = today.plusDays(MAX_SEARCH_DAYS);
        for (Map.Entry<String, Boolean> e : alarm.overrides.entrySet()) {
            if (!Boolean.TRUE.equals(e.getValue())) continue;
            try {
                LocalDate d = LocalDate.parse(e.getKey());
                if (!d.isAfter(horizon)) continue;
                String dk = d.toString();
                ZonedDateTime trig = triggerTime(alarm, d, zone);
                if (!trig.toInstant().isAfter(now) || isConsumed(alarm, dk)) continue;
                DayEval eval = evaluateDay(alarm, state, d);
                if (eval.ringsByRule) {
                    return new NextOccurrence(d, trig, eval, firstSkip, eval.uncovered);
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static NextOccurrence nextAfterDay(Alarm alarm, State state, LocalDate day, ZoneId zone) {
        Instant end = day.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1);
        return nextOccurrence(alarm, state, end, zone);
    }

    public static SkippedBefore findSkippedBeforeWithoutNext(Alarm alarm, State state, Instant now, ZoneId zone) {
        alarm.normalize();
        if (!alarm.enabled) return null;
        if (alarm.isOnce() && alarm.date != null && !alarm.date.isEmpty()) {
            try {
                LocalDate d = LocalDate.parse(alarm.date);
                ZonedDateTime trig = triggerTime(alarm, d, zone);
                if (trig.toInstant().isAfter(now) && !isConsumed(alarm, d.toString())) {
                    DayEval eval = evaluateDay(alarm, state, d);
                    if (!eval.ringsByRule && isSkipReason(eval.primaryKind())) {
                        return new SkippedBefore(d, eval);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static boolean isSkipReason(ReasonKind kind) {
        return kind == ReasonKind.HOLIDAY
                || kind == ReasonKind.LEAVE
                || kind == ReasonKind.SHARED
                || kind == ReasonKind.SKIP;
    }

    private static boolean wouldRingWithoutSkip(Alarm alarm, State state, LocalDate date) {
        if (alarm.isOnce()) {
            return date.toString().equals(alarm.date);
        }
        int bit = 1 << (date.getDayOfWeek().getValue() - 1);
        if ((alarm.mask & bit) != 0) return true;
        if (state != null && state.sources != null) {
            String dk = date.toString();
            for (String srcId : alarm.sources) {
                if (Source.SHARED_ID.equals(srcId) || Source.HK_ID.equals(srcId)) continue;
                Source src = state.sources.get(srcId);
                if (src != null && src.days != null && WorkdayMatcher.hasMakeup(src.days.get(dk))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Suggests today if the one-time alarm has a valid future ring today; otherwise tomorrow.
     */
    public static LocalDate suggestedOnceDate(Alarm draft, State state, Instant now, ZoneId zone) {
        LocalDate today = now.atZone(zone).toLocalDate();
        Alarm probe = draft.copy();
        probe.mask = Alarm.MASK_ONCE;
        probe.date = today.toString();
        probe.enabled = true;

        ZonedDateTime trig = triggerTime(today, probe.hour, probe.minute, zone);
        if (trig.toInstant().isAfter(now) && !isConsumed(probe, today.toString())) {
            DayEval eval = evaluateDay(probe, state, today);
            if (eval.ringsByRule) {
                return today;
            }
        }
        return today.plusDays(1);
    }

    /**
     * Applies save semantics when editing an existing alarm (or creating a new one).
     * Preserves history from previous, increments scheduleVersion when schedule changes,
     * rearms once alarms saved to a valid future time on a date that previously had history,
     * and preserves repeating alarm same-day history when only label/sound changed.
     */
    public static Alarm prepareSave(Alarm previous, Alarm draft, State state, Instant now, ZoneId zone) {
        Alarm saved = draft.copy();
        saved.normalize();
        if (previous == null) {
            return saved;
        }
        previous.normalize();

        // Carry forward persistence fields if draft omitted them
        if (saved.history.isEmpty() && !previous.history.isEmpty()) {
            saved.history = new TreeMap<>(previous.history);
        }
        if (saved.rearmedDates.isEmpty() && !previous.rearmedDates.isEmpty()) {
            saved.rearmedDates = new LinkedHashSet<>(previous.rearmedDates);
        }
        if (saved.scheduleVersion < previous.scheduleVersion) {
            saved.scheduleVersion = previous.scheduleVersion;
        }
        if (saved.undoDate == null && previous.undoDate != null) {
            saved.undoDate = previous.undoDate;
            saved.undoChoice = previous.undoChoice;
        }

        boolean timeChanged = saved.hour != previous.hour || saved.minute != previous.minute;
        if (saved.isOnce()) saved.occurrenceTimes.clear();
        boolean scheduleChanged = timeChanged
                || saved.mask != previous.mask
                || !Objects.equals(saved.date, previous.date)
                || saved.enabled != previous.enabled
                || !Objects.equals(saved.sources, previous.sources)
                || !Objects.equals(saved.overrides, previous.overrides)
                || leavesChanged(previous.leaves, saved.leaves);

        // Changing time invalidates temporary skip-next undo binding
        if (timeChanged) {
            saved.undoDate = null;
            saved.undoChoice = null;
        }

        boolean rearmed = false;
        if (saved.enabled) {
            if (saved.isOnce() && saved.date != null && !saved.date.isEmpty()) {
                try {
                    LocalDate d = LocalDate.parse(saved.date);
                    ZonedDateTime trig = triggerTime(d, saved.hour, saved.minute, zone);
                    if (trig.toInstant().isAfter(now) && saved.history.containsKey(saved.date)) {
                        saved.rearmedDates.add(saved.date);
                        rearmed = true;
                    }
                } catch (Exception ignored) {
                }
            } else if (!saved.isOnce() && timeChanged) {
                LocalDate today = now.atZone(zone).toLocalDate();
                String tk = today.toString();
                ZonedDateTime trig = triggerTime(saved, today, zone);
                if (trig.toInstant().isAfter(now) && saved.history.containsKey(tk)) {
                    saved.rearmedDates.add(tk);
                    rearmed = true;
                }
            }
        }

        if (scheduleChanged || rearmed) {
            saved.scheduleVersion = previous.scheduleVersion + 1;
        }
        return saved;
    }

    /** Save the form's choices over the alarm that exists when the user presses Save. */
    public static Alarm prepareEditorSave(Alarm original, Alarm draft, Alarm live, State state, Instant now, ZoneId zone) {
        if (original == null || live == null) return prepareSave(null, draft, state, now, zone);
        Alarm edited = draft.copy();
        edited.history = new TreeMap<>(live.history);
        edited.rearmedDates = new LinkedHashSet<>(live.rearmedDates);
        edited.occurrenceTimes = new TreeMap<>(live.occurrenceTimes);
        edited.undoDate = live.undoDate;
        edited.undoChoice = live.undoChoice;
        edited.scheduleVersion = live.scheduleVersion;
        edited.sources = new LinkedHashSet<>(live.sources);
        for (String id : original.sources) if (!draft.sources.contains(id)) edited.sources.remove(id);
        for (String id : draft.sources) if (!original.sources.contains(id)) edited.sources.add(id);
        edited.sources.removeIf(id -> !Source.SHARED_ID.equals(id) && !state.sources.containsKey(id));
        edited.overrides = new TreeMap<>(live.overrides);
        for (Map.Entry<String, Boolean> entry : draft.overrides.entrySet()) {
            if (!Objects.equals(original.overrides.get(entry.getKey()), entry.getValue())) {
                edited.overrides.put(entry.getKey(), entry.getValue());
            }
        }
        if (!draft.isOnce() && draft.enabled == original.enabled) edited.enabled = live.enabled;
        return prepareSave(live, edited, state, now, zone);
    }

    private static boolean leavesChanged(List<Leave> a, List<Leave> b) {
        if (a.size() != b.size()) return true;
        for (int i = 0; i < a.size(); i++) {
            Leave x = a.get(i);
            Leave y = b.get(i);
            if (!Objects.equals(x.from, y.from)
                    || !Objects.equals(x.to, y.to)
                    || !Objects.equals(x.name, y.name)) {
                return true;
            }
        }
        return false;
    }

    public static Ticket findPendingNap(Alarm alarm, TicketBook book, Instant now) {
        if (alarm == null || book == null || book.pending == null) return null;
        Ticket earliest = null;
        for (Ticket t : book.pending.values()) {
            if (t.nap && alarm.id.equals(t.alarm) && t.due > now.toEpochMilli()) {
                if (earliest == null || t.due < earliest.due) {
                    earliest = t;
                }
            }
        }
        return earliest;
    }

    public static boolean canUndoSkip(Alarm alarm, TicketBook book, Instant now, ZoneId zone) {
        alarm.normalize();
        if (!alarm.enabled) return false;
        if (book != null && book.skippedNaps != null) {
            Ticket nap = book.skippedNaps.get(alarm.id);
            if (nap != null && nap.due > now.toEpochMilli()) {
                return true;
            }
        }
        if (alarm.undoDate != null && !alarm.undoDate.isEmpty()) {
            try {
                LocalDate d = LocalDate.parse(alarm.undoDate);
                ZonedDateTime trig = triggerTime(alarm, d, zone);
                return trig.toInstant().isAfter(now);
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    /**
     * Skips the next upcoming occurrence (either a pending snooze nap or the next regular day).
     */
    public static boolean skipNext(Alarm alarm, State state, TicketBook book, Instant now, ZoneId zone) {
        alarm.normalize();
        if (!alarm.enabled) return false;

        Ticket pendingNap = findPendingNap(alarm, book, now);
        NextOccurrence nextReg = nextOccurrence(alarm, state, now, zone);

        boolean napFirst = pendingNap != null
                && (nextReg == null || pendingNap.due <= nextReg.trigger.toInstant().toEpochMilli());

        if (napFirst && book != null) {
            book.pending.remove(pendingNap.key);
            pendingNap.registered = false;
            book.skippedNaps.put(alarm.id, pendingNap);
            return true;
        }

        if (nextReg != null) {
            String dk = nextReg.date.toString();
            alarm.undoDate = dk;
            alarm.undoChoice = alarm.overrides.get(dk);
            alarm.overrides.put(dk, Boolean.FALSE);
            return true;
        }
        return false;
    }

    public static boolean undoSkip(Alarm alarm, TicketBook book, Instant now, ZoneId zone) {
        alarm.normalize();
        if (book != null && book.skippedNaps != null) {
            Ticket nap = book.skippedNaps.remove(alarm.id);
            if (nap != null && nap.due > now.toEpochMilli()) {
                nap.registered = false;
                book.pending.put(nap.key, nap);
                return true;
            }
        }
        if (alarm.undoDate != null && !alarm.undoDate.isEmpty()) {
            String dk = alarm.undoDate;
            Boolean prev = alarm.undoChoice;
            alarm.undoDate = null;
            alarm.undoChoice = null;
            if (prev == null) {
                alarm.overrides.remove(dk);
            } else {
                alarm.overrides.put(dk, prev);
            }
            return true;
        }
        return false;
    }

    /**
     * Builds the sanitized Direct Boot plan (format 2) stored in device-protected storage.
     * Strips private URLs, calendar identities, source titles, and leave names;
     * maps source day lists to single-element [""] (holiday) or ["补班"] (makeup; holiday wins if mixed).
     */
    public static State buildBootPlan(State full, Instant now, ZoneId zone) {
        full.normalize();
        State plan = new State();
        LocalDate minDate = now.atZone(zone).toLocalDate().minusDays(2);
        String minKey = minDate.toString();

        Set<String> neededSources = new LinkedHashSet<>();

        for (Alarm a : full.alarms) {
            if (!a.enabled) continue;
            Alarm copy = a.copy();
            copy.occurrenceTimes.keySet().removeIf(day -> day.compareTo(minKey) < 0);
            // Strip private leave names
            List<Leave> strippedLeaves = new ArrayList<>();
            for (Leave l : copy.leaves) {
                if (l.to != null && l.to.compareTo(minKey) >= 0) {
                    strippedLeaves.add(new Leave(l.id, l.from, l.to, ""));
                }
            }
            copy.leaves = strippedLeaves;
            plan.alarms.add(copy);

            for (String srcId : copy.sources) {
                if (!Source.SHARED_ID.equals(srcId)) {
                    neededSources.add(srcId);
                }
            }
        }

        for (Leave l : full.shared) {
            if (l.to != null && l.to.compareTo(minKey) >= 0 && plan.alarms.stream().anyMatch(l::appliesTo)) {
                Leave stripped = l.copy();
                stripped.name = "";
                if (stripped.alarmChoices != null) stripped.alarmChoices.keySet().removeIf(id -> plan.findAlarm(id) == null);
                plan.shared.add(stripped);
            }
        }

        for (String srcId : neededSources) {
            Source orig = full.sources.get(srcId);
            if (orig == null) continue;
            Source s = new Source();
            s.id = orig.id;
            s.kind = orig.kind;
            s.title = "";
            s.location = "";
            s.identity = "";
            s.from = orig.from;
            s.to = orig.to;
            s.years = new TreeSet<>(orig.years);
            s.readTimedWorkdays = orig.readTimedWorkdays;
            for (Map.Entry<String, List<String>> e : orig.days.entrySet()) {
                if (e.getKey().compareTo(minKey) < 0) continue;
                List<String> titles = e.getValue();
                if (titles == null || titles.isEmpty()) continue;
                if (Source.HK_ID.equals(srcId) || WorkdayMatcher.hasHoliday(titles)) {
                    s.days.put(e.getKey(), Collections.singletonList(""));
                } else if (WorkdayMatcher.hasMakeup(titles)) {
                    s.days.put(e.getKey(), Collections.singletonList("补班"));
                }
            }
            plan.sources.put(srcId, s);
        }

        return plan;
    }

    /**
     * Builds a deterministic content signature for a root tab at the current instant.
     * Used by MainActivity to skip full-screen rebuilds on ACTION_TIME_TICK / onResume
     * unless visible data or alarm boundary state actually changed.
     */
    public static String rootDisplaySignature(int tab, State state, TicketBook book,
                                              long stateVersion, boolean is24h,
                                              Instant now, ZoneId zone) {
        ZoneId z = zone != null ? zone : ZoneId.systemDefault();
        Instant cur = now != null ? now : Instant.now();
        LocalDate today = cur.atZone(z).toLocalDate();

        StringBuilder sb = new StringBuilder();
        sb.append(tab).append('|')
                .append(today).append('|')
                .append(z.getId()).append('|')
                .append(stateVersion).append('|')
                .append(is24h ? '1' : '0');

        if (tab == 0 || tab == 1) {
            if (state != null) {
                for (Alarm a : state.sortedAlarms()) {
                    NextOccurrence next = nextOccurrence(a, state, cur, z);
                    boolean todayFuture = triggerTime(a, today, z).toInstant().isAfter(cur);
                    sb.append(';').append(a.id)
                            .append(',').append(a.enabled ? '1' : '0')
                            .append(',').append(a.scheduleVersion)
                            .append(',').append(a.hour).append(':').append(a.minute)
                            .append(',').append(next != null ? next.trigger.toInstant().toEpochMilli() : "null")
                            .append(',').append(todayFuture ? 'F' : 'P');
                    if (tab == 0 && next != null && next.date.equals(today) && a.occurrenceTimes.containsKey(today.toString())) {
                        sb.append(triggerTime(today, a.hour, a.minute, z).toInstant().isAfter(cur) ? 'U' : '-');
                    }
                }
            }
            if (book != null) {
                sb.append("#A");
                if (book.active != null && !book.active.isEmpty()) {
                    for (String k : new TreeSet<>(book.active.keySet())) {
                        Ticket t = book.active.get(k);
                        if (t != null) {
                            sb.append(',').append(t.token).append(':').append(t.due).append(':').append(t.nap ? '1' : '0');
                        }
                    }
                }
                sb.append("#N");
                if (book.pending != null && !book.pending.isEmpty()) {
                    for (String k : new TreeSet<>(book.pending.keySet())) {
                        Ticket t = book.pending.get(k);
                        if (t != null && t.nap) {
                            sb.append(',').append(t.token).append(':').append(t.due)
                                    .append(t.due > cur.toEpochMilli() ? 'F' : 'P');
                        }
                    }
                }
            }
        }
        return sb.toString();
    }
}
