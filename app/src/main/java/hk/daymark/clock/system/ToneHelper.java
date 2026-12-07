package hk.daymark.clock.system;

import android.content.Context;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import hk.daymark.clock.R;
import hk.daymark.clock.data.Prefs;

public final class ToneHelper {
    private static final double CRESCENDO_START_FRACTION = 0.05;
    private static final Pattern HAS_CJK = Pattern.compile("[\\u4E00-\\u9FFF]");

    private static final Map<String, Integer> KNOWN_TONES = new LinkedHashMap<>();

    static {
        KNOWN_TONES.put("alarm_beep_01", R.string.tone_name_alarm_beep_01);
        KNOWN_TONES.put("alarm_beep_02", R.string.tone_name_alarm_beep_02);
        KNOWN_TONES.put("alarm_beep_03", R.string.tone_name_alarm_beep_03);
        KNOWN_TONES.put("alarm_buzzer", R.string.tone_name_alarm_buzzer);
        KNOWN_TONES.put("alarm_classic", R.string.tone_name_alarm_classic);
        KNOWN_TONES.put("alarm_rooster_02", R.string.tone_name_alarm_rooster_02);
        KNOWN_TONES.put("argon", R.string.tone_name_argon);
        KNOWN_TONES.put("barium", R.string.tone_name_barium);
        KNOWN_TONES.put("carbon", R.string.tone_name_carbon);
        KNOWN_TONES.put("cesium", R.string.tone_name_cesium);
        KNOWN_TONES.put("fermium", R.string.tone_name_fermium);
        KNOWN_TONES.put("hassium", R.string.tone_name_hassium);
        KNOWN_TONES.put("helium", R.string.tone_name_helium);
        KNOWN_TONES.put("krypton", R.string.tone_name_krypton);
        KNOWN_TONES.put("neon", R.string.tone_name_neon);
        KNOWN_TONES.put("neptunium", R.string.tone_name_neptunium);
        KNOWN_TONES.put("nobelium", R.string.tone_name_nobelium);
        KNOWN_TONES.put("osmium", R.string.tone_name_osmium);
        KNOWN_TONES.put("oxygen", R.string.tone_name_oxygen);
        KNOWN_TONES.put("platinum", R.string.tone_name_platinum);
        KNOWN_TONES.put("plutonium", R.string.tone_name_plutonium);
        KNOWN_TONES.put("promethium", R.string.tone_name_promethium);
        KNOWN_TONES.put("scandium", R.string.tone_name_scandium);
    }

    private ToneHelper() {
    }

    public static class ToneItem {
        public final String uri;
        public final String displayName;
        public final String rawTitle;

        public ToneItem(String uri, String displayName, String rawTitle) {
            this.uri = uri;
            this.displayName = displayName;
            this.rawTitle = rawTitle;
        }
    }

    public static List<ToneItem> listAlarmTones(Context ctx) {
        List<ToneItem> items = new ArrayList<>();
        items.add(new ToneItem("", ctx.getString(R.string.default_tone), ""));

        List<ToneItem> systemItems = new ArrayList<>();
        try {
            RingtoneManager rm = new RingtoneManager(ctx);
            rm.setType(RingtoneManager.TYPE_ALARM);
            Cursor cursor = rm.getCursor();
            if (cursor != null) {
                int unknownIndex = 1;
                while (cursor.moveToNext()) {
                    String rawTitle = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX);
                    Uri uri = rm.getRingtoneUri(cursor.getPosition());
                    if (uri == null) continue;
                    String uriStr = uri.toString();
                    String localized = resolveToneName(ctx, uriStr, rawTitle, unknownIndex);
                    if (localized.startsWith(ctx.getString(R.string.numbered_alarm_tone, "").trim())) {
                        unknownIndex++;
                    }
                    systemItems.add(new ToneItem(uriStr, localized, rawTitle != null ? rawTitle : ""));
                }
            }
        } catch (Exception ignored) {
        }

        Collections.sort(systemItems, Comparator.comparing(a -> a.rawTitle != null ? a.rawTitle.toLowerCase(Locale.ROOT) : ""));
        items.addAll(systemItems);
        return items;
    }

    public static String displayNameForUri(Context ctx, String toneUri) {
        if (toneUri == null || toneUri.isEmpty()) {
            return ctx.getString(R.string.default_tone);
        }
        try {
            Uri uri = Uri.parse(toneUri);
            Ringtone r = RingtoneManager.getRingtone(ctx, uri);
            if (r != null) {
                String raw = r.getTitle(ctx);
                if (raw != null && !raw.trim().isEmpty()) {
                    return resolveToneName(ctx, toneUri, raw, 0);
                }
            }
        } catch (Exception ignored) {
        }
        return ctx.getString(R.string.saved_tone);
    }

    public static boolean isToneAvailable(Context ctx, String toneUri) {
        if (toneUri == null || toneUri.isEmpty()) return true;
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(ctx, Uri.parse(toneUri));
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (mp != null) {
                try {
                    mp.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static boolean isSystemAlarmVolumeZero(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        return am != null && am.getStreamVolume(AudioManager.STREAM_ALARM) <= 0;
    }

    public static String resolveToneName(Context ctx, String uriStr, String rawTitle, int unknownIndex) {
        if (rawTitle == null || rawTitle.trim().isEmpty()) {
            return unknownIndex > 0
                    ? ctx.getString(R.string.numbered_alarm_tone, String.valueOf(unknownIndex))
                    : ctx.getString(R.string.saved_tone);
        }
        String trimmed = rawTitle.trim();
        if (HAS_CJK.matcher(trimmed).find()) {
            return trimmed;
        }

        // Normalize key for dictionary lookup
        String norm = trimmed.toLowerCase(Locale.ROOT)
                .replaceAll("\\.[a-z0-9]{2,4}$", "")
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");

        Integer resId = KNOWN_TONES.get(norm);
        if (resId != null) {
            return ctx.getString(resId);
        }

        // Try Android framework sound_name_* resources
        try {
            int fwId = ctx.getResources().getIdentifier("sound_name_" + norm, "string", "android");
            if (fwId != 0) {
                String fw = ctx.getResources().getString(fwId);
                if (fw != null && HAS_CJK.matcher(fw).find()) {
                    return fw;
                }
            }
        } catch (Exception ignored) {
        }

        // Internal system alarm fallback numbering with original name
        boolean isInternal = uriStr != null && uriStr.contains("/internal/");
        if (isInternal && unknownIndex > 0) {
            return ctx.getString(R.string.numbered_alarm_tone, String.valueOf(unknownIndex)) + " (" + trimmed + ")";
        }
        return trimmed;
    }

    /** Raises the gain at a constant rate in dB until it reaches the alarm's target. */
    public static float crescendoGain(int volumePercent, long elapsedMs, long durationMs, boolean crescendoEnabled) {
        float target = Math.max(0f, Math.min(1f, volumePercent / 100f));
        if (!crescendoEnabled || durationMs <= 0L) {
            return target;
        }
        double p = Math.max(0.0, Math.min(1.0, (double) elapsedMs / (double) durationMs));
        double mult = Math.pow(CRESCENDO_START_FRACTION, 1.0 - p);
        return (float) (target * mult);
    }

    public static MediaPlayer createAlarmPlayer(Context ctx, String toneUri, boolean looping) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        List<Uri> candidates = new ArrayList<>();
        if (toneUri != null && !toneUri.isEmpty()) {
            try {
                candidates.add(Uri.parse(toneUri));
            } catch (Exception ignored) {
            }
        }
        Uri defAlarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (defAlarm != null) candidates.add(defAlarm);
        Uri defNotif = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        if (defNotif != null) candidates.add(defNotif);

        for (Uri u : candidates) {
            MediaPlayer mp = null;
            try {
                mp = new MediaPlayer();
                mp.setAudioAttributes(attrs);
                mp.setLooping(looping);
                mp.setDataSource(ctx, u);
                mp.prepare();
                return mp;
            } catch (Exception e) {
                if (mp != null) {
                    try {
                        mp.release();
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        // Bundled fallback: daybreak.wav
        try {
            android.content.res.AssetFileDescriptor afd = ctx.getResources().openRawResourceFd(R.raw.daybreak);
            if (afd != null) {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(attrs);
                mp.setLooping(looping);
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
                mp.prepare();
                return mp;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static class PreviewPlayer {
        private static final long PREVIEW_RAMP_MS = 3_000L;
        private static final long PREVIEW_TOTAL_MS = 3_500L;
        private static final long TICK_MS = 100L;

        private final Handler handler = new Handler(Looper.getMainLooper());
        private MediaPlayer player;
        private long startTime;
        private int volumePercent;
        private boolean crescendo;

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (player == null) return;
                long elapsed = android.os.SystemClock.elapsedRealtime() - startTime;
                if (elapsed >= PREVIEW_TOTAL_MS) {
                    stop();
                    return;
                }
                float g = crescendoGain(volumePercent, elapsed, PREVIEW_RAMP_MS, crescendo);
                try {
                    player.setVolume(g, g);
                } catch (Exception ignored) {
                }
                handler.postDelayed(this, TICK_MS);
            }
        };

        public void play(Context ctx, String toneUri, int volumePercent) {
            stop();
            this.volumePercent = volumePercent;
            this.crescendo = Prefs.isCrescendoEffective(ctx);
            this.player = createAlarmPlayer(ctx, toneUri, true);
            if (this.player == null) return;
            this.startTime = android.os.SystemClock.elapsedRealtime();
            float initGain = crescendoGain(volumePercent, 0L, PREVIEW_RAMP_MS, crescendo);
            try {
                player.setVolume(initGain, initGain);
                player.start();
                handler.postDelayed(tick, TICK_MS);
            } catch (Exception e) {
                stop();
            }
        }

        public void stop() {
            handler.removeCallbacks(tick);
            if (player != null) {
                try {
                    if (player.isPlaying()) player.stop();
                } catch (Exception ignored) {
                }
                try {
                    player.release();
                } catch (Exception ignored) {
                }
                player = null;
            }
        }
    }
}
