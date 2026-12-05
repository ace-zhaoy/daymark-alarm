package hk.daymark.clock.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import hk.daymark.clock.R;
import hk.daymark.clock.RingActivity;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;
import hk.daymark.clock.system.AlarmScheduler;

public final class AlarmsTab {
    private AlarmsTab() {
    }

    public static String alarmCardAnchorTag(String alarmId) {
        return "alarm_card:" + alarmId;
    }

    public static View build(NavHost host) {
        Context ctx = host.activity();
        State state = host.state();
        TicketBook book = Store.loadTicketBook(ctx);
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = now.atZone(zone).toLocalDate();

        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(Ui.PAPER);
        LinearLayout col = Ui.contentColumn(ctx);
        sv.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Top header: brand + date + "我的闹钟" + "+" button
        View plusBtn = Ui.darkSquareActionButton(ctx, R.drawable.ui_plus,
                ctx.getString(R.string.new_alarm), v -> host.openNewAlarm());
        col.addView(Ui.rootHeader(ctx, ctx.getString(R.string.my_alarms), plusBtn));

        // Active ringing banner if any alarm is currently ringing
        if (!book.active.isEmpty()) {
            LinearLayout ringBanner = Ui.cardGroup(ctx);
            LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rblp.bottomMargin = Ui.dp(ctx, 10);
            ringBanner.setLayoutParams(rblp);
            TextView openTxt = Ui.text(ctx, ctx.getString(R.string.open_ring_controls), 13, Ui.GREEN, Ui.TF_MEDIUM);
            Ui.addCardRow(ctx, ringBanner, R.drawable.ui_bell_ring,
                    ctx.getString(R.string.ringing),
                    book.active.size() + " · " + ctx.getString(R.string.stop),
                    openTxt, true, v -> {
                        Intent i = new Intent(ctx, RingActivity.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        ctx.startActivity(i);
                    });
            col.addView(ringBanner);
        }

        List<Alarm> sorted = state.sortedAlarms();
        if (sorted.isEmpty()) {
            buildEmptyHome(host, ctx, state, col);
            return sv;
        }

        // Find overall next alarm event (comparing regular next + pending naps)
        Alarm heroAlarm = null;
        DateRules.NextOccurrence heroNext = null;
        Ticket heroNap = null;
        long earliestMs = Long.MAX_VALUE;
        boolean hasAnyEnabled = false;

        for (Alarm a : sorted) {
            if (!a.enabled) continue;
            hasAnyEnabled = true;

            Ticket nap = DateRules.findPendingNap(a, book, now);
            if (nap != null && nap.due < earliestMs) {
                earliestMs = nap.due;
                heroAlarm = a;
                heroNap = nap;
                heroNext = null;
            }

            DateRules.NextOccurrence next = DateRules.nextOccurrence(a, state, now, zone);
            if (next != null) {
                long ms = next.trigger.toInstant().toEpochMilli();
                if (ms < earliestMs) {
                    earliestMs = ms;
                    heroAlarm = a;
                    heroNext = next;
                    heroNap = null;
                }
            }
        }

        // 1. Dark pine Hero Card
        boolean exactAllowed = AlarmScheduler.canScheduleExact(ctx);
        col.addView(buildHeroCard(ctx, state, heroAlarm, heroNext, heroNap, exactAllowed, zone));

        // 2. Permission warning card (if any enabled alarm & exact or lock-display restricted)
        if (hasAnyEnabled) {
            if (!exactAllowed) {
                LinearLayout warn = Ui.cardGroup(ctx);
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                wlp.topMargin = Ui.dp(ctx, 10);
                warn.setLayoutParams(wlp);
                TextView fixTv = Ui.text(ctx, ctx.getString(R.string.repair), 13, Ui.GREEN, Ui.TF_MEDIUM);
                Ui.addCardRow(ctx, warn, R.drawable.ui_shield_check,
                        ctx.getString(R.string.exact) + " · " + ctx.getString(R.string.pending),
                        ctx.getString(R.string.permission_hint),
                        fixTv, true, v -> SettingsTab.openExactAlarmSettings(host));
                col.addView(warn);
            } else {
                AlarmScheduler.LockDisplayStatus lds = AlarmScheduler.checkLockDisplay(ctx);
                if (lds != AlarmScheduler.LockDisplayStatus.READY) {
                    LinearLayout warn = Ui.cardGroup(ctx);
                    LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    wlp.topMargin = Ui.dp(ctx, 10);
                    warn.setLayoutParams(wlp);
                    TextView setTv = Ui.text(ctx, ctx.getString(R.string.settings), 13, Ui.GREEN, Ui.TF_MEDIUM);
                    Ui.addCardRow(ctx, warn, R.drawable.ui_shield_check,
                            ctx.getString(R.string.fullscreen),
                            SettingsTab.lockDisplayMessage(ctx, lds),
                            setTv, true, v -> SettingsTab.openLockDisplayFix(host, lds));
                    col.addView(warn);
                }
            }
        }

        // 3. "接下来五天" + "看日历"
        Alarm refAlarm = heroAlarm;
        if (refAlarm == null) {
            for (Alarm a : sorted) {
                if (a.enabled) {
                    refAlarm = a;
                    break;
                }
            }
        }
        if (refAlarm == null) refAlarm = sorted.get(0);

        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.five),
                ctx.getString(R.string.see_calendar), v -> host.switchTab(1)));
        col.addView(buildFiveDaysStrip(host, ctx, state, refAlarm, today));

        // 4. "闹钟列表"
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.alarm_list), null, null));

        for (int i = 0; i < sorted.size(); i++) {
            Alarm a = sorted.get(i);
            View card = buildAlarmCard(host, ctx, state, book, a, now, zone);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.topMargin = Ui.dp(ctx, 7);
            card.setLayoutParams(clp);
            col.addView(card);
        }

        return sv;
    }

    private static void buildEmptyHome(NavHost host, Context ctx, State state, LinearLayout col) {
        LinearLayout emptyCard = new LinearLayout(ctx);
        emptyCard.setOrientation(LinearLayout.VERTICAL);
        emptyCard.setBackground(Ui.rounded(ctx, Ui.MINT, 17));
        emptyCard.setPadding(Ui.dp(ctx, 15), Ui.dp(ctx, 14), Ui.dp(ctx, 15), Ui.dp(ctx, 14));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Ui.dp(ctx, 4);
        emptyCard.setLayoutParams(elp);

        TextView t = Ui.text(ctx, ctx.getString(R.string.no_alarm), 22, Ui.GREEN, Ui.TF_MEDIUM);
        emptyCard.addView(t);

        TextView hint = Ui.text(ctx, ctx.getString(R.string.empty_hint), 13, Ui.MUTED, Ui.TF_REGULAR);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Ui.dp(ctx, 6);
        hlp.bottomMargin = Ui.dp(ctx, 14);
        hint.setLayoutParams(hlp);
        emptyCard.addView(hint);

        TextView btn = Ui.primaryButton(ctx, ctx.getString(R.string.new_alarm), true, v -> host.openNewAlarm());
        emptyCard.addView(btn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(emptyCard);

        // "可用假期"
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.available), null, null));
        LinearLayout hkCard = Ui.cardGroup(ctx);
        Source hk = state.sources.get(Source.HK_ID);
        String hkSub = ctx.getString(R.string.offline);
        if (hk != null && !hk.years.isEmpty()) {
            int first = hk.years.iterator().next();
            int last = first;
            for (int y : hk.years) last = y;
            if (first != 2025 || last != 2027) {
                hkSub = first + "–" + last + " · " + ctx.getString(R.string.gov);
            }
        }
        Ui.addCardRow(ctx, hkCard, R.drawable.ui_landmark,
                ctx.getString(R.string.hk), hkSub,
                null, true, v -> host.openHkOfficialDetail());
        col.addView(hkCard);
    }

    private static View buildHeroCard(Context ctx, State state, Alarm heroAlarm,
                                      DateRules.NextOccurrence heroNext, Ticket heroNap,
                                      boolean exactAllowed, ZoneId zone) {
        LinearLayout hero = new LinearLayout(ctx);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(Ui.rounded(ctx, Ui.PINE, 17));
        hero.setPadding(Ui.dp(ctx, 15), Ui.dp(ctx, 14), Ui.dp(ctx, 15), Ui.dp(ctx, 14));

        String headerLabel = exactAllowed
                ? ctx.getString(R.string.next)
                : ctx.getString(R.string.expected);
        hero.addView(Ui.text(ctx, headerLabel, 13, Color.parseColor("#CBD7CC"), Ui.TF_MEDIUM));

        if (heroAlarm == null || (heroNext == null && heroNap == null)) {
            TextView noneTv = Ui.text(ctx, ctx.getString(R.string.none), 22, Ui.CREAM, Ui.TF_MEDIUM);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(ctx, 10);
            nlp.bottomMargin = Ui.dp(ctx, 4);
            noneTv.setLayoutParams(nlp);
            hero.addView(noneTv);
            return hero;
        }

        int dispHour, dispMin;
        LocalDate dispDate;
        if (heroNap != null) {
            java.time.ZonedDateTime zdt = Instant.ofEpochMilli(heroNap.due).atZone(zone);
            dispHour = zdt.getHour();
            dispMin = zdt.getMinute();
            dispDate = zdt.toLocalDate();
        } else {
            dispHour = heroNext.trigger.getHour();
            dispMin = heroNext.trigger.getMinute();
            dispDate = heroNext.date;
        }

        // Middle row: 53sp time on left + 72dp ClockDialView on right
        LinearLayout mid = new LinearLayout(ctx);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(ctx, 2);
        mid.setLayoutParams(mlp);

        TextView timeTv = Ui.timeText(ctx, Ui.formatTime(ctx, dispHour, dispMin), 53, Ui.CREAM);
        timeTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mid.addView(timeTv);

        ClockDialView dial = new ClockDialView(ctx);
        dial.setTime(dispHour, dispMin);
        mid.addView(dial, new LinearLayout.LayoutParams(Ui.dp(ctx, 72), Ui.dp(ctx, 72)));
        hero.addView(mid);

        // Date · Label (15sp CREAM)
        String lblLine = Ui.formatMonthDayWeekday(ctx, dispDate) + " · " + Ui.alarmLabel(ctx, heroAlarm);
        if (heroNap != null) {
            lblLine = lblLine + " · " + ctx.getString(R.string.snoozed);
        }
        TextView lblTv = Ui.text(ctx, lblLine, 15, Ui.CREAM, Ui.TF_MEDIUM);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = Ui.dp(ctx, 2);
        lblTv.setLayoutParams(llp);
        hero.addView(lblTv);

        // Optional gold skip explanation or uncovered year notice (12sp GOLD)
        String goldText = null;
        if (heroNext != null) {
            if (heroNext.uncovered) {
                goldText = ctx.getString(R.string.unknown_year, heroNext.date.getYear());
            } else if (heroNext.skippedBefore != null) {
                goldText = Ui.formatSkipBanner(ctx, state, heroNext.skippedBefore);
            }
        }
        if (goldText != null && !goldText.isEmpty()) {
            TextView gTv = Ui.text(ctx, goldText, 12, Ui.GOLD, Ui.TF_REGULAR);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.topMargin = Ui.dp(ctx, 6);
            gTv.setLayoutParams(glp);
            hero.addView(gTv);
        }

        return hero;
    }

    private static View buildFiveDaysStrip(NavHost host, Context ctx, State state, Alarm refAlarm, LocalDate today) {
        LinearLayout strip = new LinearLayout(ctx);
        strip.setOrientation(LinearLayout.HORIZONTAL);

        for (int i = 0; i < 5; i++) {
            LocalDate d = today.plusDays(i);
            DayEval eval = DateRules.evaluateDay(refAlarm, state, d);
            boolean isToday = (i == 0);

            int bg;
            int statusColor;
            String statusText;

            if (isToday) {
                bg = Ui.MINT;
                statusColor = Ui.GREEN;
                statusText = ctx.getString(R.string.today);
            } else if (!refAlarm.enabled) {
                bg = Ui.SURFACE;
                statusColor = Ui.MUTED;
                statusText = ctx.getString(R.string.closed);
            } else if (eval.ringsByRule) {
                bg = Ui.MINT;
                statusColor = Ui.GREEN;
                statusText = eval.primaryKind() == DayEval.ReasonKind.EXTRA
                        ? ctx.getString(R.string.extra)
                        : ctx.getString(R.string.rings);
            } else {
                DayEval.ReasonKind k = eval.primaryKind();
                if (k == DayEval.ReasonKind.SKIP
                        || ((k == DayEval.ReasonKind.HOLIDAY
                             || k == DayEval.ReasonKind.LEAVE
                             || k == DayEval.ReasonKind.SHARED)
                            && DateRules.isScheduledBase(refAlarm, state, d))) {
                    bg = Ui.PEACH;
                    statusColor = Ui.OCHRE;
                    statusText = ctx.getString(R.string.skip);
                } else {
                    bg = Ui.SURFACE;
                    statusColor = Ui.MUTED;
                    statusText = ctx.getString(R.string.rest);
                }
            }

            LinearLayout tile = new LinearLayout(ctx);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(Ui.bordered(ctx, bg, Ui.EDGE, 1, 13));
            tile.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 7), Ui.dp(ctx, 4), Ui.dp(ctx, 7));
            tile.setClickable(true);
            tile.setFocusable(true);
            tile.setOnClickListener(v -> host.openDayDetail(d, null));

            TextView wkTv = Ui.text(ctx, Ui.formatWeekday(ctx, d), 11, Ui.MUTED, Ui.TF_REGULAR);
            wkTv.setGravity(Gravity.CENTER);
            tile.addView(wkTv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView num = Ui.text(ctx, String.valueOf(d.getDayOfMonth()), 18, Ui.INK, Ui.TF_MEDIUM);
            num.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(ctx, 2);
            nlp.bottomMargin = Ui.dp(ctx, 2);
            num.setLayoutParams(nlp);
            tile.addView(num);
            TextView stTv = Ui.text(ctx, statusText, 11, statusColor, Ui.TF_MEDIUM);
            stTv.setGravity(Gravity.CENTER);
            tile.addView(stTv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tlp.leftMargin = Ui.dp(ctx, 4);
            strip.addView(tile, tlp);
        }
        return strip;
    }

    private static View buildAlarmCard(NavHost host, Context ctx, State state, TicketBook book,
                                       Alarm alarm, Instant now, ZoneId zone) {
        LinearLayout card = Ui.cardGroup(ctx);
        final String alarmId = alarm.id;
        final String anchorTag = alarmCardAnchorTag(alarmId);
        card.setTag(anchorTag);

        // Upper section: clickable left (time + label + schedule) & right Switch
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(ctx, 13), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 6));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        left.setClickable(true);
        left.setFocusable(true);
        left.setOnClickListener(v -> host.openEditAlarm(alarm.id));

        LinearLayout timeLabelRow = new LinearLayout(ctx);
        timeLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        timeLabelRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView timeTv = Ui.timeText(ctx, Ui.formatTime(ctx, alarm.hour, alarm.minute), 31,
                alarm.enabled ? Ui.INK : Ui.MUTED);
        timeLabelRow.addView(timeTv);

        TextView labelTv = Ui.text(ctx, Ui.alarmLabel(ctx, alarm), 14,
                alarm.enabled ? Ui.INK : Ui.MUTED, Ui.TF_MEDIUM);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.leftMargin = Ui.dp(ctx, 9);
        labelTv.setLayoutParams(llp);
        timeLabelRow.addView(labelTv);
        left.addView(timeLabelRow);

        TextView schedTv = Ui.text(ctx, Ui.formatAlarmScheduleSummary(ctx, alarm), 12, Ui.MUTED, Ui.TF_REGULAR);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(ctx, 3);
        schedTv.setLayoutParams(slp);
        left.addView(schedTv);
        top.addView(left);

        Switch sw = new Switch(ctx);
        sw.setChecked(alarm.enabled);
        sw.setContentDescription(ctx.getString(R.string.enabled) + " " + Ui.alarmLabel(ctx, alarm));
        sw.setOnCheckedChangeListener((btn, checked) -> {
            Alarm live = host.state().findAlarm(alarmId);
            if (live != null && live.enabled != checked) {
                live.enabled = checked;
                live.scheduleVersion++;
                host.saveAndReconcileKeepingAnchor(anchorTag);
            }
        });
        top.addView(sw);
        card.addView(top);

        // Lower section: status + skip_next / undo action
        DateRules.NextOccurrence next = DateRules.nextOccurrence(alarm, state, now, zone);
        Ticket pendingNap = DateRules.findPendingNap(alarm, book, now);
        boolean canUndo = DateRules.canUndoSkip(alarm, book, now, zone);

        String nextStatus;
        boolean hasUpcoming = false;
        if (!alarm.enabled) {
            if (alarm.isOnce() && alarm.date != null && alarm.history != null
                    && alarm.history.containsKey(alarm.date)
                    && (alarm.rearmedDates == null || !alarm.rearmedDates.contains(alarm.date))) {
                String h = alarm.history.get(alarm.date);
                if ("fired".equals(h)) nextStatus = ctx.getString(R.string.fired);
                else if ("missed".equals(h)) nextStatus = ctx.getString(R.string.missed);
                else if ("skipped".equals(h)) nextStatus = ctx.getString(R.string.skipped);
                else nextStatus = ctx.getString(R.string.closed);
            } else {
                nextStatus = ctx.getString(R.string.closed);
            }
        } else if (pendingNap != null && (next == null || pendingNap.due <= next.trigger.toInstant().toEpochMilli())) {
            java.time.ZonedDateTime nz = Instant.ofEpochMilli(pendingNap.due).atZone(zone);
            nextStatus = ctx.getString(R.string.snoozed) + " "
                    + Ui.formatMonthDayWeekday(ctx, nz.toLocalDate()) + " "
                    + Ui.formatTime(ctx, nz.getHour(), nz.getMinute());
            hasUpcoming = true;
        } else if (next != null) {
            nextStatus = ctx.getString(R.string.next) + " "
                    + Ui.formatMonthDayWeekday(ctx, next.date) + " "
                    + Ui.formatTime(ctx, next.trigger.getHour(), next.trigger.getMinute());
            hasUpcoming = true;
        } else if (alarm.isOnce() && alarm.date != null && alarm.history != null && alarm.history.containsKey(alarm.date)) {
            String h = alarm.history.get(alarm.date);
            if ("fired".equals(h)) nextStatus = ctx.getString(R.string.fired);
            else if ("missed".equals(h)) nextStatus = ctx.getString(R.string.missed);
            else if ("skipped".equals(h)) nextStatus = ctx.getString(R.string.skipped);
            else nextStatus = ctx.getString(R.string.none);
        } else {
            nextStatus = ctx.getString(R.string.none);
        }

        LinearLayout bottom = new LinearLayout(ctx);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(Ui.dp(ctx, 13), Ui.dp(ctx, 2), Ui.dp(ctx, 12), Ui.dp(ctx, 9));

        TextView statusTv = Ui.text(ctx, nextStatus, 12, Ui.MUTED, Ui.TF_REGULAR);
        statusTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottom.addView(statusTv);

        if (canUndo) {
            TextView undoBtn = Ui.text(ctx, ctx.getString(R.string.undo), 12, Ui.GREEN, Ui.TF_MEDIUM);
            undoBtn.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6));
            undoBtn.setClickable(true);
            undoBtn.setFocusable(true);
            undoBtn.setOnClickListener(v -> {
                synchronized (Store.class) {
                    Alarm live = host.state().findAlarm(alarmId);
                    TicketBook curBook = Store.loadTicketBook(ctx);
                    if (live == null || !DateRules.undoSkip(live, curBook, Instant.now(), ZoneId.systemDefault())) return;
                    Store.saveTicketBook(ctx, curBook);
                }
                host.saveAndReconcileKeepingAnchor(anchorTag);
            });
            bottom.addView(undoBtn);
        } else if (hasUpcoming) {
            TextView skipBtn = Ui.text(ctx, ctx.getString(R.string.skip_next), 12, Ui.GREEN, Ui.TF_MEDIUM);
            skipBtn.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6));
            skipBtn.setClickable(true);
            skipBtn.setFocusable(true);
            skipBtn.setOnClickListener(v -> {
                synchronized (Store.class) {
                    State curState = host.state();
                    Alarm live = curState.findAlarm(alarmId);
                    TicketBook curBook = Store.loadTicketBook(ctx);
                    if (live == null || !DateRules.skipNext(live, curState, curBook, Instant.now(), ZoneId.systemDefault())) return;
                    Store.saveTicketBook(ctx, curBook);
                }
                host.saveAndReconcileKeepingAnchor(anchorTag);
            });
            bottom.addView(skipBtn);
        }

        card.addView(bottom);

        // Optional ochre uncovered year notice line (matching 34-年份未覆盖.png)
        if (next != null && next.uncovered) {
            TextView uncovTv = Ui.text(ctx, ctx.getString(R.string.unknown_year, next.date.getYear()),
                    12, Ui.OCHRE, Ui.TF_REGULAR);
            uncovTv.setPadding(Ui.dp(ctx, 13), 0, Ui.dp(ctx, 12), Ui.dp(ctx, 9));
            card.addView(uncovTv);
        }

        return card;
    }
}
