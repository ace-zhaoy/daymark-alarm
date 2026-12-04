package hk.daymark.clock.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import hk.daymark.clock.BuildConfig;
import hk.daymark.clock.R;
import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.system.AlarmScheduler;
import hk.daymark.clock.system.AppUpdater;

/**
 * Settings tab matching 26-设置, 当前版本设置 (1.0.13), 27-铃声渐强, 28-语言选择, 29-繁体设置.
 */
public final class SettingsTab {
    private SettingsTab() {
    }

    public static View build(NavHost host) {
        Context ctx = host.activity();

        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(Ui.PAPER);
        LinearLayout col = Ui.contentColumn(ctx);
        sv.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Top header: clean title without duplicate version text
        col.addView(Ui.rootHeader(ctx, ctx.getString(R.string.settings), null));

        // 1. "准时响铃权限" group (4 rows)
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.exact), null, null));
        LinearLayout permCard = Ui.cardGroup(ctx);

        boolean exactOk = AlarmScheduler.canScheduleExact(ctx);
        Ui.addCardRow(ctx, permCard, R.drawable.ui_alarm_clock,
                ctx.getString(R.string.exact),
                exactOk ? ctx.getString(R.string.allowed) : ctx.getString(R.string.pending),
                null, true, v -> openExactAlarmSettings(host));

        boolean notifOk = AlarmScheduler.areNotificationsEnabled(ctx);
        Ui.addCardRow(ctx, permCard, R.drawable.ui_bell_ring,
                ctx.getString(R.string.notifications),
                notifOk ? ctx.getString(R.string.allowed) : ctx.getString(R.string.no_system_notice),
                null, true, v -> openNotificationSettings(host));

        AlarmScheduler.LockDisplayStatus lds = AlarmScheduler.checkLockDisplay(ctx);
        Ui.addCardRow(ctx, permCard, R.drawable.ui_shield_check,
                ctx.getString(R.string.fullscreen),
                lockDisplayMessage(ctx, lds),
                null, true, v -> openLockDisplayFix(host, lds));

        Ui.addCardRow(ctx, permCard, R.drawable.ui_battery_charging,
                ctx.getString(R.string.background),
                ctx.getString(R.string.battery_hint),
                null, true, v -> openBatterySettings(host));
        col.addView(permCard);

        // 2. "闹钟声音" group (铃声渐强)
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.alarm_sound), null, null));
        LinearLayout soundCard = Ui.cardGroup(ctx);
        Ui.addCardRow(ctx, soundCard, R.drawable.ui_volume_2,
                ctx.getString(R.string.crescendo),
                crescendoSummary(ctx),
                null, true, v -> showCrescendoDialog(host));
        col.addView(soundCard);

        // 3. "界面语言" group (界面语言, 时间格式, 假期地区)
        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.language), null, null));
        LinearLayout langCard = Ui.cardGroup(ctx);
        Ui.addCardRow(ctx, langCard, R.drawable.ui_languages,
                ctx.getString(R.string.language),
                languageSummary(ctx),
                null, true, v -> showLanguageDialog(host));

        String clockVal = DateFormat.is24HourFormat(ctx)
                ? ctx.getString(R.string.h24)
                : ctx.getString(R.string.h12);
        TextView clockTv = Ui.text(ctx, clockVal, 13, Ui.MUTED, Ui.TF_REGULAR);
        Ui.addCardRow(ctx, langCard, 0,
                ctx.getString(R.string.clock_format), ctx.getString(R.string.system),
                clockTv, false, null);

        TextView hkVal = Ui.text(ctx, ctx.getString(R.string.hong_kong), 13, Ui.MUTED, Ui.TF_REGULAR);
        Ui.addCardRow(ctx, langCard, 0,
                ctx.getString(R.string.region), ctx.getString(R.string.hk),
                hkVal, false, null);
        col.addView(langCard);

        col.addView(Ui.sectionHeader(ctx, ctx.getString(R.string.about_section), null, null));
        LinearLayout aboutCard = Ui.cardGroup(ctx);
        final int[] versionTaps = {0};
        final long[] lastVersionTap = {0L};
        View.OnClickListener versionTapListener = v -> {
            long now = System.currentTimeMillis();
            if (now - lastVersionTap[0] > 2500L) {
                versionTaps[0] = 0;
            }
            lastVersionTap[0] = now;
            versionTaps[0]++;
            if (versionTaps[0] >= 5) {
                versionTaps[0] = 0;
                host.pushScreen(new DebugLogScreen(host));
            }
        };
        if (BuildConfig.ENABLE_IN_APP_UPDATE) {
            Ui.addCardRow(ctx, aboutCard, R.drawable.ui_info,
                    ctx.getString(R.string.check_update),
                    null, null, true, v -> AppUpdater.checkManually(host.activity()));
            TextView verVal = Ui.text(ctx, BuildConfig.VERSION_NAME, 13, Ui.MUTED, Ui.TF_REGULAR);
            Ui.addCardRow(ctx, aboutCard, 0,
                    ctx.getString(R.string.version_label),
                    null, verVal, false, versionTapListener);
        } else {
            TextView verVal = Ui.text(ctx, BuildConfig.VERSION_NAME, 13, Ui.MUTED, Ui.TF_REGULAR);
            Ui.addCardRow(ctx, aboutCard, R.drawable.ui_info,
                    ctx.getString(R.string.version_label),
                    null, verVal, false, versionTapListener);
        }
        col.addView(aboutCard);

        return sv;
    }

    public static String lockDisplayMessage(Context ctx, AlarmScheduler.LockDisplayStatus status) {
        switch (status) {
            case READY:
                return ctx.getString(R.string.lock_display_ready);
            case NOTIFICATIONS_OFF:
                return ctx.getString(R.string.lock_display_notifications);
            case CHANNEL_OFF:
                return ctx.getString(R.string.lock_display_channel_off);
            case IMPORTANCE_LOW:
                return ctx.getString(R.string.lock_display_importance);
            case FULLSCREEN_DENIED:
                return ctx.getString(R.string.lock_display_permission);
            case INSTALL_PERMISSION_MISSING:
                return ctx.getString(R.string.lock_display_install_permission);
            case DND_TOTAL_SILENCE:
                return ctx.getString(R.string.lock_display_dnd);
            default:
                return ctx.getString(R.string.lock_display_ready);
        }
    }

    private static String crescendoSummary(Context ctx) {
        String mode = Prefs.getCrescendoMode(ctx);
        if (Prefs.CRESCENDO_ON.equals(mode)) {
            return ctx.getString(R.string.crescendo_on);
        }
        if (Prefs.CRESCENDO_OFF.equals(mode)) {
            return ctx.getString(R.string.crescendo_off);
        }
        Boolean sys = Prefs.readSystemCrescendo(ctx);
        if (Boolean.TRUE.equals(sys)) return ctx.getString(R.string.crescendo_system_on);
        if (Boolean.FALSE.equals(sys)) return ctx.getString(R.string.crescendo_system_off);
        return ctx.getString(R.string.crescendo_fallback);
    }

    private static String languageSummary(Context ctx) {
        String pref = Prefs.getLang(ctx);
        if (Prefs.LANG_SC.equals(pref)) return ctx.getString(R.string.simplified);
        if (Prefs.LANG_TC.equals(pref)) return ctx.getString(R.string.traditional);
        return ctx.getString(R.string.system);
    }

    private static void showCrescendoDialog(NavHost host) {
        Context ctx = host.activity();
        String[] labels = new String[]{
                ctx.getString(R.string.system),
                ctx.getString(R.string.crescendo_on),
                ctx.getString(R.string.crescendo_off)
        };
        String[] values = new String[]{
                Prefs.CRESCENDO_SYSTEM,
                Prefs.CRESCENDO_ON,
                Prefs.CRESCENDO_OFF
        };
        String cur = Prefs.getCrescendoMode(ctx);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(cur)) checked = i;
        }
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.crescendo)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    Prefs.setCrescendoMode(ctx, values[which]);
                    d.dismiss();
                    host.refreshUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void showLanguageDialog(NavHost host) {
        Context ctx = host.activity();
        String[] labels = new String[]{
                ctx.getString(R.string.system),
                ctx.getString(R.string.simplified),
                ctx.getString(R.string.traditional)
        };
        String[] values = new String[]{
                Prefs.LANG_SYSTEM,
                Prefs.LANG_SC,
                Prefs.LANG_TC
        };
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.language)
                .setItems(labels, (d, which) -> {
                    Prefs.setLang(ctx, values[which]);
                    host.activity().recreate();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public static void openExactAlarmSettings(NavHost host) {
        Context ctx = host.activity();
        if (Build.VERSION.SDK_INT >= 31) {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
            i.setData(Uri.parse("package:" + ctx.getPackageName()));
            if (tryStart(host, i)) return;
        }
        openAppDetails(host);
    }

    public static void openNotificationSettings(NavHost host) {
        Context ctx = host.activity();
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        i.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
        if (!tryStart(host, i)) {
            openAppDetails(host);
        }
    }

    public static void openLockDisplayFix(NavHost host, AlarmScheduler.LockDisplayStatus status) {
        Context ctx = host.activity();
        switch (status) {
            case NOTIFICATIONS_OFF:
                openNotificationSettings(host);
                return;
            case CHANNEL_OFF:
            case IMPORTANCE_LOW: {
                Intent ch = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
                ch.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
                ch.putExtra(Settings.EXTRA_CHANNEL_ID, AlarmScheduler.CHANNEL_ID);
                if (!tryStart(host, ch)) openNotificationSettings(host);
                return;
            }
            case FULLSCREEN_DENIED: {
                if (Build.VERSION.SDK_INT >= 34) {
                    Intent fsi = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT);
                    fsi.setData(Uri.parse("package:" + ctx.getPackageName()));
                    if (tryStart(host, fsi)) return;
                }
                openNotificationSettings(host);
                return;
            }
            case DND_TOTAL_SILENCE: {
                Intent snd = new Intent(Settings.ACTION_SOUND_SETTINGS);
                if (!tryStart(host, snd)) openNotificationSettings(host);
                return;
            }
            case READY:
            case INSTALL_PERMISSION_MISSING:
            default: {
                Intent ch = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
                ch.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
                ch.putExtra(Settings.EXTRA_CHANNEL_ID, AlarmScheduler.CHANNEL_ID);
                if (!tryStart(host, ch)) openNotificationSettings(host);
            }
        }
    }

    public static void openBatterySettings(NavHost host) {
        Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        if (!tryStart(host, i)) {
            openAppDetails(host);
        }
    }

    private static void openAppDetails(NavHost host) {
        Context ctx = host.activity();
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        i.setData(Uri.parse("package:" + ctx.getPackageName()));
        if (!tryStart(host, i)) {
            host.showToast(ctx.getString(R.string.system_unavailable));
        }
    }

    private static boolean tryStart(NavHost host, Intent intent) {
        try {
            host.activity().startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
