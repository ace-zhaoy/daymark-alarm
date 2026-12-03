package hk.daymark.clock.logic;

import org.dmfs.rfc5545.DateTime;
import org.dmfs.rfc5545.recur.Freq;
import org.dmfs.rfc5545.recur.InvalidRecurrenceRuleException;
import org.dmfs.rfc5545.recur.RecurrenceRule;
import org.dmfs.rfc5545.recur.RecurrenceRuleIterator;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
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
    }

    private static class ParsedMoment {
        boolean allDay;
        LocalDate localDate;
        DateTime rfcDateTime;
        ZoneId zone;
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
            RawEvent master = null;
            Map<LocalDate, RawEvent> overridesByRecDate = new LinkedHashMap<>();
            List<RawEvent> thisAndFutureOverrides = new ArrayList<>();

            for (RawEvent ev : group) {
                if (ev.recurrenceIdVal == null) {
                    if (master == null || ev.sequence >= master.sequence) {
                        master = ev;
                    }
                } else {
                    ParsedMoment recMom = parseMoment(ev.recurrenceIdVal, ev.recurrenceIdParams, calZone, effectiveFallback);
                    if (recMom == null) continue;
                    String range = ev.recurrenceIdParams.get("RANGE");
                    if ("THISANDFUTURE".equalsIgnoreCase(range)) {
                        thisAndFutureOverrides.add(ev);
                    } else {
                        RawEvent existing = overridesByRecDate.get(recMom.localDate);
                        if (existing == null || ev.sequence >= existing.sequence) {
                            overridesByRecDate.put(recMom.localDate, ev);
                        }
                    }
                }
            }

            // Sort THISANDFUTURE overrides by their recurrence date
            LocalDate earliestThisAndFuture = null;
            for (RawEvent taf : thisAndFutureOverrides) {
                ParsedMoment rm = parseMoment(taf.recurrenceIdVal, taf.recurrenceIdParams, calZone, effectiveFallback);
                if (rm != null && (earliestThisAndFuture == null || rm.localDate.isBefore(earliestThisAndFuture))) {
                    earliestThisAndFuture = rm.localDate;
                }
            }

            // 1. Expand master if present and not CANCELLED
            if (master != null && master.dtStartVal != null) {
                ParsedMoment startMom = parseMoment(master.dtStartVal, master.dtStartParams, calZone, effectiveFallback);
                if (startMom == null) {
                    throw new ParseException("Invalid DTSTART: " + master.dtStartVal);
                }
                int spanDays = computeSpanDays(master, startMom, calZone, effectiveFallback);

                // Collect EXDATE local dates
                Set<LocalDate> exDates = new HashSet<>();
                for (int i = 0; i < master.exdateVals.size(); i++) {
                    String[] multi = master.exdateVals.get(i).split(",");
                    for (String v : multi) {
                        ParsedMoment exm = parseMoment(v.trim(), master.exdateParams.get(i), calZone, effectiveFallback);
                        if (exm != null) exDates.add(exm.localDate);
                    }
                }

                // Expand occurrences (master start + RRULE + RDATE)
                List<LocalDate> occDates = expandOccurrences(master, startMom, from, to, spanDays, calZone, effectiveFallback);

                boolean masterCancelled = "CANCELLED".equals(master.status);
                if (!masterCancelled) {
                    String summary = master.summary != null ? master.summary.trim() : "";
                    if (shouldKeepEvent(startMom.allDay, summary)) {
                        for (LocalDate occ : occDates) {
                            if (exDates.contains(occ)) continue;
                            if (overridesByRecDate.containsKey(occ)) continue;
                            if (earliestThisAndFuture != null && !occ.isBefore(earliestThisAndFuture)) continue;
                            emitSpan(result, occ, startMom.allDay ? spanDays : 1, summary, from, to);
                        }
                    }
                }
            }

            // 2. Process single-instance overrides
            for (RawEvent ov : overridesByRecDate.values()) {
                if ("CANCELLED".equals(ov.status)) continue;
                String summary = ov.summary != null ? ov.summary.trim()
                        : (master != null && master.summary != null ? master.summary.trim() : "");
                String dtStartStr = ov.dtStartVal != null ? ov.dtStartVal : ov.recurrenceIdVal;
                Map<String, String> dtStartP = ov.dtStartVal != null ? ov.dtStartParams : ov.recurrenceIdParams;
                ParsedMoment ovStart = parseMoment(dtStartStr, dtStartP, calZone, effectiveFallback);
                if (ovStart == null) continue;

                int spanDays;
                if (ov.dtEndVal != null || ov.durationVal != null) {
                    spanDays = computeSpanDays(ov, ovStart, calZone, effectiveFallback);
                } else if (master != null && master.dtStartVal != null) {
                    ParsedMoment mStart = parseMoment(master.dtStartVal, master.dtStartParams, calZone, effectiveFallback);
                    spanDays = mStart != null ? computeSpanDays(master, mStart, calZone, effectiveFallback) : 1;
                } else {
                    spanDays = 1;
                }

                if (shouldKeepEvent(ovStart.allDay, summary)) {
                    emitSpan(result, ovStart.localDate, ovStart.allDay ? spanDays : 1, summary, from, to);
                }
            }

            // 3. Process THISANDFUTURE overrides
            thisAndFutureOverrides.sort(Comparator.comparingInt(e -> e.sequence));
            for (RawEvent taf : thisAndFutureOverrides) {
                if ("CANCELLED".equals(taf.status)) continue;
                String summary = taf.summary != null ? taf.summary.trim()
                        : (master != null && master.summary != null ? master.summary.trim() : "");
                String dtStartStr = taf.dtStartVal != null ? taf.dtStartVal : taf.recurrenceIdVal;
                Map<String, String> dtStartP = taf.dtStartVal != null ? taf.dtStartParams : taf.recurrenceIdParams;
                ParsedMoment tafStart = parseMoment(dtStartStr, dtStartP, calZone, effectiveFallback);
                if (tafStart == null) continue;

                int spanDays = (taf.dtEndVal != null || taf.durationVal != null)
                        ? computeSpanDays(taf, tafStart, calZone, effectiveFallback)
                        : 1;
                List<LocalDate> occs = expandOccurrences(taf, tafStart, from, to, spanDays, calZone, effectiveFallback);
                if (shouldKeepEvent(tafStart.allDay, summary)) {
                    for (LocalDate occ : occs) {
                        if (overridesByRecDate.containsKey(occ)) continue;
                        emitSpan(result, occ, tafStart.allDay ? spanDays : 1, summary, from, to);
                    }
                }
            }
        }

        return result;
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

    private static List<LocalDate> expandOccurrences(RawEvent ev, ParsedMoment startMom,
                                                     LocalDate from, LocalDate to, int spanDays,
                                                     ZoneId calZone, ZoneId fallbackZone) throws ParseException {
        List<LocalDate> out = new ArrayList<>();
        Set<LocalDate> seen = new HashSet<>();

        if (ev.rruleVal != null && !ev.rruleVal.isEmpty()) {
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
            LocalDate stopAfter = to != null ? to.plusDays(1) : startMom.localDate.plusYears(10);
            int guard = 0;
            while (it.hasNext() && guard < MAX_RRULE_EXPANSIONS) {
                guard++;
                DateTime dt = it.nextDateTime();
                LocalDate d = rfcDateTimeToLocalDate(dt, startMom.allDay, startMom.zone);
                if (d.isAfter(stopAfter)) {
                    break;
                }
                if (seen.add(d)) {
                    out.add(d);
                }
            }
        } else {
            if (seen.add(startMom.localDate)) {
                out.add(startMom.localDate);
            }
        }

        // Add RDATE entries
        for (int i = 0; i < ev.rdateVals.size(); i++) {
            String[] multi = ev.rdateVals.get(i).split(",");
            for (String v : multi) {
                ParsedMoment rm = parseMoment(v.trim(), ev.rdateParams.get(i), calZone, fallbackZone);
                if (rm != null && seen.add(rm.localDate)) {
                    out.add(rm.localDate);
                }
            }
        }

        Collections.sort(out);
        return out;
    }

    private static LocalDate rfcDateTimeToLocalDate(DateTime dt, boolean allDay, ZoneId zone) {
        if (allDay || dt.isFloating() || zone == null) {
            return LocalDate.of(dt.getYear(), dt.getMonth() + 1, dt.getDayOfMonth());
        }
        return Instant.ofEpochMilli(dt.getTimestamp()).atZone(zone).toLocalDate();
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
