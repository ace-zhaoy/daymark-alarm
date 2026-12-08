package hk.daymark.clock.ui;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import hk.daymark.clock.R;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.logic.DaySummary;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.State;

/**
 * Calendar tab (13-全部闹钟日历, 14-闹钟筛选, 15-单条闹钟日历)
 * and Day Detail screen (16-单日安排, 17-多闹钟加响预览, 33-周日补班).
 * Preserves scroll position (exact scrollY + visible day offset) across DayDetail visits!
 */
public class CalendarTab {
    private String scopeAlarmId = null; // null = all alarms
    private YearMonth displayedMonth = YearMonth.now();
    private MonthPagerView activePager = null;

    public View build(NavHost host) {
        Context ctx = host.activity();
        State state = host.state();
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = now.atZone(zone).toLocalDate();

        List<Alarm> allSorted = state.sortedAlarms();
        Alarm scopedSingle = null;
        if (scopeAlarmId != null) {
            scopedSingle = state.findAlarm(scopeAlarmId);
            if (scopedSingle == null) scopeAlarmId = null;
        }
        List<Alarm> scoped = scopedSingle != null ? Collections.singletonList(scopedSingle) : allSorted;

        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(Ui.PAPER);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 16));
        sv.addView(outer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Top section (with 20dp horizontal padding)
        LinearLayout topPad = new LinearLayout(ctx);
        topPad.setOrientation(LinearLayout.VERTICAL);
        topPad.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), 0);
        topPad.addView(Ui.rootHeader(ctx, ctx.getString(R.string.agenda), null));

        // Scope filter row: "查看范围" ... "全部闹钟 ▾"
        LinearLayout scopeRow = new LinearLayout(ctx);
        scopeRow.setOrientation(LinearLayout.HORIZONTAL);
        scopeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp.bottomMargin = Ui.dp(ctx, 4);
        scopeRow.setLayoutParams(srlp);

        TextView scopeLbl = Ui.text(ctx, ctx.getString(R.string.calendar_scope), 13, Ui.MUTED, Ui.TF_REGULAR);
        scopeLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        scopeRow.addView(scopeLbl);

        String scopeText = scopedSingle == null
                ? ctx.getString(R.string.all_alarms)
                : (Ui.formatTime(ctx, scopedSingle.hour, scopedSingle.minute) + " · " + Ui.alarmLabel(ctx, scopedSingle));
        TextView scopeBtn = Ui.text(ctx, scopeText + " ▾", 13, Ui.GREEN, Ui.TF_MEDIUM);
        scopeBtn.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6));
        scopeBtn.setClickable(true);
        scopeBtn.setFocusable(true);
        scopeBtn.setOnClickListener(v -> showScopeDialog(host, allSorted));
        scopeRow.addView(scopeBtn);
        topPad.addView(scopeRow);
        outer.addView(topPad);

        if (allSorted.isEmpty()) {
            activePager = null;
            LinearLayout pad = new LinearLayout(ctx);
            pad.setOrientation(LinearLayout.VERTICAL);
            pad.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 10), Ui.dp(ctx, 20), 0);
            pad.addView(Ui.noticePanel(ctx, false, null, ctx.getString(R.string.no_alarms_yet)));
            outer.addView(pad);
            return sv;
        }

        // Full-bleed horizontal MonthPagerView (14dp padding inside pager so side cards peek!)
        MonthPagerView pager = new MonthPagerView(ctx);
        pager.setListener(new MonthPagerView.Listener() {
            @Override
            public void onMonthChanged(YearMonth ym) {
                displayedMonth = ym;
            }

            @Override
            public void onDateClicked(LocalDate date) {
                host.openDayDetail(date, scopeAlarmId);
            }

            @Override
            public void onTitleClicked(YearMonth current) {
                LocalDate def = current.atDay(1);
                new DatePickerDialog(ctx, (view, y, m, d) -> {
                    YearMonth ym = YearMonth.of(y, m + 1);
                    displayedMonth = ym;
                    pager.jumpToMonth(ym, false);
                }, def.getYear(), def.getMonthValue() - 1, def.getDayOfMonth()).show();
            }
        });
        pager.bind(state, scoped, today, displayedMonth);
        activePager = pager;
        outer.addView(pager, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Bottom 30-day agenda list (20dp horizontal padding)
        LinearLayout agendaPad = new LinearLayout(ctx);
        agendaPad.setOrientation(LinearLayout.VERTICAL);
        agendaPad.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), 0);
        agendaPad.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.future_30), null, null));

        LinearLayout listCard = Ui.cardGroup(ctx);
        for (int i = 0; i < 30; i++) {
            LocalDate d = today.plusDays(i);
            StringBuilder lines = new StringBuilder();
            for (Alarm a : scoped) {
                if (lines.length() > 0) lines.append("\n");
                DayEval eval = DateRules.evaluateDay(a, state, d);
                String status = Ui.formatDayReasonDetail(ctx, state, a, d, eval, now, zone, true);
                lines.append(Ui.occurrenceTime(ctx, a, d, zone))
                        .append(" · ")
                        .append(Ui.alarmLabel(ctx, a))
                        .append("   ")
                        .append(status);
            }
            Ui.addCardRow(ctx, listCard, 0,
                    Ui.formatMonthDayWeekday(ctx, d), lines.toString(),
                    null, true, v -> host.openDayDetail(d, scopeAlarmId));
        }
        agendaPad.addView(listCard);
        outer.addView(agendaPad);

        return sv;
    }

    public boolean isInteracting() {
        return activePager != null && activePager.isUserScrolling();
    }

    public void runWhenIdle(Runnable action) {
        if (action == null) return;
        if (activePager != null) {
            activePager.runWhenIdle(action);
        } else {
            action.run();
        }
    }

    private void showScopeDialog(NavHost host, List<Alarm> sorted) {
        Context ctx = host.activity();
        String[] labels = new String[sorted.size() + 1];
        labels[0] = ctx.getString(R.string.all_alarms);
        for (int i = 0; i < sorted.size(); i++) {
            Alarm a = sorted.get(i);
            labels[i + 1] = Ui.formatTime(ctx, a.hour, a.minute) + " · " + Ui.alarmLabel(ctx, a);
        }
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.cal_select)
                .setItems(labels, (d, which) -> {
                    scopeAlarmId = which == 0 ? null : sorted.get(which - 1).id;
                    host.refreshUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- Day Detail Screen (16-单日安排, 17-多闹钟加响预览, 33-周日补班) ----

    public static class DayDetailScreen implements NavHost.Screen {
        private final NavHost host;
        private final LocalDate date;
        private final Set<String> selectedIds = new LinkedHashSet<>();
        private Integer chosenAction = null; // 0 = default, 1 = extra, 2 = skip

        public DayDetailScreen(NavHost host, LocalDate date, String preselectedAlarmId) {
            this.host = host;
            this.date = date;

            List<Alarm> sorted = host.state().sortedAlarms();
            if (preselectedAlarmId != null) {
                Alarm a = host.state().findAlarm(preselectedAlarmId);
                if (a != null && a.enabled) {
                    selectedIds.add(a.id);
                }
            } else if (sorted.size() == 1 && sorted.get(0).enabled) {
                // Spec: if only 1 alarm exists and is enabled, auto-select it
                selectedIds.add(sorted.get(0).id);
            }
            syncChoiceFromSelection();
        }

        private void syncChoiceFromSelection() {
            if (selectedIds.isEmpty()) {
                chosenAction = null;
                return;
            }
            String dk = date.toString();
            Integer common = null;
            boolean first = true;
            for (String id : selectedIds) {
                Alarm a = host.state().findAlarm(id);
                if (a == null || !a.enabled) continue;
                int act;
                if (!a.overrides.containsKey(dk)) act = 0;
                else if (Boolean.TRUE.equals(a.overrides.get(dk))) act = 1;
                else act = 2;

                if (first) {
                    common = act;
                    first = false;
                } else if (common != null && common != act) {
                    common = null; // Disagreement -> no default radio checked
                    break;
                }
            }
            chosenAction = common;
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            State state = host.state();
            Instant now = Instant.now();
            ZoneId zone = ZoneId.systemDefault();
            List<Alarm> sorted = state.sortedAlarms();

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.day_details),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Mint date header
            DaySummary summary = DaySummary.forDate(state, Store.loadTicketBook(ctx), date, now, zone);
            col.addView(Ui.noticePanel(ctx, false,
                    Ui.formatMonthDayWeekday(ctx, date),
                    String.join(" ", Ui.dayCountLines(ctx, summary)).trim() + "\n" + ctx.getString(R.string.day_hint)));

            // Count enabled alarms and currently selected enabled alarms
            int enabledCount = 0;
            int selectedEnabledCount = 0;
            for (Alarm a : sorted) {
                if (a.enabled) {
                    enabledCount++;
                    if (selectedIds.contains(a.id)) selectedEnabledCount++;
                }
            }
            boolean allSelected = enabledCount > 0 && selectedEnabledCount == enabledCount;

            col.addView(Ui.sectionHeader(ctx,
                    ctx.getString(R.string.target_count, selectedEnabledCount),
                    allSelected ? ctx.getString(R.string.clear_targets) : ctx.getString(R.string.select_targets),
                    v -> {
                        if (allSelected) {
                            selectedIds.clear();
                        } else {
                            for (Alarm a : sorted) {
                                if (a.enabled) selectedIds.add(a.id);
                            }
                        }
                        if (chosenAction == null) syncChoiceFromSelection();
                        host.refreshUi();
                    }));

            // Alarm checklist card
            LinearLayout targetCard = Ui.cardGroup(ctx);
            for (Alarm a : sorted) {
                DayEval eval = DateRules.evaluateDay(a, state, date);
                String status = Ui.formatDayReasonDetail(ctx, state, a, date, eval, now, zone, true);
                String time = Ui.occurrenceTime(ctx, a, date, zone);
                if (a.enabled && summary.naps.containsKey(a.id)) {
                    java.time.ZonedDateTime nap = summary.naps.get(a.id).atZone(zone);
                    status = ctx.getString(R.string.snoozed) + " " + Ui.formatTime(ctx, nap.getHour(), nap.getMinute()) + " · " + status;
                }
                String title = time + " · " + Ui.alarmLabel(ctx, a);
                boolean checked = a.enabled && selectedIds.contains(a.id);
                Ui.addCheckRow(ctx, targetCard, title, status, checked, a.enabled, (btn, isChecked) -> {
                    if (isChecked) selectedIds.add(a.id);
                    else selectedIds.remove(a.id);
                    if (selectedIds.isEmpty()) chosenAction = null;
                    host.refreshUi();
                });
            }
            col.addView(targetCard);

            // "当日选择" radio group
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.day_options), null, null));
            LinearLayout optCard = Ui.cardGroup(ctx);
            Ui.addRadioRow(ctx, optCard, ctx.getString(R.string.day_default), null,
                    Integer.valueOf(0).equals(chosenAction), () -> {
                        chosenAction = 0;
                        host.refreshUi();
                    });
            Ui.addRadioRow(ctx, optCard, ctx.getString(R.string.day_add), null,
                    Integer.valueOf(1).equals(chosenAction), () -> {
                        chosenAction = 1;
                        host.refreshUi();
                    });
            Ui.addRadioRow(ctx, optCard, ctx.getString(R.string.day_minus), null,
                    Integer.valueOf(2).equals(chosenAction), () -> {
                        chosenAction = 2;
                        host.refreshUi();
                    });
            col.addView(optCard);

            // Per-alarm preview panel when targets & action selected
            boolean canApply = selectedEnabledCount > 0 && chosenAction != null;
            if (canApply) {
                String dk = date.toString();
                StringBuilder prevLines = new StringBuilder();
                for (Alarm a : sorted) {
                    if (!a.enabled || !selectedIds.contains(a.id)) continue;
                    Alarm probe = a.copy();
                    if (chosenAction == 0) probe.overrides.remove(dk);
                    else if (chosenAction == 1) probe.overrides.put(dk, Boolean.TRUE);
                    else probe.overrides.put(dk, Boolean.FALSE);
                    DayEval eval = DateRules.evaluateDay(probe, state, date);
                    String res = Ui.formatDayReasonDetail(ctx, state, probe, date, eval, now, zone, false);
                    if (prevLines.length() > 0) prevLines.append("\n");
                    prevLines.append(Ui.occurrenceTime(ctx, probe, date, zone))
                            .append(" · ").append(Ui.alarmLabel(ctx, a))
                            .append("   ").append(res);
                }
                LinearLayout prevPanel = Ui.noticePanel(ctx, false, ctx.getString(R.string.preview), prevLines.toString());
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                plp.topMargin = Ui.dp(ctx, 10);
                prevPanel.setLayoutParams(plp);
                col.addView(prevPanel);
            }

            root.addView(sv);

            TextView applyBtn = Ui.primaryButton(ctx, ctx.getString(R.string.apply_day), canApply, v -> apply());
            root.addView(Ui.bottomActionBar(ctx, applyBtn));
            return root;
        }

        private void apply() {
            if (chosenAction == null) return;
            String dk = date.toString();
            boolean changed = host.saveAndReconcile(state -> {
                boolean modified = false;
                Boolean choice = chosenAction == 0 ? null : chosenAction == 1;
                for (Alarm a : state.alarms) {
                    if (!a.enabled || !selectedIds.contains(a.id)) continue;
                    if (java.util.Objects.equals(a.overrides.get(dk), choice) && !dk.equals(a.undoDate)) continue;
                    if (choice == null) a.overrides.remove(dk);
                    else a.overrides.put(dk, choice);
                    if (dk.equals(a.undoDate)) {
                        a.undoDate = null;
                        a.undoChoice = null;
                    }
                    modified = true;
                }
                return modified;
            });
            if (changed) {
                host.showToast(host.activity().getString(R.string.apply_ok));
            }
            host.popScreen();
        }
    }
}
