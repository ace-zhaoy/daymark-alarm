package hk.daymark.clock.system;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import hk.daymark.clock.AlarmReceiver;
import hk.daymark.clock.MainActivity;
import hk.daymark.clock.R;
import hk.daymark.clock.RingService;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

public final class AlarmScheduler {
    public static final String CHANNEL_ID = "alarm-ring";
    public static final long LATE_WINDOW_MS = 10 * 60_000L; // 10 minutes
    public static final long AUTO_STOP_MS = 10 * 60_000L;   // 10 minutes
    public static final long EARLY_TOLERANCE_MS = 5_000L;

    public static final String ACTION_FIRE = "hk.daymark.clock.ACTION_FIRE";
    public static final String ACTION_STOP = "hk.daymark.clock.ACTION_STOP";
    public static final String ACTION_SNOOZE = "hk.daymark.clock.ACTION_SNOOZE";
    public static final String ACTION_ACTIVE_CHANGED = "hk.daymark.clock.ACTION_ACTIVE_CHANGED";

    public static final String EXTRA_KEY = "key";
    public static final String EXTRA_TOKEN = "token";

    private AlarmScheduler() {
    }

    public static void ensureNotificationChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                ctx.getString(R.string.ring_channel),
                NotificationManager.IMPORTANCE_HIGH
        );
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
        ch.setBypassDnd(true);
        nm.createNotificationChannel(ch);
    }

    public static boolean canScheduleExact(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    public static boolean areNotificationsEnabled(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        if (!nm.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public enum LockDisplayStatus {
        READY,
        NOTIFICATIONS_OFF,
        CHANNEL_OFF,
        IMPORTANCE_LOW,
        FULLSCREEN_DENIED,
        INSTALL_PERMISSION_MISSING,
        DND_TOTAL_SILENCE
    }

    public static LockDisplayStatus checkLockDisplay(Context ctx) {
        ensureNotificationChannel(ctx);
        if (!areNotificationsEnabled(ctx)) {
            return LockDisplayStatus.NOTIFICATIONS_OFF;
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return LockDisplayStatus.NOTIFICATIONS_OFF;

        NotificationChannel ch = nm.getNotificationChannel(CHANNEL_ID);
        if (ch != null) {
            if (ch.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                return LockDisplayStatus.CHANNEL_OFF;
            }
            if (ch.getImportance() < NotificationManager.IMPORTANCE_HIGH) {
                return LockDisplayStatus.IMPORTANCE_LOW;
            }
        }

        if (Build.VERSION.SDK_INT >= 34) {
            if (!nm.canUseFullScreenIntent()) {
                return LockDisplayStatus.FULLSCREEN_DENIED;
            }
        } else if (Build.VERSION.SDK_INT >= 29) {
            if (ctx.checkSelfPermission(android.Manifest.permission.USE_FULL_SCREEN_INTENT)
                    != PackageManager.PERMISSION_GRANTED) {
                return LockDisplayStatus.INSTALL_PERMISSION_MISSING;
            }
        }

        try {
            int filter = nm.getCurrentInterruptionFilter();
            if (filter == NotificationManager.INTERRUPTION_FILTER_NONE) {
                return LockDisplayStatus.DND_TOTAL_SILENCE;
            }
        } catch (Exception ignored) {
        }

        return LockDisplayStatus.READY;
    }

    public static void reconcile(Context ctx, boolean forceReregister) {
        reconcile(ctx, forceReregister, false, false);
    }

    public static void reconcileOnBoot(Context ctx) {
        reconcile(ctx, true, true, false);
    }

    public static void reconcileOnTimeChange(Context ctx) {
        reconcile(ctx, true, false, true);
    }

    private static void reconcile(Context ctx, boolean forceReregister, boolean isBoot, boolean isTimeChange) {
        synchronized (Store.class) {
            long nowWall = System.currentTimeMillis();
            long nowElapsed = SystemClock.elapsedRealtime();
            ZoneId zone = ZoneId.systemDefault();
            boolean unlocked = Store.isUserUnlocked(ctx);
            State state = unlocked ? Store.loadCredentialState(ctx) : Store.loadBootPlan(ctx);
            TicketBook book = Store.loadTicketBook(ctx);
            Map<String, Ticket> oldPending = book.pending;
            int oldActive = book.active.size();
            int oldSkipped = book.skippedNaps.size();
            boolean stateChanged = prepareTickets(ctx, state, book, nowWall, nowElapsed, zone, isBoot, isTimeChange);
            boolean bookChanged = oldActive != book.active.size() || oldSkipped != book.skippedNaps.size();

            // Persist receipts together with the tickets they consume, before arming the system.
            if (!Store.saveTicketBook(ctx, book)) {
                AlarmLog.d(ctx, "RECONCILE", "failed to persist tickets");
                return;
            }
            if (stateChanged) Store.saveReconciledState(ctx, state, book, unlocked);
            if (oldActive != book.active.size()) RingService.notifyActiveChanged(ctx);

            for (Map.Entry<String, Ticket> entry : oldPending.entrySet()) {
                Ticket replacement = book.pending.get(entry.getKey());
                if (replacement == null || !entry.getValue().token.equals(replacement.token)) {
                    cancelAlarm(ctx, entry.getKey());
                    bookChanged = true;
                }
            }

            boolean exactAllowed = canScheduleExact(ctx);
            boolean regChanged = false;
            for (Ticket t : book.pending.values()) {
                if (!exactAllowed) {
                    if (t.registered) {
                        cancelAlarm(ctx, t.key);
                        t.registered = false;
                        regChanged = true;
                    }
                } else if (forceReregister || !t.registered) {
                    regChanged |= refreshRegistration(ctx, t, nowWall, nowElapsed);
                }
            }
            if (regChanged) Store.saveTicketBook(ctx, book);
            if (forceReregister || isBoot || isTimeChange || stateChanged || bookChanged || regChanged) {
                AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                AlarmLog.d(ctx, "RECONCILE", "force=" + forceReregister
                        + " boot=" + isBoot
                        + " timeChg=" + isTimeChange
                        + " exact=" + exactAllowed
                        + " pending=" + book.pending.size()
                        + " active=" + book.active.size()
                        + " sysNext=" + nextSystemAlarmSummary(am));
            }
        }
    }

    /** Plan ticket and history changes before registering them with AlarmManager. */
    static boolean prepareTickets(Context ctx, State state, TicketBook book, long nowWall, long nowElapsed,
                                  ZoneId zone, boolean isBoot, boolean isTimeChange) {
        Instant nowInstant = Instant.ofEpochMilli(nowWall);
        boolean stateChanged = false;
        // 1. On boot, clear interrupted active alarms from previous boot session
        if (isBoot && !book.active.isEmpty()) {
            book.active.clear();
        }

        // 2. Clean invalid/expired active tickets
        Iterator<Map.Entry<String, Ticket>> actIt = book.active.entrySet().iterator();
        while (actIt.hasNext()) {
            Ticket t = actIt.next().getValue();
            Alarm a = state.findAlarm(t.alarm);
            boolean invalid = (a == null || !a.enabled || a.scheduleVersion != t.scheduleVersion);
            if (!invalid) {
                try {
                    invalid = t.date == null || !DateRules.evaluateDay(a, state, LocalDate.parse(t.date)).ringsByRule;
                } catch (java.time.DateTimeException e) {
                    invalid = true;
                }
            }
            boolean expired = t.started > 0 && t.ringingAge(nowWall, nowElapsed) >= AUTO_STOP_MS;
            if (invalid || expired) {
                actIt.remove();
            }
        }

        // 3. Clean expired or invalidated skipped naps
        Iterator<Map.Entry<String, Ticket>> skipIt = book.skippedNaps.entrySet().iterator();
        while (skipIt.hasNext()) {
            Ticket t = skipIt.next().getValue();
            Alarm a = state.findAlarm(t.alarm);
            if (a == null || !a.enabled || a.scheduleVersion != t.scheduleVersion || t.due <= nowWall) {
                skipIt.remove();
            }
        }

        // 4. Inspect existing pending tickets for overdue / missed / clock-jump / invalidation
        Map<String, Ticket> keptNaps = new LinkedHashMap<>();
        Map<String, Ticket> keptOverdueRegular = new LinkedHashMap<>();

        for (Map.Entry<String, Ticket> e : book.pending.entrySet()) {
            Ticket t = e.getValue();
            Alarm a = state.findAlarm(t.alarm);
            if (a == null || !a.enabled || a.scheduleVersion != t.scheduleVersion) {
                continue;
            }

            LocalDate bizDate;
            try {
                bizDate = LocalDate.parse(t.date);
            } catch (Exception ex) {
                continue;
            }
            DayEval dayEval = DateRules.evaluateDay(a, state, bizDate);
            if (!dayEval.ringsByRule) {
                continue;
            }
            if (!t.nap && DateRules.triggerTime(a, bizDate, zone).toInstant().toEpochMilli() != t.due) {
                continue;
            }

            if (t.due <= nowWall) {
                boolean jumpedForward = isTimeChange && t.dueElapsed > 0 && nowElapsed < t.dueElapsed;
                boolean tooLate = (nowWall - t.due >= LATE_WINDOW_MS);

                if (jumpedForward || tooLate) {
                    if (!t.nap && !DateRules.isConsumed(a, t.date)) {
                        book.recordOutcome(a, t.date, "missed");
                        stateChanged = true;
                        AlarmLog.d(ctx, "MISSED", "key=" + t.key
                                + " due=" + AlarmLog.formatWall(t.due, zone)
                                + " delaySec=" + Math.max(0L, (nowWall - t.due) / 1000L)
                                + " reason=" + (jumpedForward ? "jump" : "late"));
                    }
                } else {
                    // The wall-clock late window also applies across reboot.
                    if (t.nap) {
                        keptNaps.put(e.getKey(), t);
                    } else if (!DateRules.isConsumed(a, t.date)) {
                        keptOverdueRegular.put(e.getKey(), t);
                    }
                }
            } else if (t.nap) {
                keptNaps.put(e.getKey(), t);
            }
        }

        // 5. Mark expired one-time alarms whose date passed without firing (skipped or missed)
        for (Alarm a : state.alarms) {
            a.normalize();
            if (!a.enabled || !a.isOnce() || a.date == null || a.date.isEmpty()) continue;
            if (DateRules.isConsumed(a, a.date)) continue;
            try {
                LocalDate d = LocalDate.parse(a.date);
                long trigMs = DateRules.triggerTime(a, d, zone).toInstant().toEpochMilli();
                if (trigMs <= nowWall) {
                    DayEval eval = DateRules.evaluateDay(a, state, d);
                    if (!eval.ringsByRule) {
                        book.recordOutcome(a, a.date, "skipped");
                        stateChanged = true;
                        AlarmLog.d(ctx, "SKIPPED", "alarm=" + AlarmLog.shortId(a.id)
                                + " due=" + AlarmLog.formatWall(trigMs, zone)
                                + " delaySec=" + Math.max(0L, (nowWall - trigMs) / 1000L));
                    } else if (nowWall - trigMs >= LATE_WINDOW_MS) {
                        // Only mark missed if not active and not in keptOverdueRegular
                        String regKey = Ticket.regularKey(a.id);
                        if (!keptOverdueRegular.containsKey(regKey) && !hasActiveForAlarm(book, a.id, a.date)) {
                            book.recordOutcome(a, a.date, "missed");
                            stateChanged = true;
                            AlarmLog.d(ctx, "MISSED", "alarm=" + AlarmLog.shortId(a.id)
                                    + " due=" + AlarmLog.formatWall(trigMs, zone)
                                    + " delaySec=" + Math.max(0L, (nowWall - trigMs) / 1000L)
                                    + " reason=late");
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // 6. Build desired pending tickets map
        Map<String, Ticket> desired = new LinkedHashMap<>();
        desired.putAll(keptNaps);

        for (Alarm a : state.alarms) {
            if (!a.enabled) continue;
            String regKey = Ticket.regularKey(a.id);

            // If we have a valid delayed regular ticket still inside the 10-min window, keep it!
            if (keptOverdueRegular.containsKey(regKey)) {
                Ticket ov = keptOverdueRegular.get(regKey);
                desired.put(regKey, ov);
                continue;
            }

            DateRules.NextOccurrence next = DateRules.nextOccurrence(a, state, nowInstant, zone);
            if (next == null) {
                // A consumed one-time alarm stays enabled through playback and every snooze.
                if (a.isOnce() && DateRules.isConsumed(a, a.date)
                        && !hasTicketFor(book.active.values(), a.id)
                        && !hasTicketFor(keptNaps.values(), a.id)
                        && !book.skippedNaps.containsKey(a.id)) {
                    a.enabled = false;
                    stateChanged = true;
                }
                continue;
            }

            long dueMs = next.trigger.toInstant().toEpochMilli();
            String dateStr = next.date.toString();
            String token = Ticket.regularToken(regKey, dateStr, dueMs, a.scheduleVersion);

            Ticket existing = book.pending.get(regKey);
            if (existing != null
                    && token.equals(existing.token)
                    && existing.due == dueMs) {
                // Refresh metadata (label/tone/volume/delay/vibrate) without resetting registered status!
                existing.label = a.label;
                existing.tone = a.tone;
                existing.volume = a.volume;
                existing.delay = a.snooze;
                existing.vibrating = a.vibrate;
                desired.put(regKey, existing);
            } else {
                Ticket t = new Ticket();
                t.alarm = a.id;
                t.date = dateStr;
                t.label = a.label;
                t.tone = a.tone;
                t.key = regKey;
                t.token = token;
                t.due = dueMs;
                t.started = 0L;
                t.volume = a.volume;
                t.delay = a.snooze;
                t.vibrating = a.vibrate;
                t.nap = false;
                t.scheduleVersion = a.scheduleVersion;
                t.registered = false;
                t.dueElapsed = nowElapsed + Math.max(0L, dueMs - nowWall);
                desired.put(regKey, t);
            }
        }

        book.pending = desired;
        return stateChanged;
    }

    private static boolean hasTicketFor(Iterable<Ticket> tickets, String alarmId) {
        for (Ticket t : tickets) {
            if (alarmId.equals(t.alarm)) return true;
        }
        return false;
    }

    public static boolean changeSkip(Context ctx, State current, String alarmId, boolean undo) {
        synchronized (Store.class) {
            Alarm alarm = current.findAlarm(alarmId);
            if (alarm == null) return false;
            TicketBook book = Store.loadTicketBook(ctx);
            Instant now = Instant.now();
            ZoneId zone = ZoneId.systemDefault();
            boolean changed = undo ? DateRules.undoSkip(alarm, book, now, zone)
                    : DateRules.skipNext(alarm, current, book, now, zone);
            if (!changed || !Store.saveTicketBook(ctx, book)) return false;
            Ticket skipped = book.skippedNaps.get(alarmId);
            if (!undo && skipped != null) cancelAlarm(ctx, skipped.key);
            return true;
        }
    }

    public static void finishRinging(Context ctx, String token, boolean snooze) {
        synchronized (Store.class) {
            TicketBook book = Store.loadTicketBook(ctx);
            if (book.active.isEmpty()) return;
            String key = token == null || token.isEmpty() ? book.active.keySet().iterator().next() : token;
            Ticket target = book.active.remove(key);
            if (target == null) return;
            if (snooze) {
                // Remove the active ticket and publish its replacement in the same commit.
                scheduleNap(ctx, book, target);
            } else {
                Store.saveTicketBook(ctx, book);
            }
            reconcile(ctx, false);
        }
    }

    private static void scheduleNap(Context ctx, TicketBook book, Ticket sourceTicket) {
        long nowWall = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        int delayMin = sourceTicket.delay > 0 ? sourceTicket.delay : 5;
        long dueMs = nowWall + delayMin * 60_000L;

        Ticket nap = new Ticket();
        nap.alarm = sourceTicket.alarm;
        nap.date = sourceTicket.date;
        nap.label = sourceTicket.label;
        nap.tone = sourceTicket.tone;
        nap.key = Ticket.napKey(sourceTicket.alarm, sourceTicket.date);
        nap.token = Ticket.napToken(nap.key, dueMs, sourceTicket.scheduleVersion);
        nap.due = dueMs;
        nap.started = 0L;
        nap.volume = sourceTicket.volume;
        nap.delay = delayMin;
        nap.vibrating = sourceTicket.vibrating;
        nap.nap = true;
        nap.scheduleVersion = sourceTicket.scheduleVersion;
        nap.registered = false;
        nap.dueElapsed = nowElapsed + delayMin * 60_000L;

        book.skippedNaps.remove(sourceTicket.alarm);
        book.pending.put(nap.key, nap);
        if (!Store.saveTicketBook(ctx, book)) return;

        if (canScheduleExact(ctx) && refreshRegistration(ctx, nap, nowWall, nowElapsed)) {
            Store.saveTicketBook(ctx, book);
        }
        AlarmLog.d(ctx, "NAP", "key=" + nap.key
                + " due=" + AlarmLog.formatWall(dueMs)
                + " delayMin=" + delayMin
                + " ok=" + nap.registered);
    }

    private static boolean hasActiveForAlarm(TicketBook book, String alarmId, String day) {
        for (Ticket t : book.active.values()) {
            if (alarmId.equals(t.alarm) && day.equals(t.date)) return true;
        }
        return false;
    }

    /** Attempts registration and reports whether the ticket book needs another commit. */
    public static boolean refreshRegistration(Context ctx, Ticket ticket, long nowWall, long nowElapsed) {
        return ticket.recordRegistration(registerAlarm(ctx, ticket), nowWall, nowElapsed);
    }

    private static boolean registerAlarm(Context ctx, Ticket ticket) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            AlarmLog.d(ctx, "REGISTER", "key=" + ticket.key + " due=" + AlarmLog.formatWall(ticket.due) + " ok=false err=am-null");
            return false;
        }
        try {
            PendingIntent firePi = buildFirePendingIntent(ctx, ticket.key, ticket.token);
            PendingIntent showPi = buildShowPendingIntent(ctx, ticket.key);
            AlarmManager.AlarmClockInfo info = new AlarmManager.AlarmClockInfo(ticket.due, showPi);
            am.setAlarmClock(info, firePi);
            AlarmLog.d(ctx, "REGISTER", "key=" + ticket.key
                    + " due=" + AlarmLog.formatWall(ticket.due)
                    + " ok=true sysNext=" + nextSystemAlarmSummary(am));
            return true;
        } catch (SecurityException se) {
            AlarmLog.d(ctx, "REGISTER", "key=" + ticket.key
                    + " due=" + AlarmLog.formatWall(ticket.due)
                    + " ok=false err=SecurityException:" + se.getMessage()
                    + " sysNext=" + nextSystemAlarmSummary(am));
            return false;
        } catch (Exception e) {
            AlarmLog.d(ctx, "REGISTER", "key=" + ticket.key
                    + " due=" + AlarmLog.formatWall(ticket.due)
                    + " ok=false err=" + e.getClass().getSimpleName() + ":" + e.getMessage()
                    + " sysNext=" + nextSystemAlarmSummary(am));
            return false;
        }
    }

    public static void cancelAlarm(Context ctx, String key) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = buildFirePendingIntent(ctx, key, "");
        am.cancel(pi);
        pi.cancel();

        boolean legacyCancelled = false;
        Intent legacyIntent = new Intent(ctx, AlarmReceiver.class);
        legacyIntent.setAction(ACTION_FIRE);
        PendingIntent legacyPi = PendingIntent.getBroadcast(
                ctx,
                requestCodeFor(key),
                legacyIntent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
        );
        if (legacyPi != null) {
            am.cancel(legacyPi);
            legacyPi.cancel();
            legacyCancelled = true;
        }
        AlarmLog.d(ctx, "CANCEL", "key=" + key + (legacyCancelled ? " legacy=true" : ""));
    }

    private static String nextSystemAlarmSummary(AlarmManager am) {
        if (am == null) return "none";
        try {
            AlarmManager.AlarmClockInfo next = am.getNextAlarmClock();
            return next != null ? AlarmLog.formatWall(next.getTriggerTime()) : "none";
        } catch (Throwable t) {
            return "err";
        }
    }

    private static PendingIntent buildFirePendingIntent(Context ctx, String key, String token) {
        Intent intent = new Intent(ctx, AlarmReceiver.class);
        intent.setAction(ACTION_FIRE);
        intent.setData(Uri.parse("daymark://alarm/" + Uri.encode(key != null ? key : "")));
        intent.putExtra(EXTRA_KEY, key);
        intent.putExtra(EXTRA_TOKEN, token);
        intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        return PendingIntent.getBroadcast(
                ctx,
                requestCodeFor(key),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static PendingIntent buildShowPendingIntent(Context ctx, String key) {
        Intent intent = new Intent(ctx, MainActivity.class);
        intent.setData(Uri.parse("daymark://show/" + Uri.encode(key != null ? key : "")));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(
                ctx,
                requestCodeFor("show:" + key),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    public static int requestCodeFor(String key) {
        return (key != null ? key.hashCode() : 0) & 0x7FFFFFFF;
    }
}
