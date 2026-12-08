package hk.daymark.clock.system;

import android.app.AlarmManager;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import hk.daymark.clock.BuildConfig;
import hk.daymark.clock.R;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

/**
 * Direct-Boot-safe persistent ring-buffer diagnostic logger for alarm scheduling and delivery.
 */
public final class AlarmLog {
    public static final int MAX_LINES = 300;
    private static final String FILE_NAME = "alarm_diag.log";

    private static final Object LOCK = new Object();
    private static final DateTimeFormatter FMT_LINE =
            DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.US);
    private static final DateTimeFormatter FMT_WALL =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US);
    private static final DateTimeFormatter FMT_WALL_MS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    private AlarmLog() {
    }

    public static String formatLine(long wallMs, ZoneId zone, String tag, String msg) {
        ZoneId z = zone != null ? zone : ZoneId.systemDefault();
        String ts = FMT_LINE.format(Instant.ofEpochMilli(wallMs).atZone(z));
        String t = (tag != null && !tag.isEmpty()) ? tag : "LOG";
        String m = msg != null ? msg.replace('\r', ' ').replace('\n', ' ') : "";
        return ts + " [" + t + "] " + m;
    }

    public static String formatWall(long wallMs, ZoneId zone) {
        ZoneId z = zone != null ? zone : ZoneId.systemDefault();
        return FMT_WALL.format(Instant.ofEpochMilli(wallMs).atZone(z));
    }

    public static String formatWall(long wallMs) {
        return formatWall(wallMs, ZoneId.systemDefault());
    }

    public static String shortId(String s) {
        if (s == null || s.isEmpty()) return "-";
        return s.length() <= 8 ? s : s.substring(0, 8);
    }

    public static List<String> trimLines(List<String> lines, int maxLines) {
        if (lines == null || lines.isEmpty() || maxLines <= 0) {
            return new ArrayList<>();
        }
        if (lines.size() <= maxLines) {
            return new ArrayList<>(lines);
        }
        return new ArrayList<>(lines.subList(lines.size() - maxLines, lines.size()));
    }

    private static File resolveLogFile(Context ctx) {
        if (ctx == null) return null;
        File dir = null;
        try {
            Context dp = ctx.createDeviceProtectedStorageContext();
            if (dp != null) dir = dp.getFilesDir();
        } catch (Throwable ignored) {
        }
        if (dir == null) {
            try {
                dir = ctx.getFilesDir();
            } catch (Throwable ignored) {
            }
        }
        return dir != null ? new File(dir, FILE_NAME) : null;
    }

    public static void d(Context ctx, String tag, String msg) {
        if (ctx == null) return;
        try {
            String line = formatLine(System.currentTimeMillis(), ZoneId.systemDefault(), tag, msg);
            synchronized (LOCK) {
                File f = resolveLogFile(ctx);
                if (f == null) return;
                try (FileOutputStream out = new FileOutputStream(f, true)) {
                    out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                }
                List<String> all = readLinesLocked(f);
                if (all.size() > MAX_LINES) {
                    writeLinesLocked(f, trimLines(all, MAX_LINES));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static List<String> readLines(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        try {
            synchronized (LOCK) {
                File f = resolveLogFile(ctx);
                return trimLines(readLinesLocked(f), MAX_LINES);
            }
        } catch (Throwable ignored) {
            return new ArrayList<>();
        }
    }

    public static void clear(Context ctx) {
        if (ctx == null) return;
        try {
            synchronized (LOCK) {
                File f = resolveLogFile(ctx);
                if (f != null && f.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static List<String> readLinesLocked(File f) {
        List<String> list = new ArrayList<>();
        if (f == null || !f.exists()) return list;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.isEmpty()) list.add(line);
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    private static void writeLinesLocked(File f, List<String> lines) {
        try (java.io.BufferedWriter out = java.nio.file.Files.newBufferedWriter(f.toPath(), StandardCharsets.UTF_8)) {
            for (String line : lines) {
                out.write(line);
                out.newLine();
            }
        } catch (Throwable ignored) {
        }
    }

    public static String buildFullReport(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            long nowWall = System.currentTimeMillis();
            ZoneId zone = ZoneId.systemDefault();
            String channel = BuildConfig.ENABLE_IN_APP_UPDATE ? "direct" : "play";

            sb.append("App: ").append(BuildConfig.VERSION_NAME)
                    .append(" (").append(BuildConfig.VERSION_CODE).append(") ")
                    .append(channel).append('\n');
            sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    .append(", Android ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("Clock: ").append(FMT_WALL_MS.format(Instant.ofEpochMilli(nowWall).atZone(zone)))
                    .append(" ").append(zone.getId())
                    .append(", uptime=").append(SystemClock.elapsedRealtime() / 1000L).append("s\n");

            boolean exact = AlarmScheduler.canScheduleExact(ctx);
            boolean notif = AlarmScheduler.areNotificationsEnabled(ctx);
            AlarmScheduler.LockDisplayStatus lds = AlarmScheduler.checkLockDisplay(ctx);
            boolean batteryUnrestricted = false;
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    batteryUnrestricted = pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
                }
            } catch (Throwable ignored) {
            }
            boolean unlocked = Store.isUserUnlocked(ctx);

            sb.append("Perms: exact=").append(exact)
                    .append(", notif=").append(notif)
                    .append(", lockDisplay=").append(lds.name())
                    .append(", batteryUnrestricted=").append(batteryUnrestricted)
                    .append(", unlocked=").append(unlocked).append('\n');

            String sysNext = "none";
            try {
                AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                AlarmManager.AlarmClockInfo next = am != null ? am.getNextAlarmClock() : null;
                if (next != null) {
                    sysNext = formatWall(next.getTriggerTime(), zone);
                }
            } catch (Throwable ignored) {
            }
            sb.append("System nextAlarmClock: ").append(sysNext).append('\n');

            TicketBook book = Store.loadTicketBook(ctx);
            sb.append("Pending (").append(book.pending.size()).append("):\n");
            if (book.pending.isEmpty()) {
                sb.append("  (none)\n");
            } else {
                for (Ticket t : book.pending.values()) {
                    sb.append("  - key=").append(t.key)
                            .append(" date=").append(t.date)
                            .append(" due=").append(formatWall(t.due, zone))
                            .append(" reg=").append(t.registered)
                            .append(" nap=").append(t.nap)
                            .append(" ver=").append(t.scheduleVersion)
                            .append(" label=").append(t.label != null ? t.label : "")
                            .append('\n');
                }
            }

            sb.append("Active (").append(book.active.size()).append("):\n");
            if (book.active.isEmpty()) {
                sb.append("  (none)\n");
            } else {
                for (Ticket t : book.active.values()) {
                    sb.append("  - tok=").append(shortId(t.token))
                            .append(" key=").append(t.key)
                            .append(" date=").append(t.date)
                            .append(" started=").append(formatWall(t.started, zone))
                            .append(" label=").append(t.label != null ? t.label : "")
                            .append('\n');
                }
            }

            List<String> lines = readLines(ctx);
            sb.append('\n');
            if (lines.isEmpty()) {
                sb.append(ctx.getString(R.string.debug_log_empty));
            } else {
                sb.append("--- 事件日志（最新在前，共 ").append(lines.size()).append(" 条）---\n");
                for (int i = lines.size() - 1; i >= 0; i--) {
                    sb.append(lines.get(i));
                    if (i > 0) sb.append('\n');
                }
            }
        } catch (Throwable t) {
            sb.append("Report error: ").append(t.getMessage());
        }
        return sb.toString();
    }
}
