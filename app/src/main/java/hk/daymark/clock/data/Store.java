package hk.daymark.clock.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.TreeSet;

import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Receipt;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.TicketBook;

public final class Store {
    public static final int BOOT_FORMAT = 2;

    private static final Gson GSON = new GsonBuilder().create();
    private static final Object LOCK = new Object();

    private Store() {
    }

    public static Gson gson() {
        return GSON;
    }

    public static boolean isUserUnlocked(Context ctx) {
        UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
        return um == null || um.isUserUnlocked();
    }

    public static State loadState(Context ctx) {
        synchronized (LOCK) {
            if (isUserUnlocked(ctx)) {
                return loadCredentialState(ctx);
            }
            return loadBootPlan(ctx);
        }
    }

    public static State loadCredentialState(Context ctx) {
        synchronized (LOCK) {
            SharedPreferences sp = ctx.getSharedPreferences("calendar", Context.MODE_PRIVATE);
            String raw = sp.getString("state", null);
            State state = null;
            if (raw != null && !raw.isEmpty()) {
                try {
                    state = GSON.fromJson(raw, State.class);
                } catch (Exception ignored) {
                }
            }
            boolean changed = false;
            if (state == null) {
                state = new State();
                changed = true;
            }
            state.normalize();

            if (!state.sources.containsKey(Source.HK_ID)) {
                Source hk = loadBundledHkSource(ctx);
                if (hk != null) {
                    state.sources.put(Source.HK_ID, hk);
                    changed = true;
                }
            }

            // Merge any Direct Boot receipts
            TicketBook book = loadTicketBook(ctx);
            if (!book.receipts.isEmpty()) {
                for (Receipt r : book.receipts) {
                    Alarm a = state.findAlarm(r.id);
                    if (a != null && a.scheduleVersion == r.scheduleVersion) {
                        a.history.put(r.day, r.status);
                        a.rearmedDates.remove(r.day);
                        if (a.isOnce() && r.day.equals(a.date)
                                && DateRules.nextOccurrence(a, state, Instant.now(), ZoneId.systemDefault()) == null) {
                            a.enabled = false;
                        }
                        changed = true;
                    }
                }
                book.receipts.clear();
                saveTicketBook(ctx, book);
            }

            if (changed) {
                saveState(ctx, state);
            } else {
                ensureBootPlanUpToDate(ctx, state, sp.getLong("version", 0L));
            }
            return state;
        }
    }

    public static void saveState(Context ctx, State state) {
        synchronized (LOCK) {
            state.normalize();
            if (!isUserUnlocked(ctx)) {
                saveBootPlan(ctx, state, getBootVersion(ctx) + 1);
                return;
            }
            SharedPreferences sp = ctx.getSharedPreferences("calendar", Context.MODE_PRIVATE);
            long nextVer = sp.getLong("version", 0L) + 1L;
            String json = GSON.toJson(state);
            sp.edit()
                    .putString("state", json)
                    .putLong("version", nextVer)
                    .commit();

            State bootPlan = DateRules.buildBootPlan(state, Instant.now(), ZoneId.systemDefault());
            saveBootPlan(ctx, bootPlan, nextVer);
        }
    }

    public static State loadBootPlan(Context ctx) {
        synchronized (LOCK) {
            SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("boot_rules", Context.MODE_PRIVATE);
            String raw = sp.getString("plan", null);
            State plan = null;
            if (raw != null && !raw.isEmpty()) {
                try {
                    plan = GSON.fromJson(raw, State.class);
                } catch (Exception ignored) {
                }
            }
            if (plan == null) {
                plan = new State();
            }
            plan.normalize();
            return plan;
        }
    }

    private static long getBootVersion(Context ctx) {
        SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("boot_rules", Context.MODE_PRIVATE);
        return sp.getLong("version", 0L);
    }

    public static long getStateVersion(Context ctx) {
        synchronized (LOCK) {
            if (isUserUnlocked(ctx)) {
                return ctx.getSharedPreferences("calendar", Context.MODE_PRIVATE).getLong("version", 0L);
            }
            return getBootVersion(ctx);
        }
    }

    private static void ensureBootPlanUpToDate(Context ctx, State state, long ceVersion) {
        SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("boot_rules", Context.MODE_PRIVATE);
        int fmt = sp.getInt("format", 0);
        long deVer = sp.getLong("version", -1L);
        if (fmt != BOOT_FORMAT || deVer != ceVersion) {
            State bootPlan = DateRules.buildBootPlan(state, Instant.now(), ZoneId.systemDefault());
            saveBootPlan(ctx, bootPlan, ceVersion);
        }
    }

    public static void saveBootPlan(Context ctx, State bootPlan, long version) {
        synchronized (LOCK) {
            SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("boot_rules", Context.MODE_PRIVATE);
            sp.edit()
                    .putString("plan", GSON.toJson(bootPlan))
                    .putLong("version", version)
                    .putInt("format", BOOT_FORMAT)
                    .commit();
        }
    }

    public static TicketBook loadTicketBook(Context ctx) {
        synchronized (LOCK) {
            SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("tickets", Context.MODE_PRIVATE);
            String raw = sp.getString("book", null);
            TicketBook book = null;
            if (raw != null && !raw.isEmpty()) {
                try {
                    book = GSON.fromJson(raw, TicketBook.class);
                } catch (Exception ignored) {
                }
            }
            if (book == null) {
                book = new TicketBook();
            }
            book.normalize();
            return book;
        }
    }

    public static void saveTicketBook(Context ctx, TicketBook book) {
        synchronized (LOCK) {
            book.normalize();
            SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("tickets", Context.MODE_PRIVATE);
            sp.edit().putString("book", GSON.toJson(book)).commit();
        }
    }

    public static void recordReceipt(Context ctx, String alarmId, String day, String status, int scheduleVersion) {
        synchronized (LOCK) {
            if (isUserUnlocked(ctx)) {
                State state = loadCredentialState(ctx);
                Alarm a = state.findAlarm(alarmId);
                if (a != null && a.scheduleVersion == scheduleVersion) {
                    a.history.put(day, status);
                    a.rearmedDates.remove(day);
                    if (a.isOnce() && day.equals(a.date)
                            && DateRules.nextOccurrence(a, state, Instant.now(), ZoneId.systemDefault()) == null) {
                        a.enabled = false;
                    }
                    saveState(ctx, state);
                }
            } else {
                // In Direct Boot: update boot_rules plan + enqueue receipt for unlock merge
                State plan = loadBootPlan(ctx);
                Alarm a = plan.findAlarm(alarmId);
                if (a != null && a.scheduleVersion == scheduleVersion) {
                    a.history.put(day, status);
                    a.rearmedDates.remove(day);
                    saveBootPlan(ctx, plan, getBootVersion(ctx));
                }
                TicketBook book = loadTicketBook(ctx);
                book.receipts.add(new Receipt(alarmId, day, status, scheduleVersion));
                saveTicketBook(ctx, book);
            }
        }
    }

    public static Source loadBundledHkSource(Context ctx) {
        try {
            String sc = readAsset(ctx, "hk-sc.ics");
            String tc = readAsset(ctx, "hk-tc.ics");
            TreeSet<Integer> years = new TreeSet<>(Arrays.asList(2025, 2026, 2027));
            return HkOfficial.buildFromIcsPair(sc, tc, years, System.currentTimeMillis());
        } catch (Exception e) {
            Source fallback = new Source();
            fallback.id = Source.HK_ID;
            fallback.kind = Source.KIND_OFFICIAL;
            fallback.title = "香港公众假期";
            fallback.follow = true;
            fallback.readTimedWorkdays = true;
            return fallback;
        }
    }

    private static String readAsset(Context ctx, String name) throws Exception {
        try (InputStream in = ctx.getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) != -1) {
                out.write(buf, 0, r);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
