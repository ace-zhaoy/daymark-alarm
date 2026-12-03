package hk.daymark.clock.data;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import hk.daymark.clock.logic.WorkdayMatcher;

public final class PhoneCalendarReader {
    private PhoneCalendarReader() {
    }

    public static class DeviceCalendar {
        public final long id;
        public final String displayName;
        public final String accountName;
        public final String accountType;
        public final String timeZone;

        public DeviceCalendar(long id, String displayName, String accountName, String accountType, String timeZone) {
            this.id = id;
            this.displayName = displayName != null ? displayName : "";
            this.accountName = accountName != null ? accountName : "";
            this.accountType = accountType != null ? accountType : "";
            this.timeZone = timeZone != null ? timeZone : "";
        }

        public String identity() {
            return accountName + "\n" + accountType + "\n" + displayName;
        }
    }

    public static class ReadResult {
        public final boolean ok;
        public final String errorKind; // "permission", "missing", "read"
        public final TreeMap<String, List<String>> days;

        public ReadResult(boolean ok, String errorKind, TreeMap<String, List<String>> days) {
            this.ok = ok;
            this.errorKind = errorKind;
            this.days = days;
        }
    }

    public static boolean hasPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    public static List<DeviceCalendar> listCalendars(Context ctx) {
        List<DeviceCalendar> list = new ArrayList<>();
        if (!hasPermission(ctx)) return list;
        String[] projection = new String[]{
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.ACCOUNT_TYPE,
                CalendarContract.Calendars.CALENDAR_TIME_ZONE
        };
        try (Cursor c = ctx.getContentResolver().query(
                CalendarContract.Calendars.CONTENT_URI, projection, null, null,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME + " ASC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    list.add(new DeviceCalendar(
                            c.getLong(0),
                            c.getString(1),
                            c.getString(2),
                            c.getString(3),
                            c.getString(4)
                    ));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static DeviceCalendar findCalendar(Context ctx, String idStr, String expectedIdentity) {
        long targetId;
        try {
            targetId = Long.parseLong(idStr);
        } catch (Exception e) {
            return null;
        }
        for (DeviceCalendar dc : listCalendars(ctx)) {
            if (dc.id == targetId) {
                if (expectedIdentity != null && !expectedIdentity.isEmpty()
                        && !expectedIdentity.equals(dc.identity())) {
                    return null;
                }
                return dc;
            }
        }
        return null;
    }

    public static ReadResult readCalendarDays(Context ctx, String calendarIdStr, String expectedIdentity,
                                              LocalDate from, LocalDate to) {
        if (!hasPermission(ctx)) {
            return new ReadResult(false, "permission", null);
        }
        DeviceCalendar cal = findCalendar(ctx, calendarIdStr, expectedIdentity);
        if (cal == null) {
            return new ReadResult(false, "missing", null);
        }

        // Expand query window by +-2 days to safely cover timezone shifts and UTC all-day boundaries
        long startMillis = from.minusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long endMillis = to.plusDays(3).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();

        Uri.Builder builder = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(builder, startMillis);
        ContentUris.appendId(builder, endMillis);

        String[] projection = new String[]{
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.STATUS,
                CalendarContract.Instances.EVENT_TIMEZONE,
                CalendarContract.Instances.CALENDAR_TIME_ZONE
        };

        String selection = CalendarContract.Instances.CALENDAR_ID + " = ?";
        String[] selectionArgs = new String[]{String.valueOf(cal.id)};

        TreeMap<String, List<String>> result = new TreeMap<>();
        ZoneId deviceZone = ZoneId.systemDefault();

        try (Cursor c = ctx.getContentResolver().query(
                builder.build(), projection, selection, selectionArgs,
                CalendarContract.Instances.BEGIN + " ASC")) {
            if (c == null) {
                return new ReadResult(false, "read", null);
            }
            while (c.moveToNext()) {
                int status = c.getInt(4);
                if (status == CalendarContract.Events.STATUS_CANCELED) {
                    continue;
                }
                long begin = c.getLong(0);
                long end = c.getLong(1);
                String title = c.getString(2);
                if (title == null) title = "";
                title = title.trim();
                boolean allDay = c.getInt(3) == 1;
                String eventTz = c.getString(5);
                String calTz = c.getString(6);

                if (allDay) {
                    LocalDate sDate = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate();
                    LocalDate eDateExcl = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate();
                    LocalDate eDate = eDateExcl.isAfter(sDate) ? eDateExcl.minusDays(1) : sDate;

                    LocalDate clampedS = sDate.isBefore(from) ? from : sDate;
                    LocalDate clampedE = eDate.isAfter(to) ? to : eDate;
                    LocalDate cur = clampedS;
                    while (!cur.isAfter(clampedE)) {
                        addTitle(result, cur.toString(), title);
                        cur = cur.plusDays(1);
                    }
                } else {
                    if (!WorkdayMatcher.isMakeupWorkdayTitle(title)) {
                        continue;
                    }
                    ZoneId z = resolveTimedZone(eventTz, calTz != null && !calTz.isEmpty() ? calTz : cal.timeZone, deviceZone);
                    LocalDate startDay = Instant.ofEpochMilli(begin).atZone(z).toLocalDate();
                    if (!startDay.isBefore(from) && !startDay.isAfter(to)) {
                        addTitle(result, startDay.toString(), title);
                    }
                }
            }
            return new ReadResult(true, "", result);
        } catch (Exception e) {
            return new ReadResult(false, "read", null);
        }
    }

    private static ZoneId resolveTimedZone(String eventTz, String calTz, ZoneId fallback) {
        ZoneId ez = parseZone(eventTz);
        if (ez != null && !isUtcZone(ez)) {
            return ez;
        }
        ZoneId cz = parseZone(calTz);
        if (cz != null && !isUtcZone(cz)) {
            return cz;
        }
        return fallback;
    }

    private static boolean isUtcZone(ZoneId z) {
        String id = z.getId();
        return "UTC".equalsIgnoreCase(id) || "GMT".equalsIgnoreCase(id)
                || "Z".equalsIgnoreCase(id) || "Etc/UTC".equalsIgnoreCase(id)
                || "Etc/GMT".equalsIgnoreCase(id);
    }

    private static ZoneId parseZone(String tz) {
        if (tz == null || tz.trim().isEmpty()) return null;
        try {
            return ZoneId.of(tz.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static void addTitle(TreeMap<String, List<String>> map, String day, String title) {
        List<String> list = map.computeIfAbsent(day, k -> new ArrayList<>());
        if (!list.contains(title)) {
            list.add(title);
        }
    }
}
