package hk.daymark.clock;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.format.DateFormat;
import android.widget.RemoteViews;

import androidx.core.content.ContextCompat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import hk.daymark.clock.data.Prefs;
import hk.daymark.clock.data.Store;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;
import hk.daymark.clock.system.AlarmLog;
import hk.daymark.clock.system.AlarmScheduler;
import hk.daymark.clock.system.ToneHelper;

public class RingService extends Service {
    private static final int NOTIF_ID_BASE = 2001;
    private static final long CRESCENDO_MS = 15_000L;
    private static final long GAIN_TICK_MS = 100L;
    private static final long[] VIBRATE_PATTERN = new long[]{0L, 500L, 600L, 250L, 1200L};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private MediaPlayer mediaPlayer;
    private String playingToken = null;
    private int playingVolume = 0;
    private long crescendoStartedElapsed = -1L;
    private float lastCrescendoGain;
    private boolean vibratingNow = false;
    private final List<Integer> postedNotifIds = new ArrayList<>();

    private final Runnable gainTick = this::advanceCrescendo;
    private final BroadcastReceiver activeChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { syncPlaybackAndNotifications(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        ContextCompat.registerReceiver(this, activeChanged, new IntentFilter(AlarmScheduler.ACTION_ACTIVE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private final Runnable timeoutCheck = new Runnable() {
        @Override
        public void run() {
            Context ctx = Prefs.wrapLocale(RingService.this);
            synchronized (Store.class) {
                long now = System.currentTimeMillis();
                TicketBook book = Store.loadTicketBook(ctx);
                List<String> expired = new ArrayList<>();
                for (Ticket t : book.active.values()) {
                    if (t.started > 0 && t.ringingAge(now, SystemClock.elapsedRealtime()) >= AlarmScheduler.AUTO_STOP_MS) {
                        expired.add(t.token);
                    }
                }
                if (!expired.isEmpty()) {
                    AlarmLog.d(ctx, "RING_TIMEOUT", "count=" + expired.size());
                    for (String tok : expired) {
                        book.active.remove(tok);
                    }
                    Store.saveTicketBook(ctx, book);
                    AlarmScheduler.reconcile(ctx, false);
                    notifyActiveChanged(ctx);
                }
            }
            syncPlaybackAndNotifications();
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Prefs.wrapLocale(newBase));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AlarmScheduler.ensureNotificationChannel(this);
        if (intent != null) {
            String action = intent.getAction();
            if (AlarmScheduler.ACTION_STOP.equals(action)) {
                String token = intent.getStringExtra(AlarmScheduler.EXTRA_TOKEN);
                AlarmScheduler.finishRinging(this, token, false);
                syncPlaybackAndNotifications();
                return START_NOT_STICKY;
            } else if (AlarmScheduler.ACTION_SNOOZE.equals(action)) {
                String token = intent.getStringExtra(AlarmScheduler.EXTRA_TOKEN);
                AlarmScheduler.finishRinging(this, token, true);
                syncPlaybackAndNotifications();
                return START_NOT_STICKY;
            }
        }

        TicketBook curBook = Store.loadTicketBook(this);
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        AlarmLog.d(this, "RING_SVC", "action=" + (intent != null ? intent.getAction() : "null")
                + " active=" + curBook.active.size()
                + " interactive=" + (pm != null && pm.isInteractive())
                + " locked=" + (km != null && km.isKeyguardLocked()));

        syncPlaybackAndNotifications();
        maybeLaunchRingActivity();
        notifyActiveChanged(this);
        return START_NOT_STICKY;
    }

    public static void stopTicket(Context ctx, String token) {
        AlarmScheduler.finishRinging(ctx, token, false);
        TicketBook book = Store.loadTicketBook(ctx);
        AlarmLog.d(ctx, "RING_STOP", "tok=" + AlarmLog.shortId(token) + " remaining=" + book.active.size());
        if (book.active.isEmpty()) {
            ctx.stopService(new Intent(ctx, RingService.class));
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancelAll();
        } else {
            Intent svc = new Intent(ctx, RingService.class);
            svc.setAction(AlarmScheduler.ACTION_ACTIVE_CHANGED);
            ctx.startForegroundService(svc);
        }
        notifyActiveChanged(ctx);
    }

    public static void snoozeTicket(Context ctx, String token) {
        AlarmScheduler.finishRinging(ctx, token, true);
        TicketBook book = Store.loadTicketBook(ctx);
        AlarmLog.d(ctx, "RING_SNOOZE", "tok=" + AlarmLog.shortId(token) + " remaining=" + book.active.size());
        if (book.active.isEmpty()) {
            ctx.stopService(new Intent(ctx, RingService.class));
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancelAll();
        } else {
            Intent svc = new Intent(ctx, RingService.class);
            svc.setAction(AlarmScheduler.ACTION_ACTIVE_CHANGED);
            ctx.startForegroundService(svc);
        }
        notifyActiveChanged(ctx);
    }

    public static void notifyActiveChanged(Context ctx) {
        Intent b = new Intent(AlarmScheduler.ACTION_ACTIVE_CHANGED);
        b.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(b);
    }

    private void syncPlaybackAndNotifications() {
        handler.removeCallbacks(timeoutCheck);
        TicketBook book = Store.loadTicketBook(this);
        List<Ticket> activeList = new ArrayList<>(book.active.values());

        if (activeList.isEmpty()) {
            stopAudio();
            stopVibration();
            cancelExtraNotifications();
            releaseWakeLock();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }

        acquireWakeLock();

        // 1. Update foreground + extra notifications
        updateNotifications(activeList);

        // 2. Select first active ticket with volume > 0 as audio leader
        Ticket audioLeader = null;
        boolean anyVibrate = false;
        long nextExpireMs = Long.MAX_VALUE;
        long now = System.currentTimeMillis();

        for (Ticket t : activeList) {
            if (audioLeader == null && t.volume > 0) {
                audioLeader = t;
            }
            if (t.vibrating) {
                anyVibrate = true;
            }
            long rem = AlarmScheduler.AUTO_STOP_MS - t.ringingAge(now, SystemClock.elapsedRealtime());
            if (rem < nextExpireMs) nextExpireMs = rem;
        }

        syncAudio(audioLeader);

        if (anyVibrate && !vibratingNow) {
            startVibration();
        } else if (!anyVibrate && vibratingNow) {
            stopVibration();
        }

        handler.postDelayed(timeoutCheck, Math.max(500L, nextExpireMs));
    }

    void syncAudio(Ticket leader) {
        if (leader != null && leader.token.equals(playingToken)) return;
        stopAudio();
        if (leader != null) startAudioFor(leader);
    }

    void startAudioFor(Ticket ticket) {
        String mode = Prefs.getCrescendoMode(this);
        MediaPlayer player = ToneHelper.createAlarmPlayer(this, ticket.tone, true);
        startPreparedAudio(ticket, player, mode);
    }

    void startPreparedAudio(Ticket ticket, MediaPlayer player, String mode) {
        boolean crescendo = Prefs.isCrescendoEffective(this, mode);
        float initialGain = ToneHelper.crescendoGain(ticket.volume, 0L, CRESCENDO_MS, crescendo);
        float targetGain = ToneHelper.crescendoGain(ticket.volume, CRESCENDO_MS, CRESCENDO_MS, crescendo);
        String error = null;
        if (player == null) {
            error = "prepare";
        } else {
            mediaPlayer = player;
            try {
                player.setVolume(initialGain, initialGain);
                player.start();
                playingToken = ticket.token;
                playingVolume = ticket.volume;
                if (crescendo) {
                    crescendoStartedElapsed = playbackClockMs();
                    lastCrescendoGain = initialGain;
                    handler.postDelayed(gainTick, GAIN_TICK_MS);
                }
            } catch (RuntimeException e) {
                error = e.getClass().getSimpleName();
                stopAudio();
            }
        }

        boolean isDefaultTone = ticket.tone == null || ticket.tone.isEmpty();
        AlarmLog.d(this, "RING_PLAY", "tok=" + AlarmLog.shortId(ticket.token)
                + " vol=" + ticket.volume
                + " crescendo=" + crescendo
                + " defaultTone=" + isDefaultTone
                + " ok=" + (error == null)
                + " mode=" + mode + " alarmStream=" + alarmStreamVolume()
                + " targetGain=" + targetGain
                + (error == null ? " startGain=" + initialGain : " error=" + error));
    }

    long playbackClockMs() {
        return SystemClock.elapsedRealtime();
    }

    void advanceCrescendo() {
        if (crescendoStartedElapsed < 0L) return;
        long elapsed = playbackClockMs() - crescendoStartedElapsed;
        float gain = ToneHelper.crescendoGain(playingVolume, elapsed, CRESCENDO_MS, true);
        String outcome = "complete";
        try {
            mediaPlayer.setVolume(gain, gain);
            lastCrescendoGain = gain;
        } catch (RuntimeException e) {
            outcome = "failed error=" + e.getClass().getSimpleName();
        }
        if (elapsed < CRESCENDO_MS) {
            handler.postDelayed(gainTick, Math.min(GAIN_TICK_MS, CRESCENDO_MS - elapsed));
        } else {
            finishCrescendo(elapsed, outcome);
        }
    }

    private void finishCrescendo(long elapsed, String outcome) {
        crescendoStartedElapsed = -1L;
        AlarmLog.d(this, "RING_GAIN_END", "tok=" + AlarmLog.shortId(playingToken)
                + " elapsedMs=" + elapsed + " gain=" + lastCrescendoGain
                + " alarmStream=" + alarmStreamVolume() + " status=" + outcome);
    }

    private String alarmStreamVolume() {
        try {
            AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (audio != null) {
                return audio.getStreamVolume(AudioManager.STREAM_ALARM) + "/"
                        + audio.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            }
        } catch (RuntimeException ignored) {
        }
        return "unknown";
    }

    private void stopAudio() {
        handler.removeCallbacks(gainTick);
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
            } catch (Exception ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
        if (crescendoStartedElapsed >= 0L) {
            finishCrescendo(playbackClockMs() - crescendoStartedElapsed, "stopped");
        }
        playingToken = null;
    }

    private void startVibration() {
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return;
        try {
            VibrationEffect effect = VibrationEffect.createWaveform(VIBRATE_PATTERN, 0);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            v.vibrate(effect, attrs);
            vibratingNow = true;
        } catch (Exception ignored) {
        }
    }

    private void stopVibration() {
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null) {
            try {
                v.cancel();
            } catch (Exception ignored) {
            }
        }
        vibratingNow = false;
    }

    private void updateNotifications(List<Ticket> activeList) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        // First ticket drives foreground service notification
        Notification primary = buildNotificationFor(activeList.get(0), true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID_BASE, primary, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID_BASE, primary);
        }

        // Additional active tickets get their own notifications
        List<Integer> newExtraIds = new ArrayList<>();
        for (int i = 1; i < activeList.size(); i++) {
            int nid = NOTIF_ID_BASE + i;
            nm.notify(nid, buildNotificationFor(activeList.get(i), false));
            newExtraIds.add(nid);
        }

        // Cancel stale extra notifications
        for (Integer oldId : postedNotifIds) {
            if (!newExtraIds.contains(oldId)) {
                nm.cancel(oldId);
            }
        }
        postedNotifIds.clear();
        postedNotifIds.addAll(newExtraIds);
    }

    private void cancelExtraNotifications() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            for (Integer id : postedNotifIds) {
                nm.cancel(id);
            }
        }
        postedNotifIds.clear();
    }

    private Notification buildNotificationFor(Ticket t, boolean withFullScreen) {
        Context ctx = Prefs.wrapLocale(this);
        String label = (t.label != null && !t.label.trim().isEmpty())
                ? t.label.trim()
                : ctx.getString(R.string.default_label);
        String timeStr = formatTicketTime(ctx, t);
        String title = label + " · " + timeStr;
        String status = t.nap ? ctx.getString(R.string.snoozed) : ctx.getString(R.string.ringing);
        int delayMin = t.delay > 0 ? t.delay : 5;

        Intent openIntent = new Intent(ctx, RingActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        PendingIntent openPi = PendingIntent.getActivity(
                ctx,
                AlarmScheduler.requestCodeFor("ring:" + t.token),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(ctx, AlarmReceiver.class);
        stopIntent.setAction(AlarmScheduler.ACTION_STOP);
        stopIntent.putExtra(AlarmScheduler.EXTRA_TOKEN, t.token);
        PendingIntent stopPi = PendingIntent.getBroadcast(
                ctx,
                AlarmScheduler.requestCodeFor("stop:" + t.token),
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent snoozeIntent = new Intent(ctx, AlarmReceiver.class);
        snoozeIntent.setAction(AlarmScheduler.ACTION_SNOOZE);
        snoozeIntent.putExtra(AlarmScheduler.EXTRA_TOKEN, t.token);
        PendingIntent snoozePi = PendingIntent.getBroadcast(
                ctx,
                AlarmScheduler.requestCodeFor("snooze:" + t.token),
                snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        RemoteViews compact = new RemoteViews(getPackageName(), R.layout.notification_ring_compact);
        compact.setTextViewText(R.id.notif_title, title);
        compact.setTextViewText(R.id.notif_text, status);
        compact.setTextViewText(R.id.notif_stop, ctx.getString(R.string.stop));
        compact.setOnClickPendingIntent(R.id.notif_stop, stopPi);

        Notification.Action.Builder stopAction = new Notification.Action.Builder(
                null, ctx.getString(R.string.stop), stopPi);
        Notification.Action.Builder snoozeAction = new Notification.Action.Builder(
                null, ctx.getString(R.string.nap_action, delayMin), snoozePi);
        if (Build.VERSION.SDK_INT >= 31) {
            stopAction.setAuthenticationRequired(false);
            snoozeAction.setAuthenticationRequired(false);
        }

        Notification.Builder nb = new Notification.Builder(ctx, AlarmScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_alarm)
                .setContentTitle(title)
                .setContentText(status)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setContentIntent(openPi)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(compact)
                .addAction(stopAction.build())
                .addAction(snoozeAction.build());

        if (withFullScreen) {
            nb.setFullScreenIntent(openPi, true);
        }
        return nb.build();
    }

    private void maybeLaunchRingActivity() {
        if (Build.VERSION.SDK_INT >= 29) {
            // Android 10+ uses the high-priority fullScreenIntent on the foreground notification
            return;
        }
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean locked = km != null && km.isKeyguardLocked();
        boolean screenOff = pm != null && !pm.isInteractive();
        if (locked || screenOff) {
            try {
                Intent i = new Intent(this, RingActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
                startActivity(i);
            } catch (Exception ignored) {
            }
        }
    }

    private String formatTicketTime(Context ctx, Ticket t) {
        ZonedDateTime zdt = Instant.ofEpochMilli(t.due > 0 ? t.due : System.currentTimeMillis())
                .atZone(ZoneId.systemDefault());
        int h = zdt.getHour();
        int m = zdt.getMinute();
        if (DateFormat.is24HourFormat(ctx)) {
            return String.format(Locale.US, "%02d:%02d", h, m);
        }
        int h12 = h % 12;
        if (h12 == 0) h12 = 12;
        String ap = h < 12 ? "AM" : "PM";
        return String.format(Locale.US, "%d:%02d %s", h12, m, ap);
    }

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "daymark:ring-service");
                wakeLock.setReferenceCounted(false);
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(AlarmScheduler.AUTO_STOP_MS + 60_000L);
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    @Override
    public void onDestroy() {
        unregisterReceiver(activeChanged);
        handler.removeCallbacksAndMessages(null);
        stopAudio();
        stopVibration();
        cancelExtraNotifications();
        releaseWakeLock();
        super.onDestroy();
    }
}
