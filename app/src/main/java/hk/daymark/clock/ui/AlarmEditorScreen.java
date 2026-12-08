package hk.daymark.clock.ui;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

import hk.daymark.clock.data.Store;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import hk.daymark.clock.R;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.system.ToneHelper;

/**
 * Full alarm creation / editing screen + its child screens:
 * - Sound & Snooze (08-声音与贪睡, 09-系统铃声选择)
 * - Alarm Holiday Sources & Private Leaves (10-闹钟的假期清单)
 */
public class AlarmEditorScreen implements NavHost.Screen {
    private final NavHost host;
    private final Alarm previous; // null when creating new
    private final Alarm draft;
    private boolean manualOnceDate;
    private boolean customModeSelected;

    public AlarmEditorScreen(NavHost host, Alarm existing) {
        this.host = host;
        if (existing != null) {
            this.previous = existing.copy();
            this.draft = existing.copy();
            this.manualOnceDate = existing.isOnce();
            this.customModeSelected = !existing.isOnce()
                    && existing.mask != Alarm.MASK_DAILY
                    && existing.mask != Alarm.MASK_WORKDAYS;
        } else {
            this.previous = null;
            this.draft = new Alarm();
            LocalTime lt = LocalTime.now();
            this.draft.hour = lt.getHour();
            this.draft.minute = lt.getMinute();
            this.draft.label = host.activity().getString(R.string.default_label);
            this.draft.mask = Alarm.MASK_WORKDAYS;
            this.draft.date = LocalDate.now().toString();
            this.draft.enabled = true;
            this.draft.volume = 75;
            this.draft.vibrate = true;
            this.draft.snooze = 5;
            this.draft.tone = "";
            this.draft.sources.add(Source.HK_ID);
            this.manualOnceDate = false;
            this.customModeSelected = false;
        }
    }

    @Override
    public View buildView() {
        Context ctx = host.activity();
        State state = host.state();
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PAPER);

        // Top bar
        String title = previous == null ? ctx.getString(R.string.new_alarm) : ctx.getString(R.string.edit_alarm);
        root.addView(Ui.subPageBar(
                ctx, title, host::popScreen,
                previous != null ? R.drawable.ui_ellipsis : 0,
                ctx.getString(R.string.remove_alarm),
                previous != null ? this::confirmDelete : null
        ));

        ScrollView sv = new ScrollView(ctx);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout col = Ui.contentColumn(ctx);
        sv.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1. Time box (mint fill, 50sp centered condensed time)
        LinearLayout timeBox = new LinearLayout(ctx);
        timeBox.setOrientation(LinearLayout.VERTICAL);
        timeBox.setGravity(Gravity.CENTER);
        timeBox.setBackground(Ui.rounded(ctx, Ui.MINT, 17));
        timeBox.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 18), Ui.dp(ctx, 16), Ui.dp(ctx, 18));
        String timeStr = Ui.formatTime(ctx, draft.hour, draft.minute);
        timeBox.setContentDescription(ctx.getString(R.string.next) + " " + timeStr);
        timeBox.setClickable(true);
        timeBox.setFocusable(true);
        timeBox.setOnClickListener(v -> showTimePicker());
        TextView bigTime = Ui.timeText(ctx, timeStr, 50, Ui.GREEN);
        bigTime.setGravity(Gravity.CENTER);
        timeBox.addView(bigTime, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(timeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Label row + optional "已有标签 ▾"
        col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.label)));
        LinearLayout labelRow = new LinearLayout(ctx);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText labelInput = Ui.singleLineInput(ctx, draft.label,
                ctx.getString(R.string.default_label), ctx.getString(R.string.label));
        labelInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        labelInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                draft.label = s.toString();
            }
        });
        labelRow.addView(labelInput);

        List<String> savedLabels = collectSavedLabels(state);
        if (!savedLabels.isEmpty()) {
            TextView pickLbl = Ui.text(ctx, ctx.getString(R.string.saved_labels) + " ▾", 13, Ui.GREEN, Ui.TF_MEDIUM);
            pickLbl.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 10), 0, Ui.dp(ctx, 10));
            pickLbl.setClickable(true);
            pickLbl.setFocusable(true);
            pickLbl.setOnClickListener(v -> showSavedLabelsDialog(savedLabels));
            labelRow.addView(pickLbl);
        }
        col.addView(labelRow);

        // 3. Repeat mode 4 segments: 一次性 / 每天 / 工作日 / 自定义
        col.addView(Ui.fieldLabel(ctx, ctx.getString(R.string.repeat)));
        LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        int activeMode;
        if (draft.isOnce()) activeMode = 0;
        else if (customModeSelected) activeMode = 3;
        else if (draft.mask == Alarm.MASK_DAILY) activeMode = 1;
        else if (draft.mask == Alarm.MASK_WORKDAYS) activeMode = 2;
        else activeMode = 3;

        String[] modeLabels = new String[]{
                ctx.getString(R.string.once),
                ctx.getString(R.string.daily),
                ctx.getString(R.string.work_short),
                ctx.getString(R.string.custom)
        };
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            boolean sel = (i == activeMode);
            TextView seg = Ui.text(ctx, modeLabels[i], 13, sel ? Ui.CREAM : Ui.GREEN, Ui.TF_MEDIUM);
            seg.setGravity(Gravity.CENTER);
            seg.setMinimumHeight(Ui.dp(ctx, 38));
            seg.setBackground(Ui.rounded(ctx, sel ? Ui.PINE : Ui.SOFT, 9));
            seg.setClickable(true);
            seg.setFocusable(true);
            seg.setOnClickListener(v -> selectRepeatMode(idx));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) slp.leftMargin = Ui.dp(ctx, 3);
            modeRow.addView(seg, slp);
        }
        col.addView(modeRow);

        // 4. Date selector (for once) OR 7 weekday chips (for repeating)
        if (draft.isOnce()) {
            LinearLayout dateCard = Ui.cardGroup(ctx);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Ui.dp(ctx, 8);
            dateCard.setLayoutParams(dlp);
            String dateSub = draft.date;
            try {
                dateSub = Ui.formatMonthDayWeekday(ctx, LocalDate.parse(draft.date));
            } catch (Exception ignored) {
            }
            Ui.addCardRow(ctx, dateCard, 0, ctx.getString(R.string.date), dateSub,
                    null, true, v -> showOnceDatePicker());
            col.addView(dateCard);
        } else {
            LinearLayout weekRow = new LinearLayout(ctx);
            weekRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.topMargin = Ui.dp(ctx, 8);
            weekRow.setLayoutParams(wlp);

            String wl = ctx.getString(R.string.week_labels);
            for (int d = 0; d < 7; d++) {
                final int bit = 1 << d;
                boolean on = (draft.mask & bit) != 0;
                TextView chip = Ui.text(ctx, String.valueOf(wl.charAt(d)), 13,
                        on ? Ui.CREAM : Ui.INK, Ui.TF_MEDIUM);
                chip.setGravity(Gravity.CENTER);
                chip.setMinimumHeight(Ui.dp(ctx, 36));
                chip.setBackground(on
                        ? Ui.rounded(ctx, Ui.PINE, 10)
                        : Ui.bordered(ctx, Ui.SURFACE, Ui.EDGE, 1, 10));
                chip.setClickable(true);
                chip.setFocusable(true);
                chip.setOnClickListener(v -> {
                    draft.mask ^= bit;
                    if (draft.mask == Alarm.MASK_DAILY || draft.mask == Alarm.MASK_WORKDAYS) {
                        customModeSelected = false;
                    } else {
                        customModeSelected = true;
                    }
                    host.refreshUi();
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (d > 0) clp.leftMargin = Ui.dp(ctx, 3);
                weekRow.addView(chip, clp);
            }
            col.addView(weekRow);
        }

        // 5. "避开假期" section
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.avoid), null, null));
        LinearLayout avoidCard = Ui.cardGroup(ctx);
        Ui.addSwitchRow(ctx, avoidCard,
                ctx.getString(R.string.hk), ctx.getString(R.string.official_small),
                draft.usesHongKong(), ctx.getString(R.string.hk),
                (btn, checked) -> {
                    if (checked) draft.sources.add(Source.HK_ID);
                    else draft.sources.remove(Source.HK_ID);
                    recomputeOnceDateIfAuto();
                    host.refreshUi();
                });
        Ui.addSwitchRow(ctx, avoidCard,
                ctx.getString(R.string.shared), ctx.getString(R.string.shared_hint),
                draft.usesShared(), ctx.getString(R.string.shared),
                (btn, checked) -> {
                    if (checked) draft.sources.add(Source.SHARED_ID);
                    else draft.sources.remove(Source.SHARED_ID);
                    recomputeOnceDateIfAuto();
                    host.refreshUi();
                });
        Ui.addCardRow(ctx, avoidCard, 0,
                ctx.getString(R.string.other_sources), buildOtherSourcesHint(ctx, state),
                null, true, v -> host.pushScreen(new AlarmSourcesScreen()));
        col.addView(avoidCard);

        // 6. "声音与贪睡" row
        LinearLayout soundCard = Ui.cardGroup(ctx);
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sclp.topMargin = Ui.dp(ctx, 9);
        soundCard.setLayoutParams(sclp);
        String toneName = ToneHelper.displayNameForUri(ctx, draft.tone);
        String soundSub = toneName + " · " + draft.volume + "% · " + ctx.getString(R.string.minutes, draft.snooze);
        Ui.addCardRow(ctx, soundCard, R.drawable.ui_volume_2,
                ctx.getString(R.string.sound), soundSub,
                null, true, v -> host.pushScreen(new SoundSnoozeScreen()));
        col.addView(soundCard);

        // Invalid tone warning if saved tone URI is no longer readable
        if (draft.tone != null && !draft.tone.isEmpty() && !ToneHelper.isToneAvailable(ctx, draft.tone)) {
            LinearLayout inv = Ui.noticePanel(ctx, true, null, ctx.getString(R.string.invalid_tone));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = Ui.dp(ctx, 9);
            inv.setLayoutParams(ilp);
            col.addView(inv);
        }

        // 7. "保存后预览" panel
        Alarm previewProbe = DateRules.prepareEditorSave(previous, draft, state.findAlarm(draft.id), state, now, zone);
        previewProbe.enabled = true;
        DateRules.NextOccurrence next = DateRules.nextOccurrence(previewProbe, state, now, zone);
        DateRules.SkippedBefore skipped = next != null ? next.skippedBefore
                : DateRules.findSkippedBeforeWithoutNext(previewProbe, state, now, zone);

        StringBuilder prevText = new StringBuilder();
        if (skipped != null) {
            prevText.append(Ui.formatSkipBanner(ctx, state, skipped)).append("。");
        }
        if (next != null) {
            prevText.append(ctx.getString(R.string.next)).append(" ")
                    .append(Ui.formatMonthDayWeekday(ctx, next.date)).append(" ")
                    .append(Ui.formatTime(ctx, next.trigger.getHour(), next.trigger.getMinute()));
            if (next.uncovered) {
                prevText.append("\n").append(ctx.getString(R.string.unknown_year, next.date.getYear()));
            }
        } else {
            prevText.append(ctx.getString(R.string.none));
        }

        LinearLayout prevPanel = Ui.noticePanel(ctx, false, ctx.getString(R.string.preview), prevText.toString());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(ctx, 10);
        prevPanel.setLayoutParams(plp);
        col.addView(prevPanel);

        // 8. One-time holiday conflict panel (37-一次性遇假期.png)
        if (draft.isOnce() && draft.date != null && !draft.date.isEmpty()) {
            try {
                LocalDate onceDay = LocalDate.parse(draft.date);
                DayEval onceEval = DateRules.evaluateDay(previewProbe, state, onceDay);
                if (!onceEval.ringsByRule && onceEval.primaryKind() != DayEval.ReasonKind.REST) {
                    String conflictDetail = Ui.formatDayReasonDetail(ctx, state, previewProbe, onceDay, onceEval, now, zone, false);
                    LinearLayout conflict = Ui.noticePanel(ctx, true, ctx.getString(R.string.once_skip), conflictDetail);
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    clp.topMargin = Ui.dp(ctx, 9);
                    conflict.setLayoutParams(clp);
                    col.addView(conflict);

                    LinearLayout actRow = new LinearLayout(ctx);
                    actRow.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    alp.topMargin = Ui.dp(ctx, 6);
                    actRow.setLayoutParams(alp);

                    TextView forceBtn = Ui.text(ctx, ctx.getString(R.string.force_once), 14, Ui.GREEN, Ui.TF_MEDIUM);
                    forceBtn.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
                    forceBtn.setClickable(true);
                    forceBtn.setOnClickListener(v -> {
                        draft.overrides.put(draft.date, Boolean.TRUE);
                        host.refreshUi();
                    });
                    actRow.addView(forceBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView chgBtn = Ui.text(ctx, ctx.getString(R.string.change_date), 14, Ui.GREEN, Ui.TF_MEDIUM);
                    chgBtn.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
                    chgBtn.setClickable(true);
                    chgBtn.setOnClickListener(v -> showOnceDatePicker());
                    actRow.addView(chgBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    col.addView(actRow);
                }
            } catch (Exception ignored) {
            }
        }

        root.addView(sv);

        // Fixed bottom "保存闹钟" button
        TextView saveBtn = Ui.primaryButton(ctx, ctx.getString(R.string.save_alarm), true, v -> attemptSave());
        root.addView(Ui.bottomActionBar(ctx, saveBtn));

        return root;
    }

    private String buildOtherSourcesHint(Context ctx, State state) {
        int extraSources = 0;
        for (String id : draft.sources) {
            if (!Source.HK_ID.equals(id) && !Source.SHARED_ID.equals(id) && state.sources.containsKey(id)) {
                extraSources++;
            }
        }
        int privLeaves = draft.leaves.size();
        if (extraSources == 0 && privLeaves == 0) {
            return ctx.getString(R.string.other_hint);
        }
        StringBuilder sb = new StringBuilder();
        if (extraSources > 0) sb.append(extraSources).append(" ").append(ctx.getString(R.string.my_lists));
        if (privLeaves > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(privLeaves).append(" ").append(ctx.getString(R.string.leave_title));
        }
        return sb.toString();
    }

    private void selectRepeatMode(int mode) {
        boolean wasRepeating = !draft.isOnce();
        if (mode == 0) {
            // Switching from repeating to once clears holiday sources per PRD
            if (wasRepeating) {
                draft.sources.clear();
                manualOnceDate = false;
            }
            draft.mask = Alarm.MASK_ONCE;
            customModeSelected = false;
            recomputeOnceDateIfAuto();
        } else if (mode == 1) {
            draft.mask = Alarm.MASK_DAILY;
            customModeSelected = false;
        } else if (mode == 2) {
            draft.mask = Alarm.MASK_WORKDAYS;
            customModeSelected = false;
        } else {
            if (draft.isOnce()) {
                draft.mask = Alarm.MASK_WORKDAYS;
            }
            customModeSelected = true;
        }
        host.refreshUi();
    }

    private void recomputeOnceDateIfAuto() {
        if (draft.isOnce() && !manualOnceDate) {
            LocalDate sug = DateRules.suggestedOnceDate(draft, host.state(), Instant.now(), ZoneId.systemDefault());
            draft.date = sug.toString();
        }
    }

    private void showTimePicker() {
        Context ctx = host.activity();
        new TimePickerDialog(ctx, (view, h, m) -> {
            draft.hour = h;
            draft.minute = m;
            recomputeOnceDateIfAuto();
            host.refreshUi();
        }, draft.hour, draft.minute, DateFormat.is24HourFormat(ctx)).show();
    }

    private void showOnceDatePicker() {
        Context ctx = host.activity();
        LocalDate cur = LocalDate.now();
        try {
            if (draft.date != null && !draft.date.isEmpty()) cur = LocalDate.parse(draft.date);
        } catch (Exception ignored) {
        }
        new DatePickerDialog(ctx, (view, y, m, d) -> {
            draft.date = LocalDate.of(y, m + 1, d).toString();
            manualOnceDate = true;
            host.refreshUi();
        }, cur.getYear(), cur.getMonthValue() - 1, cur.getDayOfMonth()).show();
    }

    private List<String> collectSavedLabels(State state) {
        Set<String> set = new LinkedHashSet<>();
        for (Alarm a : state.alarms) {
            if (a.label != null && !a.label.trim().isEmpty()) {
                set.add(a.label.trim());
            }
        }
        return new ArrayList<>(set);
    }

    private void showSavedLabelsDialog(List<String> labels) {
        Context ctx = host.activity();
        String[] arr = labels.toArray(new String[0]);
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.saved_labels)
                .setItems(arr, (d, which) -> {
                    draft.label = arr[which];
                    host.refreshUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private AlarmEditorScreen(NavHost host, Bundle saved) {
        this.host = host;
        previous = Store.gson().fromJson(saved.getString("previous"), Alarm.class);
        draft = Store.gson().fromJson(saved.getString("draft"), Alarm.class);
        manualOnceDate = saved.getBoolean("manualDate");
        customModeSelected = saved.getBoolean("customMode");
    }

    private static String formJson(Alarm alarm) {
        if (alarm == null) return null;
        Alarm form = alarm.copy();
        form.history.clear();
        form.rearmedDates.clear();
        return Store.gson().toJson(form);
    }

    @Override public Bundle saveNavigation() {
        Bundle saved = NavHost.Screen.page("alarm");
        saved.putString("previous", formJson(previous));
        saved.putString("draft", formJson(draft));
        saved.putBoolean("manualDate", manualOnceDate);
        saved.putBoolean("customMode", customModeSelected);
        return saved;
    }

    public static NavHost.Screen restore(NavHost host, Bundle saved) {
        String page = saved.getString("page", "");
        if ("alarm".equals(page)) return new AlarmEditorScreen(host, saved);
        AlarmEditorScreen editor = host.alarmEditor();
        if (editor == null) return null;
        if ("sound".equals(page)) return editor.new SoundSnoozeScreen();
        if ("alarmSources".equals(page)) return editor.new AlarmSourcesScreen();
        return null;
    }

    public void acceptTone(Uri uri) {
        draft.tone = uri == null ? "" : uri.toString();
        host.refreshUi();
    }

    Alarm draftAlarm() { return draft; }

    void applyImportedSource(String id, boolean selected) {
        if (selected) draft.sources.add(id);
        else draft.sources.remove(id);
        if (previous != null) {
            if (selected) previous.sources.add(id);
            else previous.sources.remove(id);
        }
        recomputeOnceDateIfAuto();
    }

    private void confirmDelete() {
        if (previous == null) return;
        Context ctx = host.activity();
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.remove_alarm)
                .setMessage(Ui.formatTime(ctx, previous.hour, previous.minute) + " · " + Ui.alarmLabel(ctx, previous))
                .setPositiveButton(R.string.confirm_delete, (d, w) -> {
                    host.saveAndReconcile(st -> st.alarms.removeIf(a -> previous.id.equals(a.id)));
                    host.popScreen();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void attemptSave() {
        Context ctx = host.activity();
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();

        // Validate custom repeat mask
        if (customModeSelected && draft.mask == 0) {
            host.showToast(ctx.getString(R.string.need_week));
            return;
        }

        // Validate once alarm future time
        if (draft.isOnce()) {
            try {
                LocalDate d = LocalDate.parse(draft.date);
                ZonedDateTime trig = DateRules.triggerTime(d, draft.hour, draft.minute, zone);
                if (!trig.toInstant().isAfter(now)) {
                    host.showToast(ctx.getString(R.string.past_time));
                    return;
                }
            } catch (Exception e) {
                host.showToast(ctx.getString(R.string.past_time));
                return;
            }
        }

        // Warn if silent (alarm volume == 0 OR system alarm volume == 0) AND vibration disabled
        boolean silentAudio = (draft.volume <= 0 || ToneHelper.isSystemAlarmVolumeZero(ctx));
        if (silentAudio && !draft.vibrate) {
            new AlertDialog.Builder(ctx)
                    .setTitle(R.string.silent)
                    .setMessage(R.string.silent_hint)
                    .setPositiveButton(R.string.save_more, (d, w) -> commitSave())
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }

        commitSave();
    }

    private void commitSave() {
        Context ctx = host.activity();
        if (draft.label == null || draft.label.trim().isEmpty()) {
            draft.label = ctx.getString(R.string.default_label);
        } else {
            draft.label = draft.label.trim();
        }

        if (draft.isOnce()) {
            draft.enabled = true;
        }
        boolean saved = host.saveAndReconcile(st -> {
            Alarm live = previous == null ? null : st.findAlarm(previous.id);
            if (previous != null && live == null) return false;
            Alarm finalAlarm = DateRules.prepareEditorSave(previous, draft, live, st, Instant.now(), ZoneId.systemDefault());
            if (live == null) st.alarms.add(finalAlarm);
            else st.alarms.set(st.alarms.indexOf(live), finalAlarm);
            return true;
        });
        if (saved) host.requestNotificationPermissionIfNeeded();
        host.showToast(ctx.getString(saved ? R.string.alarm_set : R.string.occurrence_changed));
        host.popScreen();
    }

    // ---- Child Screen 1: Sound & Snooze (08-声音与贪睡, 09-系统铃声选择) ----

    private class SoundSnoozeScreen implements NavHost.Screen {
        @Override public Bundle saveNavigation() { return NavHost.Screen.page("sound"); }

        private final ToneHelper.PreviewPlayer previewPlayer = new ToneHelper.PreviewPlayer();

        @Override
        public void onPause() {
            previewPlayer.stop();
        }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.sound), () -> {
                previewPlayer.stop();
                host.popScreen();
            }, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Alarm label subheader
            col.addView(Ui.fieldLabel(ctx, Ui.alarmLabel(ctx, draft)));

            // Tone & Preview card
            LinearLayout toneCard = Ui.cardGroup(ctx);
            Ui.addCardRow(ctx, toneCard, R.drawable.ui_music_2,
                    ctx.getString(R.string.bell), ToneHelper.displayNameForUri(ctx, draft.tone),
                    null, true, v -> showToneDialog());
            Ui.addCardRow(ctx, toneCard, R.drawable.ui_play,
                    ctx.getString(R.string.listen), ctx.getString(R.string.crescendo_preview),
                    null, true, v -> previewPlayer.play(ctx, draft.tone, draft.volume));
            col.addView(toneCard);

            // Relative volume
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.volume), null, null));
            LinearLayout volCard = new LinearLayout(ctx);
            volCard.setOrientation(LinearLayout.VERTICAL);
            volCard.setBackground(Ui.bordered(ctx, Ui.SURFACE, Ui.EDGE, 1, 16));
            volCard.setPadding(Ui.dp(ctx, 15), Ui.dp(ctx, 12), Ui.dp(ctx, 15), Ui.dp(ctx, 12));

            TextView pctTv = Ui.text(ctx, draft.volume + "%", 16, Ui.GREEN, Ui.TF_MEDIUM);
            volCard.addView(pctTv);

            SeekBar sb = new SeekBar(ctx);
            sb.setMax(100);
            sb.setProgress(draft.volume);
            sb.setContentDescription(ctx.getString(R.string.volume));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    draft.volume = progress;
                    pctTv.setText(progress + "%");
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sblp.topMargin = Ui.dp(ctx, 6);
            sblp.bottomMargin = Ui.dp(ctx, 4);
            volCard.addView(sb, sblp);

            volCard.addView(Ui.text(ctx, ctx.getString(R.string.volume_hint), 12, Ui.MUTED, Ui.TF_REGULAR));
            col.addView(volCard);

            // Vibration toggle
            LinearLayout vibCard = Ui.cardGroup(ctx);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.topMargin = Ui.dp(ctx, 10);
            vibCard.setLayoutParams(vlp);
            Ui.addSwitchRow(ctx, vibCard, ctx.getString(R.string.vibration), null,
                    draft.vibrate, ctx.getString(R.string.vibration),
                    (btn, checked) -> draft.vibrate = checked);
            col.addView(vibCard);

            // Snooze 5 / 10 / 15 minutes
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.snooze), null, null));
            LinearLayout snoozeCard = Ui.cardGroup(ctx);
            int[] mins = new int[]{5, 10, 15};
            for (int m : mins) {
                Ui.addRadioRow(ctx, snoozeCard, ctx.getString(R.string.minutes, m), null,
                        draft.snooze == m, () -> {
                            draft.snooze = m;
                            host.refreshUi();
                        });
            }
            col.addView(snoozeCard);

            // Auto stop 10 min info
            LinearLayout autoCard = Ui.cardGroup(ctx);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = Ui.dp(ctx, 10);
            autoCard.setLayoutParams(alp);
            TextView tenTv = Ui.text(ctx, ctx.getString(R.string.minutes, 10), 13, Ui.MUTED, Ui.TF_REGULAR);
            Ui.addCardRow(ctx, autoCard, 0, ctx.getString(R.string.auto_stop),
                    ctx.getString(R.string.auto_hint), tenTv, false, null);
            col.addView(autoCard);

            root.addView(sv);

            TextView doneBtn = Ui.primaryButton(ctx, ctx.getString(R.string.done), true, v -> {
                previewPlayer.stop();
                host.popScreen();
            });
            root.addView(Ui.bottomActionBar(ctx, doneBtn));
            return root;
        }

        private void showToneDialog() {
            Context ctx = host.activity();
            List<ToneHelper.ToneItem> tones = ToneHelper.listAlarmTones(ctx);
            String[] labels = new String[tones.size()];
            int checked = 0;
            for (int i = 0; i < tones.size(); i++) {
                labels[i] = tones.get(i).displayName;
                if (tones.get(i).uri.equals(draft.tone)) {
                    checked = i;
                }
            }
            final int[] chosen = new int[]{checked};
            new AlertDialog.Builder(ctx)
                    .setTitle(R.string.bell)
                    .setSingleChoiceItems(labels, checked, (d, which) -> {
                        chosen[0] = which;
                        previewPlayer.play(ctx, tones.get(which).uri, draft.volume);
                    })
                    .setNeutralButton(R.string.more_alarm_tones, (d, w) -> {
                        previewPlayer.stop();
                        host.launchRingtonePicker(draft.tone, AlarmEditorScreen.this::acceptTone);
                    })
                    .setNegativeButton(R.string.cancel, (d, w) -> previewPlayer.stop())
                    .setPositiveButton(R.string.done, (d, w) -> {
                        previewPlayer.stop();
                        if (chosen[0] >= 0 && chosen[0] < tones.size()) {
                            draft.tone = tones.get(chosen[0]).uri;
                            host.refreshUi();
                        }
                    })
                    .setOnDismissListener(d -> previewPlayer.stop())
                    .show();
        }
    }

    // ---- Child Screen 2: Alarm Holiday Sources & Private Leaves (10-闹钟的假期清单) ----

    private class AlarmSourcesScreen implements NavHost.Screen {
        @Override public Bundle saveNavigation() { return NavHost.Screen.page("alarmSources"); }

        @Override
        public View buildView() {
            Context ctx = host.activity();
            State state = host.state();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Ui.PAPER);

            root.addView(Ui.subPageBar(ctx, ctx.getString(R.string.select_sources),
                    host::popScreen, 0, null, null));

            ScrollView sv = new ScrollView(ctx);
            sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout col = Ui.contentColumn(ctx);
            sv.addView(col, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Current alarm mint header
            String curDesc = Ui.formatTime(ctx, draft.hour, draft.minute) + " · " + Ui.alarmLabel(ctx, draft);
            col.addView(Ui.noticePanel(ctx, false, ctx.getString(R.string.current_alarm), curDesc));

            // "使用这些清单"
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.use_lists), null, null));
            LinearLayout listsCard = Ui.cardGroup(ctx);
            Ui.addSwitchRow(ctx, listsCard, ctx.getString(R.string.shared), ctx.getString(R.string.shareable),
                    draft.usesShared(), ctx.getString(R.string.shared), (b, checked) -> {
                        if (checked) draft.sources.add(Source.SHARED_ID);
                        else draft.sources.remove(Source.SHARED_ID);
                        recomputeOnceDateIfAuto();
                    });
            Ui.addSwitchRow(ctx, listsCard, ctx.getString(R.string.hk), ctx.getString(R.string.official_small),
                    draft.usesHongKong(), ctx.getString(R.string.hk), (b, checked) -> {
                        if (checked) draft.sources.add(Source.HK_ID);
                        else draft.sources.remove(Source.HK_ID);
                        recomputeOnceDateIfAuto();
                    });

            for (Source src : state.sources.values()) {
                if (Source.HK_ID.equals(src.id)) continue;
                String sub = HolidaysTab.sourceSubtitle(ctx, src);
                Ui.addSwitchRow(ctx, listsCard, src.title, sub,
                        draft.sources.contains(src.id), src.title, (b, checked) -> {
                            if (checked) draft.sources.add(src.id);
                            else draft.sources.remove(src.id);
                            recomputeOnceDateIfAuto();
                        });
            }
            col.addView(listsCard);

            // "仅这条闹钟的休假"
            col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.private_leaves), null, null));
            LinearLayout privCard = Ui.cardGroup(ctx);
            for (Leave lv : draft.leaves) {
                String title = (lv.name != null && !lv.name.trim().isEmpty())
                        ? lv.name.trim() : ctx.getString(R.string.local_leave);
                Ui.addCardRow(ctx, privCard, R.drawable.ui_calendar_heart,
                        title, lv.from + " — " + lv.to, null, true,
                        v -> host.openEditLeave(lv, draft, host::refreshUi));
            }
            Ui.addCardRow(ctx, privCard, R.drawable.ui_calendar_plus,
                    ctx.getString(R.string.add_leave), ctx.getString(R.string.range),
                    null, true, v -> host.openEditLeave(null, draft, host::refreshUi));
            Ui.addCardRow(ctx, privCard, R.drawable.ui_file_input,
                    ctx.getString(R.string.import_title), ctx.getString(R.string.import_preview),
                    null, true, v -> host.openImportChoose(draft.id));
            col.addView(privCard);

            root.addView(sv);

            TextView doneBtn = Ui.primaryButton(ctx, ctx.getString(R.string.done), true, v -> host.popScreen());
            root.addView(Ui.bottomActionBar(ctx, doneBtn));
            return root;
        }
    }
}
