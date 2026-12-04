package hk.daymark.clock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import hk.daymark.clock.data.Store;
import hk.daymark.clock.system.AlarmLog;
import hk.daymark.clock.system.AlarmScheduler;

public class SystemReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        AlarmLog.d(context, "SYS_RX", "action=" + action);

        switch (action) {
            case Intent.ACTION_LOCKED_BOOT_COMPLETED:
                AlarmScheduler.reconcileOnBoot(context);
                break;

            case Intent.ACTION_BOOT_COMPLETED:
            case Intent.ACTION_USER_UNLOCKED:
                // Merge any receipts collected during Direct Boot, then reconcile
                Store.loadState(context);
                AlarmScheduler.reconcile(context, true);
                RefreshJob.scheduleAll(context);
                break;

            case Intent.ACTION_MY_PACKAGE_REPLACED:
                Store.loadState(context);
                AlarmScheduler.reconcile(context, true);
                RefreshJob.scheduleAll(context);
                break;

            case Intent.ACTION_TIME_CHANGED:
            case Intent.ACTION_TIMEZONE_CHANGED:
                AlarmScheduler.reconcileOnTimeChange(context);
                break;

            case "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED":
                AlarmScheduler.reconcile(context, true);
                break;

            default:
                break;
        }
    }
}
