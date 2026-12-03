package hk.daymark.clock.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import hk.daymark.clock.model.Source;

public final class ImportDiff {
    public enum ChangeKind {
        ADDED,
        REMOVED,
        CHANGED,
        RETAINED
    }

    public static class Row {
        public final String date;
        public final ChangeKind kind;
        public final List<String> titles;
        public final boolean makeup;

        public Row(String date, ChangeKind kind, List<String> titles, boolean makeup) {
            this.date = date;
            this.kind = kind;
            this.titles = titles;
            this.makeup = makeup;
        }
    }

    public final int added;
    public final int removed;
    public final int changed;
    public final int retained;
    public final int holidayDays;
    public final int makeupDays;
    public final List<Row> rows;
    public final boolean hadOldInRange;

    public ImportDiff(int added, int removed, int changed, int retained,
                      int holidayDays, int makeupDays, List<Row> rows, boolean hadOldInRange) {
        this.added = added;
        this.removed = removed;
        this.changed = changed;
        this.retained = retained;
        this.holidayDays = holidayDays;
        this.makeupDays = makeupDays;
        this.rows = rows;
        this.hadOldInRange = hadOldInRange;
    }

    public static ImportDiff compare(Source existing, String from, String to,
                                     Map<String, List<String>> incoming) {
        TreeMap<String, List<String>> oldInRange = new TreeMap<>();
        if (existing != null && existing.days != null) {
            for (Map.Entry<String, List<String>> e : existing.days.entrySet()) {
                if (inRange(e.getKey(), from, to)) {
                    oldInRange.put(e.getKey(), e.getValue());
                }
            }
        }

        TreeMap<String, List<String>> newInRange = new TreeMap<>();
        if (incoming != null) {
            for (Map.Entry<String, List<String>> e : incoming.entrySet()) {
                if (inRange(e.getKey(), from, to) && e.getValue() != null && !e.getValue().isEmpty()) {
                    newInRange.put(e.getKey(), new ArrayList<>(e.getValue()));
                }
            }
        }

        Set<String> allDates = new TreeSet<>();
        allDates.addAll(oldInRange.keySet());
        allDates.addAll(newInRange.keySet());

        int added = 0, removed = 0, changed = 0, retained = 0;
        List<Row> rows = new ArrayList<>();

        for (String d : allDates) {
            List<String> oldVal = oldInRange.get(d);
            List<String> newVal = newInRange.get(d);
            if (oldVal == null && newVal != null) {
                added++;
                rows.add(new Row(d, ChangeKind.ADDED, newVal, !WorkdayMatcher.hasHoliday(newVal) && WorkdayMatcher.hasMakeup(newVal)));
            } else if (oldVal != null && newVal == null) {
                removed++;
                rows.add(new Row(d, ChangeKind.REMOVED, oldVal, !WorkdayMatcher.hasHoliday(oldVal) && WorkdayMatcher.hasMakeup(oldVal)));
            } else if (oldVal != null && newVal != null) {
                if (oldVal.equals(newVal)) {
                    retained++;
                    rows.add(new Row(d, ChangeKind.RETAINED, newVal, !WorkdayMatcher.hasHoliday(newVal) && WorkdayMatcher.hasMakeup(newVal)));
                } else {
                    changed++;
                    rows.add(new Row(d, ChangeKind.CHANGED, newVal, !WorkdayMatcher.hasHoliday(newVal) && WorkdayMatcher.hasMakeup(newVal)));
                }
            }
        }

        return new ImportDiff(
                added, removed, changed, retained,
                WorkdayMatcher.countHolidayDays(newInRange),
                WorkdayMatcher.countMakeupDays(newInRange),
                rows,
                !oldInRange.isEmpty()
        );
    }

    /**
     * Replaces source dates strictly within [from, to], preserving dates outside [from, to].
     */
    public static void applyToSource(Source source, String from, String to,
                                     Map<String, List<String>> incoming, long nowMillis) {
        source.normalize();
        TreeMap<String, List<String>> merged = new TreeMap<>();
        for (Map.Entry<String, List<String>> e : source.days.entrySet()) {
            if (!inRange(e.getKey(), from, to)) {
                merged.put(e.getKey(), new ArrayList<>(e.getValue()));
            }
        }
        if (incoming != null) {
            for (Map.Entry<String, List<String>> e : incoming.entrySet()) {
                if (inRange(e.getKey(), from, to) && e.getValue() != null && !e.getValue().isEmpty()) {
                    merged.put(e.getKey(), new ArrayList<>(e.getValue()));
                }
            }
        }
        source.days = merged;
        source.from = from;
        source.to = to;
        source.updated = nowMillis;
        source.error = "";
        source.readTimedWorkdays = true;
    }

    public static boolean inRange(String date, String from, String to) {
        if (date == null) return false;
        if (from != null && !from.isEmpty() && date.compareTo(from) < 0) return false;
        if (to != null && !to.isEmpty() && date.compareTo(to) > 0) return false;
        return true;
    }
}
