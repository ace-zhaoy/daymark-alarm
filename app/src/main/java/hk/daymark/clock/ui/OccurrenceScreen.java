package hk.daymark.clock.ui;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import hk.daymark.clock.R;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.State;

/** Edit a specific upcoming occurrence, or choose a new date for a completed once alarm. */
final class OccurrenceScreen implements NavHost.Screen {
    private final NavHost host;
    private final String alarmId;
    private final boolean reuse;
    private LocalDate date;
    private int hour;
    private int minute;

    OccurrenceScreen(NavHost host, Alarm alarm, LocalDate occurrence, ZoneId zone) {
        this.host = host;
        this.alarmId = alarm.id;
        this.reuse = occurrence == null;
        LocalDate today = LocalDate.now(zone);
        this.date = reuse ? today : occurrence;
        ZonedDateTime t = DateRules.triggerTime(alarm, date, zone);
        if (reuse && !t.toInstant().isAfter(Instant.now())) date = today.plusDays(1);
        this.hour = reuse ? alarm.hour : t.getHour();
        this.minute = reuse ? alarm.minute : t.getMinute();
    }

    @Override public View buildView() {
        Context ctx = host.activity();
        State state = host.state();
        Alarm a = state.findAlarm(alarmId);
        ZoneId zone = ZoneId.systemDefault();
        Instant now = Instant.now();
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PAPER);
        root.addView(Ui.subPageBar(ctx, ctx.getString(reuse ? R.string.ring_again : R.string.change_next_time),
                host::popScreen, 0, null, null));
        if (a == null) return root;
        ScrollView scroll = new ScrollView(ctx);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout col = Ui.contentColumn(ctx);
        scroll.addView(col);
        String oldTime = Ui.formatTime(ctx, a.hour, a.minute);
        col.addView(Ui.noticePanel(ctx, false, Ui.alarmLabel(ctx, a), reuse
                ? ctx.getString(R.string.previous_once, a.date, oldTime)
                : ctx.getString(R.string.original_time, Ui.formatMonthDayWeekday(ctx, date), oldTime)));

        LinearLayout fields = Ui.cardGroup(ctx);
        col.addView(Ui.fieldLabel(ctx, ctx.getString(reuse ? R.string.next : R.string.change_next_time)));
        String dayText = Ui.formatMonthDayWeekday(ctx, date);
        if (reuse) {
            Ui.addCardRow(ctx, fields, 0, ctx.getString(R.string.date), dayText, null, true, v ->
                    new DatePickerDialog(ctx, (picker, y, m, d) -> {
                        date = LocalDate.of(y, m + 1, d);
                        host.refreshUi();
                    }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth()).show());
        }
        String time = Ui.formatTime(ctx, hour, minute);
        Ui.addCardRow(ctx, fields, 0, ctx.getString(R.string.occurrence_time), time, null, true, v ->
                new TimePickerDialog(ctx, (picker, h, m) -> {
                    hour = h;
                    minute = m;
                    host.refreshUi();
                }, hour, minute, DateFormat.is24HourFormat(ctx)).show());
        col.addView(fields);

        boolean future = DateRules.triggerTime(date, hour, minute, zone).toInstant().isAfter(now);
        DateRules.NextOccurrence next = reuse ? null : DateRules.nextOccurrence(a, state, now, zone);
        boolean available = reuse ? DateRules.needsOnceDate(a, now, zone) : next != null && next.date.equals(date);
        boolean conflict = reuse && ruleSkips(a, state);
        String detail;
        if (!available) detail = ctx.getString(R.string.occurrence_changed);
        else if (!future) detail = ctx.getString(R.string.past_time);
        else if (reuse) detail = ctx.getString(conflict ? R.string.reuse_conflict : R.string.once_stops);
        else detail = recoveryText(ctx, a, state, date, zone);
        col.addView(Ui.noticePanel(ctx, !available || !future || conflict, dayText + " " + time, detail));
        boolean changed = reuse || next == null || hour != next.trigger.getHour() || minute != next.trigger.getMinute();
        int action = reuse ? (conflict ? R.string.ring_anyway : R.string.enable_this_once) : R.string.save_this_time;
        root.addView(Ui.bottomActionBar(ctx, Ui.primaryButton(ctx, ctx.getString(action), available && future && changed,
                v -> save(conflict))));
        return root;
    }

    static String recoveryText(Context ctx, Alarm a, State state, LocalDate date, ZoneId zone) {
        DateRules.NextOccurrence after = DateRules.nextAfterDay(a, state, date, zone);
        if (after == null) return ctx.getString(R.string.follows_regular);
        String day = Ui.formatMonthDayWeekday(ctx, after.date);
        String time = Ui.formatTime(ctx, after.trigger.getHour(), after.trigger.getMinute());
        return ctx.getString(a.occurrenceTimes.containsKey(after.date.toString()) ? R.string.next_adjustment : R.string.resumes_at, day, time);
    }

    private boolean ruleSkips(Alarm a, State state) {
        Alarm probe = a.copy();
        probe.date = date.toString();
        probe.enabled = true;
        probe.overrides.clear();
        return !DateRules.evaluateDay(probe, state, date).ringsByRule;
    }

    private void save(boolean confirmedException) {
        State state = host.state();
        Alarm a = state.findAlarm(alarmId);
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        boolean saved;
        if (reuse) {
            Alarm replacement = DateRules.reuseOnce(a, state, date, hour, minute,
                    a != null && confirmedException && ruleSkips(a, state), now, zone);
            saved = replacement != null;
            if (saved) state.alarms.set(state.alarms.indexOf(a), replacement);
        } else {
            saved = DateRules.changeNextTime(a, state, date, hour, minute, now, zone);
        }
        if (!saved) {
            host.showToast(host.activity().getString(R.string.occurrence_changed));
            host.refreshUi();
            return;
        }
        host.requestNotificationPermissionIfNeeded();
        host.saveAndReconcileKeepingAnchor(AlarmsTab.alarmCardAnchorTag(alarmId));
        host.popScreen();
    }
}
