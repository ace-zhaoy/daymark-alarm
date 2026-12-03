package hk.daymark.clock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

import java.time.LocalDate;
import java.time.ZoneId;

import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;
import hk.daymark.clock.system.AlarmScheduler;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = pm != null
                ? pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "daymark:alarm-rx")
                : null;
        if (wl != null) {
            wl.acquire(15_000L);
        }
        try {
            if (AlarmScheduler.ACTION_STOP.equals(action)) {
                String token = intent.getStringExtra(AlarmScheduler.EXTRA_TOKEN);
                RingService.stopTicket(context, token);
                return;
            }
            if (AlarmScheduler.ACTION_SNOOZE.equals(action)) {
                String token = intent.getStringExtra(AlarmScheduler.EXTRA_TOKEN);
                RingService.snoozeTicket(context, token);
                return;
            }
            if (AlarmScheduler.ACTION_FIRE.equals(action)) {
                handleFire(context, intent);
            }
        } finally {
            if (wl != null && wl.isHeld()) {
                wl.release();
            }
        }
    }

    private void handleFire(Context ctx, Intent intent) {
        String key = intent.getStringExtra(AlarmScheduler.EXTRA_KEY);
        String token = intent.getStringExtra(AlarmScheduler.EXTRA_TOKEN);
        if (key == null || token == null) return;

        long nowWall = System.currentTimeMillis();
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        ZoneId zone = ZoneId.systemDefault();

        TicketBook book = Store.loadTicketBook(ctx);
        Ticket t = book.pending.get(key);
        if (t == null || !token.equals(t.token)) {
            return;
        }

        State state = Store.loadState(ctx);
        Alarm a = state.findAlarm(t.alarm);
        if (a == null || !a.enabled || a.scheduleVersion != t.scheduleVersion) {
            book.pending.remove(key);
            Store.saveTicketBook(ctx, book);
            AlarmScheduler.reconcile(ctx, false);
            return;
        }

        LocalDate bizDate;
        try {
            bizDate = LocalDate.parse(t.date);
        } catch (Exception e) {
            book.pending.remove(key);
            Store.saveTicketBook(ctx, book);
            return;
        }

        // Verify rule still allows ringing on bizDate
        DayEval eval = DateRules.evaluateDay(a, state, bizDate);
        if (!eval.ringsByRule) {
            book.pending.remove(key);
            Store.saveTicketBook(ctx, book);
            AlarmScheduler.reconcile(ctx, false);
            return;
        }

        if (!t.nap) {
            long expectedDue = DateRules.triggerTime(bizDate, a.hour, a.minute, zone).toInstant().toEpochMilli();
            if (expectedDue != t.due || DateRules.isConsumed(a, t.date)) {
                book.pending.remove(key);
                Store.saveTicketBook(ctx, book);
                AlarmScheduler.reconcile(ctx, false);
                return;
            }
        }

        // Early arrival: re-register and wait
        if (nowWall < t.due - AlarmScheduler.EARLY_TOLERANCE_MS) {
            AlarmScheduler.registerAlarm(ctx, t, nowWall, nowElapsed);
            return;
        }

        // Late by >= 10 minutes: mark missed
        if (nowWall - t.due >= AlarmScheduler.LATE_WINDOW_MS) {
            book.pending.remove(key);
            Store.saveTicketBook(ctx, book);
            if (!t.nap) {
                Store.recordReceipt(ctx, a.id, t.date, "missed", a.scheduleVersion);
            }
            AlarmScheduler.reconcile(ctx, false);
            return;
        }

        // Valid trigger! Move ticket to active
        book.pending.remove(key);
        t.started = nowWall;
        t.label = a.label;
        t.tone = a.tone;
        t.volume = a.volume;
        t.delay = a.snooze;
        t.vibrating = a.vibrate;
        book.active.put(t.token, t);
        Store.saveTicketBook(ctx, book);

        if (!t.nap) {
            Store.recordReceipt(ctx, a.id, t.date, "fired", a.scheduleVersion);
        }

        // Reconcile next alarms without disturbing other registered alarms
        AlarmScheduler.reconcile(ctx, false);

        // Start foreground RingService
        Intent svc = new Intent(ctx, RingService.class);
        svc.setAction(AlarmScheduler.ACTION_FIRE);
        svc.putExtra(AlarmScheduler.EXTRA_TOKEN, t.token);
        ctx.startForegroundService(svc);
    }
}
