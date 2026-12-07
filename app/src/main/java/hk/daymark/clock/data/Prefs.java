package hk.daymark.clock.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.LocaleList;
import android.provider.Settings;

import java.util.Locale;

public final class Prefs {
    public static final String LANG_SYSTEM = "system";
    public static final String LANG_SC = "zh-Hans";
    public static final String LANG_TC = "zh-Hant";

    public static final String CRESCENDO_SYSTEM = "SYSTEM";
    public static final String CRESCENDO_ON = "ON";
    public static final String CRESCENDO_OFF = "OFF";

    private Prefs() {
    }

    public static Context deContext(Context ctx) {
        return ctx.isDeviceProtectedStorage() ? ctx : ctx.createDeviceProtectedStorageContext();
    }

    public static String getLang(Context ctx) {
        SharedPreferences sp = deContext(ctx).getSharedPreferences("ui", Context.MODE_PRIVATE);
        String v = sp.getString("lang", LANG_SYSTEM);
        if (!LANG_SC.equals(v) && !LANG_TC.equals(v)) {
            return LANG_SYSTEM;
        }
        return v;
    }

    public static void setLang(Context ctx, String lang) {
        String val = (LANG_SC.equals(lang) || LANG_TC.equals(lang)) ? lang : LANG_SYSTEM;
        deContext(ctx).getSharedPreferences("ui", Context.MODE_PRIVATE)
                .edit().putString("lang", val).commit();
    }

    public static boolean isTraditionalChinese(Context ctx) {
        String pref = getLang(ctx);
        if (LANG_TC.equals(pref)) return true;
        if (LANG_SC.equals(pref)) return false;
        Locale loc = ctx.getResources().getConfiguration().getLocales().get(0);
        if (loc == null) return false;
        String script = loc.getScript();
        if ("Hant".equalsIgnoreCase(script)) return true;
        if ("Hans".equalsIgnoreCase(script)) return false;
        String country = loc.getCountry();
        return "TW".equalsIgnoreCase(country) || "HK".equalsIgnoreCase(country) || "MO".equalsIgnoreCase(country);
    }

    public static Context wrapLocale(Context base) {
        String pref = getLang(base);
        if (LANG_SYSTEM.equals(pref)) {
            return base;
        }
        Locale locale = LANG_TC.equals(pref)
                ? Locale.forLanguageTag("zh-Hant")
                : Locale.forLanguageTag("zh-Hans");
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocales(new LocaleList(locale));
        return base.createConfigurationContext(cfg);
    }

    public static String getCrescendoMode(Context ctx) {
        SharedPreferences sp = deContext(ctx).getSharedPreferences("sound", Context.MODE_PRIVATE);
        String v = sp.getString("crescendo", CRESCENDO_SYSTEM);
        if (!CRESCENDO_ON.equals(v) && !CRESCENDO_OFF.equals(v)) {
            return CRESCENDO_SYSTEM;
        }
        return v;
    }

    public static void setCrescendoMode(Context ctx, String mode) {
        String val = (CRESCENDO_ON.equals(mode) || CRESCENDO_OFF.equals(mode)) ? mode : CRESCENDO_SYSTEM;
        deContext(ctx).getSharedPreferences("sound", Context.MODE_PRIVATE)
                .edit().putString("crescendo", val).commit();
    }

    /**
     * Reads Flyme's public system setting "mode_ring_up":
     * returns Boolean.TRUE (1), Boolean.FALSE (0), or null if unavailable.
     */
    public static Boolean readSystemCrescendo(Context ctx) {
        try {
            int v = Settings.System.getInt(ctx.getContentResolver(), "mode_ring_up", -1);
            if (v == 1) return Boolean.TRUE;
            if (v == 0) return Boolean.FALSE;
        } catch (Exception ignored) {
        }
        return null;
    }

    public static boolean isCrescendoEffective(Context ctx) {
        return isCrescendoEffective(ctx, getCrescendoMode(ctx));
    }

    public static boolean isCrescendoEffective(Context ctx, String mode) {
        if (CRESCENDO_ON.equals(mode)) return true;
        if (CRESCENDO_OFF.equals(mode)) return false;
        Boolean sys = readSystemCrescendo(ctx);
        return sys == null || sys;
    }

    public static int getIgnoredUpdateVersion(Context ctx) {
        SharedPreferences sp = deContext(ctx).getSharedPreferences("ui", Context.MODE_PRIVATE);
        return sp.getInt("ignored_update_code", 0);
    }

    public static void setIgnoredUpdateVersion(Context ctx, int versionCode) {
        deContext(ctx).getSharedPreferences("ui", Context.MODE_PRIVATE)
                .edit().putInt("ignored_update_code", versionCode).apply();
    }
}
