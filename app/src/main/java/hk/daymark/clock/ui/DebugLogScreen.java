package hk.daymark.clock.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import hk.daymark.clock.R;
import hk.daymark.clock.system.AlarmLog;

/**
 * Diagnostic log viewer reachable via 5 taps on the version row in Settings.
 */
public final class DebugLogScreen implements NavHost.Screen {
    private final NavHost host;
    private TextView logTv;

    public DebugLogScreen(NavHost host) {
        this.host = host;
    }

    @Override
    public View buildView() {
        Context ctx = host.activity();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PAPER);

        root.addView(Ui.subPageBar(
                ctx,
                ctx.getString(R.string.debug_log_title),
                host::popScreen,
                0,
                null,
                null
        ));

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 6), Ui.dp(ctx, 20), Ui.dp(ctx, 10));

        actions.addView(actionButton(ctx, ctx.getString(R.string.debug_log_refresh),
                Ui.SOFT, Ui.INK, v -> reloadReport()),
                actionLp(ctx, Ui.dp(ctx, 8)));

        actions.addView(actionButton(ctx, ctx.getString(R.string.debug_log_copy),
                Ui.PINE, Ui.CREAM, v -> copyReport()),
                actionLp(ctx, Ui.dp(ctx, 8)));

        actions.addView(actionButton(ctx, ctx.getString(R.string.debug_log_clear),
                Ui.SOFT, Ui.INK, v -> clearReport()),
                actionLp(ctx, 0));

        root.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(ctx);
        sv.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), Ui.dp(ctx, 20));
        sv.setClipToPadding(false);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.bordered(ctx, Ui.SURFACE, Ui.EDGE, 1, 14));
        card.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 14), Ui.dp(ctx, 14), Ui.dp(ctx, 14));

        logTv = new TextView(ctx);
        logTv.setTypeface(Typeface.MONOSPACE);
        logTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logTv.setTextColor(Ui.INK);
        logTv.setLineSpacing(Ui.dpF(ctx, 2), 1.0f);
        logTv.setTextIsSelectable(true);
        logTv.setText(AlarmLog.buildFullReport(ctx));

        card.addView(logTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.addView(card, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return root;
    }

    @Override
    public void onResume() {
        reloadReport();
    }

    private void reloadReport() {
        if (logTv != null) {
            logTv.setText(AlarmLog.buildFullReport(host.activity()));
        }
    }

    private void copyReport() {
        Context ctx = host.activity();
        String text = logTv != null && logTv.getText() != null
                ? logTv.getText().toString()
                : AlarmLog.buildFullReport(ctx);
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("daymark-debug-log", text));
            host.showToast(ctx.getString(R.string.debug_log_copied));
        }
    }

    private void clearReport() {
        Context ctx = host.activity();
        AlarmLog.clear(ctx);
        reloadReport();
        host.showToast(ctx.getString(R.string.debug_log_cleared));
    }

    private static TextView actionButton(Context ctx, String label, int bg, int fg, View.OnClickListener onClick) {
        TextView tv = Ui.text(ctx, label, 13, fg, Ui.TF_MEDIUM);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.rounded(ctx, bg, 10));
        tv.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10));
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(onClick);
        return tv;
    }

    private static LinearLayout.LayoutParams actionLp(Context ctx, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = rightMarginPx;
        return lp;
    }
}
