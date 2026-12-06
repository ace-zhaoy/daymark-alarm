package hk.daymark.clock.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import hk.daymark.clock.R;
import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.logic.DaySummary;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.DayEval;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;

public final class Ui {
    // Exact native color palette from 基础度量.json
    public static final int PAPER = Color.parseColor("#F7F7F1");
    public static final int SURFACE = Color.parseColor("#FFFEF8");
    public static final int INK = Color.parseColor("#1C3029");
    public static final int MUTED = Color.parseColor("#55665B");
    public static final int EDGE = Color.parseColor("#D9DED2");
    public static final int SOFT = Color.parseColor("#EDF0E6");
    public static final int GREEN = Color.parseColor("#195D49");
    public static final int MINT = Color.parseColor("#E0EDDD");
    public static final int PINE = Color.parseColor("#173F35");
    public static final int CREAM = Color.parseColor("#F7F4E1");
    public static final int PEACH = Color.parseColor("#F7EAD9");
    public static final int OCHRE = Color.parseColor("#8A4C23");
    public static final int GOLD = Color.parseColor("#ECC68B");
    public static final int DISABLED_GREEN = Color.parseColor("#80A397");

    public static final Typeface TF_REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface TF_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface TF_CONDENSED = Typeface.create("sans-serif-condensed", Typeface.NORMAL);

    private static final DateTimeFormatter FMT_UPDATED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US);

    private Ui() {
    }

    public static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static float dpF(Context ctx, float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics());
    }

    public static GradientDrawable rounded(int fillColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusDp);
        return d;
    }

    public static GradientDrawable rounded(Context ctx, int fillColor, float radiusDp) {
        return rounded(fillColor, dpF(ctx, radiusDp));
    }

    public static GradientDrawable bordered(Context ctx, int fillColor, int strokeColor, float strokeDp, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setStroke(dp(ctx, strokeDp), strokeColor);
        d.setCornerRadius(dpF(ctx, radiusDp));
        return d;
    }

    public static TextView text(Context ctx, String str, float sp, int color, Typeface tf) {
        TextView tv = new TextView(ctx);
        tv.setText(str);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(tf != null ? tf : TF_REGULAR);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    public static TextView timeText(Context ctx, String str, float sp, int color) {
        TextView tv = text(ctx, str, sp, color, TF_CONDENSED);
        tv.setLetterSpacing(-0.035f);
        return tv;
    }

    public static LinearLayout contentColumn(Context ctx) {
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(ctx, 20), dp(ctx, 6), dp(ctx, 20), dp(ctx, 16));
        return ll;
    }

    /**
     * Builds the root tab header: sunrise brand badge + app name + today's date,
     * followed by 30sp root title and optional right accessory view (e.g. '+' button or version).
     */
    public static LinearLayout rootHeader(Context ctx, String title, View rightAccessory) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // Brand row
        LinearLayout brandRow = new LinearLayout(ctx);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(ctx, 2);
        brLp.bottomMargin = dp(ctx, 4);
        brandRow.setLayoutParams(brLp);

        ImageView badge = new ImageView(ctx);
        badge.setImageResource(R.drawable.ui_sunrise);
        badge.setColorFilter(CREAM);
        badge.setBackground(rounded(ctx, PINE, 8));
        int p4 = dp(ctx, 4);
        badge.setPadding(p4, p4, p4, p4);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(ctx, 27), dp(ctx, 27));
        badgeLp.rightMargin = dp(ctx, 6);
        badge.setLayoutParams(badgeLp);
        brandRow.addView(badge);

        TextView brand = text(ctx, ctx.getString(R.string.app_name), 13, GREEN, TF_MEDIUM);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        brandRow.addView(brand);

        TextView todayTv = text(ctx, formatMonthDayWeekday(ctx, LocalDate.now()), 12, MUTED, TF_REGULAR);
        brandRow.addView(todayTv);
        wrap.addView(brandRow);

        // Title row
        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.bottomMargin = dp(ctx, 10);
        titleRow.setLayoutParams(trLp);

        TextView titleTv = text(ctx, title, 30, INK, TF_MEDIUM);
        titleTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(titleTv);

        if (rightAccessory != null) {
            titleRow.addView(rightAccessory);
        }
        wrap.addView(titleRow);
        return wrap;
    }

    public static FrameLayout darkSquareActionButton(Context ctx, int iconRes, String contentDesc, View.OnClickListener onClick) {
        FrameLayout fl = new FrameLayout(ctx);
        fl.setBackground(rounded(ctx, PINE, 14));
        fl.setContentDescription(contentDesc);
        fl.setClickable(true);
        fl.setFocusable(true);
        fl.setOnClickListener(onClick);
        fl.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)));

        ImageView iv = new ImageView(ctx);
        iv.setImageResource(iconRes);
        iv.setColorFilter(CREAM);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(ctx, 21), dp(ctx, 21), Gravity.CENTER);
        fl.addView(iv, ilp);
        return fl;
    }

    /**
     * Secondary page top bar: 44x44 back hit area, 20sp title, optional right icon button.
     */
    public static LinearLayout subPageBar(Context ctx, String title, Runnable onBack,
                                          int rightIconRes, String rightDesc, Runnable onRight) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(PAPER);
        bar.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 12), dp(ctx, 3));

        FrameLayout backBtn = new FrameLayout(ctx);
        backBtn.setContentDescription(ctx.getString(R.string.back));
        backBtn.setClickable(true);
        backBtn.setFocusable(true);
        backBtn.setOnClickListener(v -> {
            if (onBack != null) onBack.run();
        });
        backBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)));
        ImageView backIcon = new ImageView(ctx);
        backIcon.setImageResource(R.drawable.ui_chevron_left);
        backIcon.setColorFilter(GREEN);
        backBtn.addView(backIcon, new FrameLayout.LayoutParams(dp(ctx, 21), dp(ctx, 21), Gravity.CENTER));
        bar.addView(backBtn);

        TextView titleTv = text(ctx, title, 20, INK, TF_MEDIUM);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(titleTv);

        if (rightIconRes != 0 && onRight != null) {
            FrameLayout rBtn = new FrameLayout(ctx);
            rBtn.setContentDescription(rightDesc != null ? rightDesc : "");
            rBtn.setClickable(true);
            rBtn.setFocusable(true);
            rBtn.setOnClickListener(v -> onRight.run());
            rBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)));
            ImageView rIcon = new ImageView(ctx);
            rIcon.setImageResource(rightIconRes);
            rIcon.setColorFilter(GREEN);
            rBtn.addView(rIcon, new FrameLayout.LayoutParams(dp(ctx, 21), dp(ctx, 21), Gravity.CENTER));
            bar.addView(rBtn);
        }
        return bar;
    }

    public static LinearLayout sectionHeader(Context ctx, String title, String actionText, View.OnClickListener onAction) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 14);
        lp.bottomMargin = dp(ctx, 6);
        row.setLayoutParams(lp);

        TextView tv = text(ctx, title, 17, INK, TF_MEDIUM);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        if (actionText != null && !actionText.isEmpty()) {
            TextView act = text(ctx, actionText, 13, GREEN, TF_MEDIUM);
            act.setPadding(dp(ctx, 6), dp(ctx, 6), 0, dp(ctx, 6));
            act.setClickable(true);
            act.setFocusable(true);
            act.setOnClickListener(onAction);
            row.addView(act);
        }
        return row;
    }

    public static TextView fieldLabel(Context ctx, String label) {
        TextView tv = text(ctx, label, 13, MUTED, TF_MEDIUM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 12);
        lp.bottomMargin = dp(ctx, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static LinearLayout cardGroup(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(bordered(ctx, SURFACE, EDGE, 1, 16));
        int p1 = dp(ctx, 1);
        card.setPadding(p1, p1, p1, p1);
        return card;
    }

    public static void addDivider(Context ctx, LinearLayout group) {
        View div = new View(ctx);
        div.setBackgroundColor(EDGE);
        group.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    public static LinearLayout addCardRow(Context ctx, LinearLayout group, int iconRes,
                                          String title, String subtitle,
                                          View rightView, boolean chevron,
                                          View.OnClickListener onClick) {
        if (group.getChildCount() > 0) {
            addDivider(ctx, group);
        }
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 50));
        row.setPadding(dp(ctx, 13), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9));
        if (onClick != null) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(onClick);
        }

        if (iconRes != 0) {
            ImageView iv = new ImageView(ctx);
            iv.setImageResource(iconRes);
            iv.setColorFilter(GREEN);
            iv.setBackground(rounded(ctx, MINT, 11));
            int p7 = dp(ctx, 7);
            iv.setPadding(p7, p7, p7, p7);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(ctx, 35), dp(ctx, 35));
            ilp.rightMargin = dp(ctx, 9);
            iv.setLayoutParams(ilp);
            row.addView(iv);
        }

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView titleTv = text(ctx, title, 15, INK, TF_REGULAR);
        textCol.addView(titleTv);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subTv = text(ctx, subtitle, 12, MUTED, TF_REGULAR);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 2);
            subTv.setLayoutParams(slp);
            textCol.addView(subTv);
        }
        row.addView(textCol);

        if (rightView != null) {
            LinearLayout.LayoutParams rlp = rightView.getLayoutParams() instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) rightView.getLayoutParams()
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = dp(ctx, 6);
            rightView.setLayoutParams(rlp);
            row.addView(rightView);
        }

        if (chevron) {
            ImageView chev = new ImageView(ctx);
            chev.setImageResource(R.drawable.ui_chevron_right);
            chev.setColorFilter(MUTED);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17));
            clp.leftMargin = dp(ctx, 4);
            chev.setLayoutParams(clp);
            row.addView(chev);
        }

        group.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    public static Switch addSwitchRow(Context ctx, LinearLayout group, String title, String subtitle,
                                      boolean checked, String accessibility,
                                      android.widget.CompoundButton.OnCheckedChangeListener onChange) {
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setContentDescription(accessibility != null ? accessibility : title);
        sw.setOnCheckedChangeListener(onChange);
        addCardRow(ctx, group, 0, title, subtitle, sw, false, v -> sw.toggle());
        return sw;
    }

    public static RadioButton addRadioRow(Context ctx, LinearLayout group, String title, String subtitle,
                                          boolean checked, Runnable onClick) {
        RadioButton rb = new RadioButton(ctx);
        rb.setChecked(checked);
        rb.setClickable(false);
        rb.setFocusable(false);
        LinearLayout row = addCardRow(ctx, group, 0, title, subtitle, rb, false, v -> {
            if (onClick != null) onClick.run();
        });
        row.setContentDescription(title + " · " + (checked ? "✓" : "○"));
        return rb;
    }

    public static CheckBox addCheckRow(Context ctx, LinearLayout group, String title, String subtitle,
                                       boolean checked, boolean enabled,
                                       android.widget.CompoundButton.OnCheckedChangeListener onChange) {
        CheckBox cb = new CheckBox(ctx);
        cb.setChecked(checked);
        cb.setEnabled(enabled);
        cb.setOnCheckedChangeListener(onChange);
        LinearLayout row = addCardRow(ctx, group, 0, title, subtitle, cb, false,
                enabled ? v -> cb.toggle() : null);
        if (!enabled) {
            row.setAlpha(0.55f);
        }
        return cb;
    }

    public static LinearLayout noticePanel(Context ctx, boolean warm, String title, String body) {
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(rounded(ctx, warm ? PEACH : MINT, 17));
        panel.setPadding(dp(ctx, 15), dp(ctx, 14), dp(ctx, 15), dp(ctx, 14));

        int fg = warm ? OCHRE : GREEN;
        if (title != null && !title.isEmpty()) {
            TextView t = text(ctx, title, 15, fg, TF_MEDIUM);
            panel.addView(t);
        }
        if (body != null && !body.isEmpty()) {
            TextView b = text(ctx, body, 13, fg, TF_REGULAR);
            b.setLineSpacing(dpF(ctx, 2), 1f);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (title != null && !title.isEmpty()) blp.topMargin = dp(ctx, 4);
            b.setLayoutParams(blp);
            panel.addView(b);
        }
        return panel;
    }

    public static TextView primaryButton(Context ctx, String label, boolean enabled, View.OnClickListener onClick) {
        TextView btn = text(ctx, label, 15, CREAM, TF_MEDIUM);
        btn.setGravity(Gravity.CENTER);
        btn.setMinimumHeight(dp(ctx, 47));
        btn.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));
        btn.setBackground(rounded(ctx, enabled ? GREEN : DISABLED_GREEN, 14));
        btn.setEnabled(enabled);
        btn.setClickable(enabled);
        btn.setFocusable(enabled);
        if (enabled && onClick != null) {
            btn.setOnClickListener(onClick);
        }
        return btn;
    }

    public static LinearLayout bottomActionBar(Context ctx, View button) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(PAPER);
        bar.setPadding(dp(ctx, 20), dp(ctx, 5), dp(ctx, 20), dp(ctx, 7));
        bar.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    public static EditText singleLineInput(Context ctx, String initial, String hint, String accessibility) {
        EditText et = new EditText(ctx);
        et.setText(initial != null ? initial : "");
        if (hint != null) et.setHint(hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(INK);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        et.setTypeface(TF_REGULAR);
        et.setSingleLine(true);
        et.setMinHeight(dp(ctx, 45));
        et.setPadding(dp(ctx, 13), dp(ctx, 10), dp(ctx, 13), dp(ctx, 10));
        et.setBackground(bordered(ctx, SURFACE, EDGE, 1, 12));
        if (accessibility != null) et.setContentDescription(accessibility);
        return et;
    }

    // ---- Formatting helpers ----

    public static String formatTime(Context ctx, int hour, int minute) {
        if (DateFormat.is24HourFormat(ctx)) {
            return String.format(Locale.US, "%02d:%02d", hour, minute);
        }
        int h12 = hour % 12;
        if (h12 == 0) h12 = 12;
        String ap = hour < 12 ? "AM" : "PM";
        return String.format(Locale.US, "%d:%02d %s", h12, minute, ap);
    }

    public static String formatMonthDay(Context ctx, LocalDate d) {
        return d.getMonthValue() + ctx.getString(R.string.month)
                + d.getDayOfMonth() + ctx.getString(R.string.day);
    }

    public static String formatYearMonth(Context ctx, int year, int month) {
        return year + ctx.getString(R.string.year) + month + ctx.getString(R.string.month);
    }

    public static String formatWeekday(Context ctx, LocalDate d) {
        String labels = ctx.getString(R.string.week_labels);
        int idx = d.getDayOfWeek().getValue() - 1;
        char ch = (idx >= 0 && idx < labels.length()) ? labels.charAt(idx) : '一';
        return ctx.getString(R.string.week_prefix) + ch;
    }

    public static String formatMonthDayWeekday(Context ctx, LocalDate d) {
        return formatMonthDay(ctx, d) + " " + formatWeekday(ctx, d);
    }

    public static String formatUpdatedTime(long epochMillis) {
        if (epochMillis <= 0L) return "";
        return Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(FMT_UPDATED);
    }

    public static String alarmLabel(Context ctx, Alarm a) {
        if (a == null || a.label == null || a.label.trim().isEmpty()) {
            return ctx.getString(R.string.default_label);
        }
        return a.label.trim();
    }

    public static String formatAlarmScheduleSummary(Context ctx, Alarm a) {
        String base;
        if (a.isOnce()) {
            String dStr = "";
            if (a.date != null && !a.date.isEmpty()) {
                try {
                    dStr = formatMonthDay(ctx, LocalDate.parse(a.date));
                } catch (Exception e) {
                    dStr = a.date;
                }
            }
            base = ctx.getString(R.string.once) + (dStr.isEmpty() ? "" : " · " + dStr);
        } else if (a.mask == Alarm.MASK_DAILY) {
            base = ctx.getString(R.string.daily);
        } else if (a.mask == Alarm.MASK_WORKDAYS) {
            base = ctx.getString(R.string.workdays);
        } else {
            String labels = ctx.getString(R.string.week_labels);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 7; i++) {
                if ((a.mask & (1 << i)) != 0) {
                    if (sb.length() > 0) sb.append("、");
                    sb.append(labels.charAt(i));
                }
            }
            base = ctx.getString(R.string.week_prefix) + sb;
        }
        if (a.usesHongKong()) {
            return ctx.getString(R.string.schedule_avoid_hk, base);
        }
        return base;
    }

    public static String formatSkipBanner(Context ctx, State state, DateRules.SkippedBefore sb) {
        if (sb == null || sb.eval == null) return "";
        String md = formatMonthDay(ctx, sb.date);
        DayEval.Reason primary = sb.eval.reasons.isEmpty() ? null : sb.eval.reasons.get(0);
        String reasonName;
        if (primary == null) {
            reasonName = ctx.getString(R.string.holiday);
        } else {
            switch (primary.kind) {
                case HOLIDAY:
                    if (Source.HK_ID.equals(primary.sourceId)) {
                        reasonName = ctx.getString(R.string.hk);
                    } else if (!primary.sourceTitle.isEmpty()) {
                        reasonName = primary.sourceTitle;
                    } else if (!primary.detail.isEmpty()) {
                        reasonName = primary.detail;
                    } else {
                        reasonName = ctx.getString(R.string.holiday);
                    }
                    break;
                case SHARED:
                    reasonName = !primary.detail.isEmpty() ? primary.detail : ctx.getString(R.string.shared);
                    break;
                case LEAVE:
                    reasonName = !primary.detail.isEmpty() ? primary.detail : ctx.getString(R.string.local_leave);
                    break;
                case SKIP:
                    reasonName = ctx.getString(R.string.day_skip);
                    break;
                default:
                    reasonName = ctx.getString(R.string.holiday);
                    break;
            }
        }
        return ctx.getString(R.string.skip_reason, md, reasonName);
    }

    public static String[] dayCountLines(Context ctx, DaySummary s) {
        String skip = ctx.getString(R.string.preview_skip_count, s.skipped);
        if (s.ringing > 0) return new String[]{ctx.getString(R.string.preview_ring_count, s.ringing), s.skipped > 0 ? skip : ""};
        if (s.skipped > 0) return new String[]{skip, ""};
        return new String[]{ctx.getString(s.ended > 0 ? R.string.preview_ended : R.string.preview_empty), ""};
    }

    public static String occurrenceTime(Context ctx, Alarm a, LocalDate date, ZoneId zone) {
        ZonedDateTime t = DateRules.triggerTime(a, date, zone);
        return formatTime(ctx, t.getHour(), t.getMinute());
    }

    public static String formatDayReasonDetail(Context ctx, State state, Alarm alarm,
                                               LocalDate date, DayEval eval,
                                               Instant now, ZoneId zone, boolean includeHistory) {
        if (!alarm.enabled) {
            return ctx.getString(R.string.closed);
        }
        String dk = date.toString();
        if (includeHistory && alarm.history != null && alarm.history.containsKey(dk)
                && (alarm.rearmedDates == null || !alarm.rearmedDates.contains(dk))) {
            String h = alarm.history.get(dk);
            if ("fired".equals(h)) return ctx.getString(R.string.fired);
            if ("missed".equals(h)) return ctx.getString(R.string.missed);
            if ("skipped".equals(h)) return ctx.getString(R.string.skipped);
        }

        boolean trad = Prefs.isTraditionalChinese(ctx);
        DayEval.ReasonKind kind = eval.primaryKind();
        if (!eval.ringsByRule && kind != DayEval.ReasonKind.REST && !DateRules.isScheduledSkip(alarm, state, date, eval)) {
            return ctx.getString(R.string.no_day_plan);
        }
        if (includeHistory && eval.ringsByRule && !DateRules.triggerTime(alarm, date, zone).toInstant().isAfter(now)) {
            return ctx.getString(R.string.elapsed_time);
        }
        switch (kind) {
            case OFF:
                return ctx.getString(R.string.closed);
            case EXTRA:
                return ctx.getString(R.string.day_extra) + " · " + ctx.getString(R.string.day_add);
            case SKIP:
                return ctx.getString(R.string.day_skip);
            case HOLIDAY:
            case LEAVE:
            case SHARED: {
                List<String> parts = new ArrayList<>();
                for (DayEval.Reason r : eval.reasons) {
                    if (r.kind == DayEval.ReasonKind.HOLIDAY) {
                        Source src = state != null && state.sources != null ? state.sources.get(r.sourceId) : null;
                        String srcName = Source.HK_ID.equals(r.sourceId)
                                ? ctx.getString(R.string.hk)
                                : (!r.sourceTitle.isEmpty() ? r.sourceTitle : ctx.getString(R.string.holiday));
                        String title = Source.HK_ID.equals(r.sourceId)
                                ? HkOfficial.localizeTitle(src, r.detail, trad)
                                : r.detail;
                        String p = !title.isEmpty() ? (srcName + " · " + title) : srcName;
                        if (!parts.contains(p)) parts.add(p);
                    } else if (r.kind == DayEval.ReasonKind.SHARED) {
                        String p = !r.detail.isEmpty()
                                ? (ctx.getString(R.string.shared) + " · " + r.detail)
                                : ctx.getString(R.string.shared);
                        if (!parts.contains(p)) parts.add(p);
                    } else if (r.kind == DayEval.ReasonKind.LEAVE) {
                        String p = !r.detail.isEmpty()
                                ? (ctx.getString(R.string.local_leave) + " · " + r.detail)
                                : ctx.getString(R.string.local_leave);
                        if (!parts.contains(p)) parts.add(p);
                    }
                }
                return TextUtils.join("；", parts);
            }
            case MAKEUP: {
                DayEval.Reason r = eval.reasons.get(0);
                StringBuilder sb = new StringBuilder(ctx.getString(R.string.makeup_ring));
                if (!r.sourceTitle.isEmpty()) sb.append(" · ").append(r.sourceTitle);
                if (!r.detail.isEmpty()) sb.append(" · ").append(r.detail);
                return sb.toString();
            }
            case NORMAL: {
                LocalDate today = now.atZone(zone).toLocalDate();
                if (date.equals(today)) {
                    ZonedDateTime trig = DateRules.triggerTime(alarm, date, zone);
                    if (!trig.toInstant().isAfter(now)) {
                        return ctx.getString(R.string.elapsed_time);
                    }
                }
                return ctx.getString(R.string.normal);
            }
            case REST:
            default:
                return alarm.isOnce()
                        ? ctx.getString(R.string.no_day_plan)
                        : ctx.getString(R.string.weekday_rest);
        }
    }

    public static String formatCoveredYears(Source hk) {
        if (hk == null || hk.years == null || hk.years.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Integer y : hk.years) {
            if (sb.length() > 0) sb.append("、");
            sb.append(y);
        }
        return sb.toString();
    }
}
