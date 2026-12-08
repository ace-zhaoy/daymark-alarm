package hk.daymark.clock.logic;

import org.dmfs.rfc5545.DateTime;
import org.dmfs.rfc5545.recur.Freq;
import org.dmfs.rfc5545.recur.InvalidRecurrenceRuleException;
import org.dmfs.rfc5545.recur.RecurrenceRule;
import org.dmfs.rfc5545.recur.RecurrenceRuleIterator;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class IcsParser {
    private static final Pattern DURATION_PATTERN = Pattern.compile(
            "^([+-])?P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$"
    );
    private static final int MAX_RRULE_EXPANSIONS = 10000;

    private IcsParser() {
    }

    public static class ParseException extends Exception {
        public ParseException(String message) {
            super(message);
        }
    }

    private static class RawEvent {
        String uid = "";
        String summary = null;
        String status = "";
        int sequence = 0;

        String dtStartVal = null;
        Map<String, String> dtStartParams = Collections.emptyMap();

        String dtEndVal = null;
        Map<String, String> dtEndParams = Collections.emptyMap();

        String durationVal = null;
        String rruleVal = null;

        List<String> rdateVals = new ArrayList<>();
        List<Map<String, String>> rdateParams = new ArrayList<>();

        List<String> exdateVals = new ArrayList<>();
        List<Map<String, String>> exdateParams = new ArrayList<>();

        String recurrenceIdVal = null;
        Map<String, String> recurrenceIdParams = Collections.emptyMap();

        int orderIndex = 0;

        boolean hasRule() {
            return rruleVal != null && !rruleVal.isEmpty();
        }
    }

    private static class ParsedMoment {
        boolean allDay;
        LocalDate localDate;
        DateTime rfcDateTime;
        ZoneId zone;
        ZoneId wallZone; // Non-null for DATE-TIME values written with a TZID.

        ZoneId displayZone() {
            return allDay || rfcDateTime.isFloating() ? ZoneOffset.UTC : zone;
        }
    }

    /** A detached event is keyed by its original start, even after rescheduling. */
    private static class EventChange {
        final RawEvent event;
        final ParsedMoment start;
        final Instant originalId;
        final Instant actualStart;
        final Duration shift;
        final ZoneId shiftZone;
        final String summary;
        final int spanDays;
        final Set<Instant> exclusions;

        EventChange(RawEvent event, ParsedMoment start, Instant original, String summary, int spanDays,
                    Set<Instant> exclusions, ZoneId seriesZone) {
            this.event = event;
            this.start = start;
            this.originalId = original;
            this.actualStart = occurrenceKey(start.rfcDateTime);
            this.shiftZone = seriesZone != null && seriesZone.equals(start.wallZone) ? seriesZone : ZoneOffset.UTC;
            this.shift = Duration.between(original.atZone(shiftZone).toLocalDateTime(),
                    actualStart.atZone(shiftZone).toLocalDateTime());
            this.summary = summary;
            this.spanDays = start.allDay ? spanDays : 1;
            this.exclusions = exclusions;
        }

        Instant shiftedStart(Instant id) {
            if (id.equals(originalId)) return actualStart;
            if (shift.isZero() || ZoneOffset.UTC.equals(shiftZone)) return id.plus(shift);
            // A series moved within its own TZID keeps the new local time across DST.
            ZonedDateTime local = id.atZone(shiftZone);
            return ZonedDateTime.ofLocal(local.toLocalDateTime().plus(shift), shiftZone, local.getOffset()).toInstant();
        }

        void emit(TreeMap<String, List<String>> result, Instant actual, LocalDate from, LocalDate to) {
            if (!"CANCELLED".equals(event.status) && !exclusions.contains(actual) && shouldKeepEvent(start.allDay, summary)) {
                emitSpan(result, actual.atZone(start.displayZone()).toLocalDate(), spanDays, summary, from, to);
            }
        }
    }

    public static TreeMap<String, List<String>> parse(String content, LocalDate from, LocalDate to,
                                                      ZoneId fallbackZone) throws ParseException {
        if (content == null || content.trim().isEmpty()) {
            throw new ParseException("Empty iCalendar content");
        }
        String text = content;
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }

        // Unfold RFC 5545 lines (CRLF/LF followed by space or tab)
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        String[] rawLines = normalized.split("\n", -1);
        List<String> lines = new ArrayList<>(rawLines.length);
        for (String line : rawLines) {
            if (!line.isEmpty() && (line.charAt(0) == ' ' || line.charAt(0) == '\t')) {
                if (!lines.isEmpty()) {
                    int last = lines.size() - 1;
                    lines.set(last, lines.get(last) + line.substring(1));
                }
            } else {
                lines.add(line);
            }
        }

        boolean sawVCalendar = false;
        boolean closedVCalendar = false;
        List<String> stack = new ArrayList<>();
        ZoneId calZone = null;
        List<RawEvent> events = new ArrayList<>();
        RawEvent currentEvent = null;
        int order = 0;

        for (String line : lines) {
            if (line.trim().isEmpty()) continue;

            int colon = findPropColon(line);
            if (colon <= 0) {
                throw new ParseException("Malformed iCalendar line: " + line);
            }
            String head = line.substring(0, colon);
            String value = line.substring(colon + 1);

            String[] parts = splitParams(head);
            String propName = parts[0].trim().toUpperCase(Locale.ROOT);
            Map<String, String> params = parseParams(parts);

            if ("BEGIN".equals(propName)) {
                String comp = value.trim().toUpperCase(Locale.ROOT);
                if ("VCALENDAR".equals(comp)) {
                    sawVCalendar = true;
                    closedVCalendar = false;
                }
                stack.add(comp);
                if ("VEVENT".equals(comp) && stack.size() == 2 && "VCALENDAR".equals(stack.get(0))) {
                    currentEvent = new RawEvent();
                    currentEvent.orderIndex = order++;
                }
                continue;
            }

            if ("END".equals(propName)) {
                String comp = value.trim().toUpperCase(Locale.ROOT);
                if (stack.isEmpty() || !stack.get(stack.size() - 1).equals(comp)) {
                    throw new ParseException("Mismatched END:" + comp);
                }
                stack.remove(stack.size() - 1);
                if ("VEVENT".equals(comp) && currentEvent != null && stack.size() == 1) {
                    events.add(currentEvent);
                    currentEvent = null;
                } else if ("VCALENDAR".equals(comp) && stack.isEmpty()) {
                    closedVCalendar = true;
                }
                continue;
            }

            if (stack.size() == 1 && "VCALENDAR".equals(stack.get(0))) {
                if ("X-WR-TIMEZONE".equals(propName)) {
                    calZone = safeZone(value.trim());
                }
            } else if (stack.size() == 2 && "VEVENT".equals(stack.get(1)) && currentEvent != null) {
                // Only collect direct VEVENT properties (ignore nested VALARM etc.)
                switch (propName) {
                    case "UID":
                        currentEvent.uid = value.trim();
                        break;
                    case "SUMMARY":
                        currentEvent.summary = unescapeText(value);
                        break;
                    case "STATUS":
                        currentEvent.status = value.trim().toUpperCase(Locale.ROOT);
                        break;
                    case "SEQUENCE":
                        try {
                            currentEvent.sequence = Integer.parseInt(value.trim());
                        } catch (NumberFormatException ignored) {
                        }
                        break;
                    case "DTSTART":
                        currentEvent.dtStartVal = value.trim();
                        currentEvent.dtStartParams = params;
                        break;
                    case "DTEND":
                        currentEvent.dtEndVal = value.trim();
                        currentEvent.dtEndParams = params;
                        break;
                    case "DURATION":
                        currentEvent.durationVal = value.trim();
                        break;
                    case "RRULE":
                        currentEvent.rruleVal = value.trim();
                        break;
                    case "RDATE":
                        currentEvent.rdateVals.add(value.trim());
                        currentEvent.rdateParams.add(params);
                        break;
                    case "EXDATE":
                        currentEvent.exdateVals.add(value.trim());
                        currentEvent.exdateParams.add(params);
                        break;
                    case "RECURRENCE-ID":
                        currentEvent.recurrenceIdVal = value.trim();
                        currentEvent.recurrenceIdParams = params;
                        break;
                    default:
                        break;
                }
            }
        }

        if (!sawVCalendar || !closedVCalendar || !stack.isEmpty()) {
            throw new ParseException("Incomplete or invalid VCALENDAR structure");
        }

        ZoneId effectiveFallback = fallbackZone != null ? fallbackZone : ZoneId.systemDefault();

        // Group events by UID (events without UID get unique synthetic keys)
        Map<String, List<RawEvent>> byUid = new LinkedHashMap<>();
        int anonCounter = 0;
        for (RawEvent ev : events) {
            String key = (ev.uid != null && !ev.uid.isEmpty()) ? ev.uid : ("__anon_" + (anonCounter++));
            byUid.computeIfAbsent(key, k -> new ArrayList<>()).add(ev);
        }

        TreeMap<String, List<String>> result = new TreeMap<>();

        for (List<RawEvent> group : byUid.values()) {
            expandSeries(group, result, from, to, calZone, effectiveFallback);
        }
        return result;
    }

    private static void expandSeries(List<RawEvent> group, TreeMap<String, List<String>> result,
                                     LocalDate from, LocalDate to, ZoneId calZone, ZoneId fallback) throws ParseException {
        RawEvent master = null;
        for (RawEvent event : group) {
            if (event.recurrenceIdVal == null && (master == null || event.sequence >= master.sequence)) {
                master = event;
            }
        }

        ParsedMoment start = null;
        String summary = master != null && master.summary != null ? master.summary.trim() : "";
        int span = 1;
        if (master != null && master.dtStartVal != null) {
            start = parseMoment(master.dtStartVal, master.dtStartParams, calZone, fallback);
            if (start == null) throw new ParseException("Invalid DTSTART: " + master.dtStartVal);
            span = computeSpanDays(master, start, calZone, fallback);
        }

        TreeMap<Instant, EventChange> ranges = new TreeMap<>();
        Map<Instant, EventChange> singles = new LinkedHashMap<>();
        for (RawEvent event : group) {
            if (event.recurrenceIdVal == null) continue;
            ParsedMoment id = parseMoment(event.recurrenceIdVal, event.recurrenceIdParams, calZone, fallback);
            if (id == null) continue;
            Instant key = occurrenceKey(id.rfcDateTime);
            Map<Instant, EventChange> changes = "THISANDFUTURE".equalsIgnoreCase(event.recurrenceIdParams.get("RANGE"))
                    ? ranges : singles;
            EventChange previous = changes.get(key);
            if (previous != null && previous.event.sequence > event.sequence) continue;
            ParsedMoment moved = event.dtStartVal == null ? id
                    : parseMoment(event.dtStartVal, event.dtStartParams, calZone, fallback);
            if (moved == null) continue;
            int newSpan = event.dtEndVal != null || event.durationVal != null
                    ? computeSpanDays(event, moved, calZone, fallback) : span;
            String newSummary = event.summary != null ? event.summary.trim() : summary;
            changes.put(key, new EventChange(event, moved, key, newSummary, newSpan,
                    dateList(event.exdateVals, event.exdateParams, calZone, fallback, moved.allDay),
                    start != null ? start.wallZone : id.wallZone));
        }
        // At a shared anchor, its newest edit wins. The range still governs later master IDs.
        singles.entrySet().removeIf(entry -> {
            EventChange range = ranges.get(entry.getKey());
            return range != null && range.event.sequence > entry.getValue().event.sequence;
        });

        Set<Instant> excluded = start == null ? Collections.emptySet()
                : dateList(master.exdateVals, master.exdateParams, calZone, fallback, start.allDay);
        boolean expandMaster = start != null && !"CANCELLED".equals(master.status);
        if (expandMaster) {
            EventChange original = new EventChange(master, start, occurrenceKey(start.rfcDateTime),
                    summary, span, excluded, start.wallZone);
            // A later original instance may move back inside the requested window.
            Duration earliestShift = Duration.ZERO;
            Duration latestShift = Duration.ZERO;
            int longestSpan = span;
            for (EventChange change : ranges.values()) {
                if (change.shift.compareTo(earliestShift) < 0) earliestShift = change.shift;
                if (change.shift.compareTo(latestShift) > 0) latestShift = change.shift;
                longestSpan = Math.max(longestSpan, change.spanDays);
            }
            Instant end = expansionEnd(to, start).minus(earliestShift);
            Instant begin = expansionStart(from, longestSpan);
            Set<Instant> originals = ruleStarts(master, start, begin == null ? null : begin.minus(latestShift), end);
            originals.addAll(dateList(master.rdateVals, master.rdateParams, calZone, fallback, false));
            for (Instant id : originals) {
                if (excluded.contains(id) || singles.containsKey(id)) continue;
                Map.Entry<Instant, EventChange> range = ranges.floorEntry(id);
                EventChange change = range == null ? original : range.getValue();
                if (range == null || !change.event.hasRule()) {
                    change.emit(result, change.shiftedStart(id), from, to);
                }
            }
        }
        for (EventChange change : singles.values()) {
            change.emit(result, change.actualStart, from, to);
        }

        // RDATE adds written starts. A replacement RRULE defines a new series from its DTSTART.
        for (Map.Entry<Instant, EventChange> range : ranges.entrySet()) {
            EventChange change = range.getValue();
            if ("CANCELLED".equals(change.event.status)) continue;
            RawEvent event = change.event;
            boolean expandRule = event.hasRule() || !expandMaster;
            if (!expandRule && event.rdateVals.isEmpty()) continue;
            Set<Instant> additions = dateList(event.rdateVals, event.rdateParams, calZone, fallback, false);
            TreeSet<Instant> starts = expandRule
                    ? ruleStarts(event, change.start, expansionStart(from, change.spanDays), expansionEnd(to, change.start)) : new TreeSet<>();
            starts.addAll(additions);
            Instant nextRange = ranges.higherKey(range.getKey());
            for (Instant actual : starts) {
                if (nextRange != null && !actual.isBefore(nextRange)) break;
                // Only the replacement DTSTART explicitly refers to an original master instance.
                Instant id = actual.equals(change.actualStart) ? change.originalId : actual;
                Instant exclusionId = additions.contains(actual) ? actual : id;
                if (singles.containsKey(id) || excluded.contains(exclusionId)) continue;
                change.emit(result, actual, from, to);
            }
        }
    }

    private static boolean shouldKeepEvent(boolean allDay, String summary) {
        if (allDay) {
            return true;
        }
        return WorkdayMatcher.isMakeupWorkdayTitle(summary);
    }

    private static void emitSpan(TreeMap<String, List<String>> result, LocalDate start, int spanDays,
                                 String summary, LocalDate from, LocalDate to) {
        LocalDate end = start.plusDays(Math.max(1, spanDays) - 1L);
        LocalDate s = (from != null && start.isBefore(from)) ? from : start;
        LocalDate e = (to != null && end.isAfter(to)) ? to : end;
        if (s.isAfter(e)) return;
        String label = summary != null ? summary : "";
        LocalDate cur = s;
        while (!cur.isAfter(e)) {
            String dk = cur.toString();
            List<String> list = result.computeIfAbsent(dk, k -> new ArrayList<>());
            if (!list.contains(label)) {
                list.add(label);
            }
            cur = cur.plusDays(1);
        }
    }

    private static Instant expansionStart(LocalDate from, int spanDays) {
        // Include multi-day events and possible local-day differences at a zone transition.
        return from == null ? null : from.minusDays(spanDays + 1L).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private static Instant expansionEnd(LocalDate to, ParsedMoment start) {
        LocalDate end = to != null ? to : start.localDate.plusYears(10);
        // Include the entire last local day in every time zone; emitSpan clips both ends.
        return end.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private static TreeSet<Instant> ruleStarts(RawEvent ev, ParsedMoment startMom, Instant begin, Instant end) throws ParseException {
        TreeSet<Instant> out = new TreeSet<>();
        if (ev.hasRule()) {
            RecurrenceRule rule;
            try {
                rule = new RecurrenceRule(ev.rruleVal);
            } catch (InvalidRecurrenceRuleException e) {
                throw new ParseException("Invalid RRULE: " + ev.rruleVal);
            }
            Freq freq = rule.getFreq();
            if (freq == Freq.SECONDLY || freq == Freq.MINUTELY || freq == Freq.HOURLY) {
                throw new ParseException("Unsupported sub-daily RRULE frequency: " + freq);
            }

            RecurrenceRuleIterator it = rule.iterator(startMom.rfcDateTime);
            if (begin != null) it.fastForward(begin.toEpochMilli());
            while (it.hasNext()) {
                Instant instance = occurrenceKey(it.nextDateTime());
                if (!instance.isBefore(end)) break;
                if (out.size() >= MAX_RRULE_EXPANSIONS) throw new ParseException("Too many occurrences in the selected range");
                out.add(instance);
            }
        } else {
            out.add(occurrenceKey(startMom.rfcDateTime));
        }
        return out;
    }

    private static Set<Instant> dateList(List<String> values, List<Map<String, String>> params,
                                         ZoneId calZone, ZoneId fallbackZone, boolean datesOnly) {
        Set<Instant> dates = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            for (String raw : values.get(i).split(",")) {
                ParsedMoment moment = parseMoment(raw.trim(), params.get(i), calZone, fallbackZone);
                if (moment == null) continue;
                // Some all-day feeds export a timed EXDATE in the calendar's time zone.
                dates.add(datesOnly ? moment.localDate.atStartOfDay(ZoneOffset.UTC).toInstant()
                        : occurrenceKey(moment.rfcDateTime));
            }
        }
        return dates;
    }

    private static Instant occurrenceKey(DateTime dt) {
        if (!dt.isFloating() && !dt.isAllDay()) return Instant.ofEpochMilli(dt.getTimestamp());
        // Use UTC as a civil-time coordinate for floating times and DATE values.
        return LocalDateTime.of(dt.getYear(), dt.getMonth() + 1, dt.getDayOfMonth(),
                dt.getHours(), dt.getMinutes(), dt.getSeconds()).toInstant(ZoneOffset.UTC);
    }

    private static int computeSpanDays(RawEvent ev, ParsedMoment startMom, ZoneId calZone, ZoneId fallbackZone) {
        if (!startMom.allDay) {
            return 1;
        }
        if (ev.dtEndVal != null) {
            ParsedMoment endMom = parseMoment(ev.dtEndVal, ev.dtEndParams, calZone, fallbackZone);
            if (endMom != null) {
                long diff = java.time.temporal.ChronoUnit.DAYS.between(startMom.localDate, endMom.localDate);
                return (int) Math.max(1, diff);
            }
        }
        if (ev.durationVal != null) {
            Matcher m = DURATION_PATTERN.matcher(ev.durationVal.trim().toUpperCase(Locale.ROOT));
            if (m.matches()) {
                int weeks = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
                int days = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
                int total = weeks * 7 + days;
                if (total > 0) return total;
            }
        }
        return 1;
    }

    private static ParsedMoment parseMoment(String raw, Map<String, String> params,
                                            ZoneId calZone, ZoneId fallbackZone) {
        if (raw == null || raw.isEmpty()) return null;
        String val = raw.trim();
        String valueType = params.get("VALUE");
        boolean allDay = "DATE".equalsIgnoreCase(valueType) || (val.length() == 8 && !val.contains("T"));

        try {
            ParsedMoment pm = new ParsedMoment();
            pm.allDay = allDay;
            if (allDay) {
                if (val.length() < 8) return null;
                int y = Integer.parseInt(val.substring(0, 4));
                int m = Integer.parseInt(val.substring(4, 6));
                int d = Integer.parseInt(val.substring(6, 8));
                pm.localDate = LocalDate.of(y, m, d);
                pm.rfcDateTime = new DateTime(y, m - 1, d);
                pm.zone = null;
                return pm;
            }

            // Timed: YYYYMMDDTHHMMSS[Z]
            boolean isUtc = val.endsWith("Z") || val.endsWith("z");
            String core = isUtc ? val.substring(0, val.length() - 1) : val;
            int tIdx = core.indexOf('T');
            if (tIdx != 8 || core.length() < 15) return null;

            int y = Integer.parseInt(core.substring(0, 4));
            int mo = Integer.parseInt(core.substring(4, 6));
            int d = Integer.parseInt(core.substring(6, 8));
            int hh = Integer.parseInt(core.substring(9, 11));
            int mm = Integer.parseInt(core.substring(11, 13));
            int ss = Integer.parseInt(core.substring(13, 15));

            LocalDateTime ldt = LocalDateTime.of(y, mo, d, hh, mm, ss);
            String tzid = params.get("TZID");

            if (isUtc) {
                ZoneId target = calZone != null ? calZone : fallbackZone;
                ZonedDateTime zdt = ldt.atZone(ZoneOffset.UTC).withZoneSameInstant(target);
                pm.localDate = zdt.toLocalDate();
                pm.zone = target;
                pm.rfcDateTime = DateTime.parse(TimeZone.getTimeZone("UTC"), val.toUpperCase(Locale.ROOT));
            } else if (tzid != null && !tzid.isEmpty()) {
                ZoneId z = safeZone(tzid);
                pm.localDate = ldt.toLocalDate();
                pm.zone = z != null ? z : fallbackZone;
                pm.wallZone = pm.zone;
                TimeZone tz = TimeZone.getTimeZone(pm.zone.getId());
                pm.rfcDateTime = new DateTime(tz, y, mo - 1, d, hh, mm, ss);
            } else {
                // Floating time: use written local date directly
                pm.localDate = ldt.toLocalDate();
                pm.zone = calZone != null ? calZone : fallbackZone;
                pm.rfcDateTime = new DateTime(y, mo - 1, d, hh, mm, ss);
            }
            return pm;
        } catch (Exception e) {
            return null;
        }
    }

    private static ZoneId safeZone(String tzid) {
        if (tzid == null || tzid.isEmpty()) return null;
        String clean = tzid.replace("\"", "").trim();
        try {
            return ZoneId.of(clean);
        } catch (Exception e) {
            // Common Windows / alias fallback
            if ("China Standard Time".equalsIgnoreCase(clean)) {
                return ZoneId.of("Asia/Shanghai");
            }
            return null;
        }
    }

    private static int findPropColon(String line) {
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ':' && !inQuotes) {
                return i;
            }
        }
        return -1;
    }

    private static String[] splitParams(String head) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
                cur.append(c);
            } else if (c == ';' && !inQuotes) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString());
        return parts.toArray(new String[0]);
    }

    private static Map<String, String> parseParams(String[] parts) {
        if (parts.length <= 1) return Collections.emptyMap();
        Map<String, String> map = new HashMap<>();
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq > 0) {
                String k = parts[i].substring(0, eq).trim().toUpperCase(Locale.ROOT);
                String v = parts[i].substring(eq + 1).trim();
                if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
                    v = v.substring(1, v.length() - 1);
                }
                map.put(k, v);
            }
        }
        return map;
    }

    public static String unescapeText(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(++i);
                switch (next) {
                    case 'n':
                    case 'N':
                        sb.append('\n');
                        break;
                    case ',':
                        sb.append(',');
                        break;
                    case ';':
                        sb.append(';');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    default:
                        sb.append(next);
                        break;
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
