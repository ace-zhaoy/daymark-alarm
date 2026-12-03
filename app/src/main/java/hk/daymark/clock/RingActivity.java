package hk.daymark.clock;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;
import hk.daymark.clock.system.AlarmScheduler;
import hk.daymark.clock.ui.ClockDialView;
import hk.daymark.clock.ui.Ui;

public class RingActivity extends Activity {
    private LinearLayout root;

    private final BroadcastReceiver activeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            render();
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Prefs.wrapLocale(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        );

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PINE);
        root.setFitsSystemWindows(true);
        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(AlarmScheduler.ACTION_ACTIVE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(activeReceiver, f, RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(activeReceiver, f);
        }
        render();
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(activeReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        render();
    }

    private void render() {
        TicketBook book = Store.loadTicketBook(this);
        List<Ticket> active = new ArrayList<>(book.active.values());
        if (active.isEmpty()) {
            finishAndRemoveTask();
            return;
        }

        root.removeAllViews();
        Ticket primary = active.get(0);
        ZonedDateTime zdt = Instant.ofEpochMilli(primary.due > 0 ? primary.due : System.currentTimeMillis())
                .atZone(ZoneId.systemDefault());

        boolean scrollable = active.size() > 2;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);

        // Top brand bar: sunrise icon + 朝历 (15sp)
        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brandLp.topMargin = Ui.dp(this, 14);
        brandRow.setLayoutParams(brandLp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ui_sunrise);
        icon.setColorFilter(Ui.CREAM);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20));
        icLp.rightMargin = Ui.dp(this, 6);
        icon.setLayoutParams(icLp);
        brandRow.addView(icon);

        TextView brandTxt = new TextView(this);
        brandTxt.setText(R.string.app_name);
        brandTxt.setTextColor(Ui.CREAM);
        brandTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        brandTxt.setIncludeFontPadding(false);
        brandRow.addView(brandTxt);
        content.addView(brandRow);

        // Spacer above dial for 1-2 alarms
        if (!scrollable) {
            View topSpacer = new View(this);
            topSpacer.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, active.size() == 1 ? 1.1f : 0.45f));
            content.addView(topSpacer);
        }

        // Clock Dial (120dp)
        ClockDialView dial = new ClockDialView(this);
        dial.setTime(zdt.getHour(), zdt.getMinute());
        LinearLayout.LayoutParams dialLp = new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120));
        if (scrollable) dialLp.topMargin = Ui.dp(this, 20);
        dial.setLayoutParams(dialLp);
        content.addView(dial);

        // Date (16sp)
        TextView dateTv = new TextView(this);
        dateTv.setText(Ui.formatMonthDayWeekday(this, zdt.toLocalDate()));
        dateTv.setTextColor(Color.parseColor("#CBD7CC"));
        dateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        dateTv.setIncludeFontPadding(false);
        LinearLayout.LayoutParams dateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dateLp.topMargin = Ui.dp(this, 22);
        dateTv.setLayoutParams(dateLp);
        content.addView(dateTv);

        // Time (72sp condensed, -0.035em)
        TextView timeTv = new TextView(this);
        timeTv.setText(formatClockTime(zdt));
        timeTv.setTextColor(Ui.CREAM);
        timeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 72);
        timeTv.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
        timeTv.setLetterSpacing(-0.035f);
        timeTv.setIncludeFontPadding(false);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timeLp.topMargin = Ui.dp(this, 4);
        timeTv.setLayoutParams(timeLp);
        content.addView(timeTv);

        if (active.size() == 1) {
            String lbl = primary.label != null && !primary.label.trim().isEmpty()
                    ? primary.label.trim() : getString(R.string.default_label);
            TextView lblTv = new TextView(this);
            lblTv.setText(lbl);
            lblTv.setTextColor(Ui.CREAM);
            lblTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            lblTv.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lblLp.topMargin = Ui.dp(this, 10);
            lblTv.setLayoutParams(lblLp);
            content.addView(lblTv);
        }

        // Status ("正在响铃" 14sp)
        TextView statusTv = new TextView(this);
        statusTv.setText(primary.nap ? R.string.snoozed : R.string.ringing);
        statusTv.setTextColor(Color.parseColor("#B6C6B9"));
        statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusTv.setIncludeFontPadding(false);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = Ui.dp(this, 8);
        statusTv.setLayoutParams(stLp);
        content.addView(statusTv);

        // Action buttons container (22dp horizontal margins)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.leftMargin = Ui.dp(this, 22);
        actLp.rightMargin = Ui.dp(this, 22);
        actLp.bottomMargin = Ui.dp(this, 20);
        if (scrollable) {
            actLp.topMargin = Ui.dp(this, 24);
        }
        actions.setLayoutParams(actLp);

        for (int i = 0; i < active.size(); i++) {
            Ticket t = active.get(i);
            if (active.size() > 1) {
                String lbl = t.label != null && !t.label.trim().isEmpty()
                        ? t.label.trim() : getString(R.string.default_label);
                TextView itemLbl = new TextView(this);
                itemLbl.setText(lbl);
                itemLbl.setTextColor(Ui.CREAM);
                itemLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
                itemLbl.setIncludeFontPadding(false);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) ilp.topMargin = Ui.dp(this, 14);
                ilp.bottomMargin = Ui.dp(this, 6);
                itemLbl.setLayoutParams(ilp);
                actions.addView(itemLbl);
            }

            // Stop button (pale mint fill, green ink)
            TextView stopBtn = new TextView(this);
            stopBtn.setText(R.string.stop);
            stopBtn.setTextColor(Ui.GREEN);
            stopBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            stopBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            stopBtn.setIncludeFontPadding(false);
            stopBtn.setGravity(Gravity.CENTER);
            stopBtn.setMinHeight(Ui.dp(this, 48));
            GradientDrawable stopBg = new GradientDrawable();
            stopBg.setColor(Ui.MINT);
            stopBg.setCornerRadius(Ui.dp(this, 14));
            stopBtn.setBackground(stopBg);
            stopBtn.setOnClickListener(v -> RingService.stopTicket(this, t.token));
            actions.addView(stopBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Snooze button (translucent dark green with subtle border, 5dp below Stop)
            int delayMin = t.delay > 0 ? t.delay : 5;
            TextView napBtn = new TextView(this);
            napBtn.setText(getString(R.string.nap_action, delayMin));
            napBtn.setTextColor(Ui.CREAM);
            napBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            napBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            napBtn.setIncludeFontPadding(false);
            napBtn.setGravity(Gravity.CENTER);
            napBtn.setMinHeight(Ui.dp(this, 48));
            GradientDrawable napBg = new GradientDrawable();
            napBg.setColor(Color.parseColor("#254E43"));
            napBg.setStroke(Ui.dp(this, 1), Color.parseColor("#4D7066"));
            napBg.setCornerRadius(Ui.dp(this, 14));
            napBtn.setBackground(napBg);
            LinearLayout.LayoutParams napLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            napLp.topMargin = Ui.dp(this, 5);
            napBtn.setLayoutParams(napLp);
            napBtn.setOnClickListener(v -> RingService.snoozeTicket(this, t.token));
            actions.addView(napBtn);
        }

        if (scrollable) {
            content.addView(actions);
            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true);
            sv.addView(content, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(sv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            View bottomSpacer = new View(this);
            bottomSpacer.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, active.size() == 1 ? 1.2f : 0.7f));
            content.addView(bottomSpacer);
            content.addView(actions);
            root.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private String formatClockTime(ZonedDateTime zdt) {
        int h = zdt.getHour();
        int m = zdt.getMinute();
        if (DateFormat.is24HourFormat(this)) {
            return String.format(Locale.US, "%02d:%02d", h, m);
        }
        int h12 = h % 12;
        if (h12 == 0) h12 = 12;
        return String.format(Locale.US, "%d:%02d", h12, m);
    }
}
