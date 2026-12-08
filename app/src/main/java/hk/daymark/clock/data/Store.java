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
import java.util.function.Predicate;

import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.logic.HkOfficial;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.TicketBook;

public final class Store {
    public static final int BOOT_FORMAT = 2;

    private static final Gson GSON = new GsonBuilder().create();
    // Ticket transitions hold this same monitor across their read, mutation and commit.
    private static final Object LOCK = Store.class;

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
            changed |= book.applyReceipts(state);
            if (changed) {
                if (!saveCredentialState(ctx, state)) return state;
            } else {
                ensureBootPlanUpToDate(ctx, state, sp.getLong("version", 0L));
            }
            acknowledgeReceipts(ctx, book);
            state.storageVersion = sp.getLong("version", 0L);
            return state;
        }
    }

    /** Apply a short edit to the latest credential state under the same lock as alarm delivery. */
    public static boolean editState(Context ctx, Predicate<State> edit) {
        synchronized (LOCK) {
            if (!isUserUnlocked(ctx)) return false;
            State current = loadCredentialState(ctx);
            if (!edit.test(current)) return false;
            current.normalize();
            return saveCredentialState(ctx, current);
        }
    }

    private static boolean saveCredentialState(Context ctx, State state) {
        SharedPreferences sp = ctx.getSharedPreferences("calendar", Context.MODE_PRIVATE);
        long nextVer = sp.getLong("version", 0L) + 1L;
        if (!sp.edit().putString("state", GSON.toJson(state)).putLong("version", nextVer).commit()) {
            return false;
        }
        saveBootPlan(ctx, DateRules.buildBootPlan(state, Instant.now(), ZoneId.systemDefault()), nextVer);
        return true;
    }

    private static void acknowledgeReceipts(Context ctx, TicketBook book) {
        if (!book.receipts.isEmpty()) {
            book.receipts.clear();
            saveTicketBook(ctx, book);
        }
    }

    /** The caller has already committed the ticket transitions and their receipts together. */
    public static void saveReconciledState(Context ctx, State state, TicketBook book, boolean unlocked) {
        synchronized (LOCK) {
            if (unlocked) {
                if (saveCredentialState(ctx, state)) acknowledgeReceipts(ctx, book);
            } else {
                saveBootPlan(ctx, state, getBootVersion(ctx));
            }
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
            loadTicketBook(ctx).applyReceipts(plan);
            plan.storageVersion = sp.getLong("version", 0L);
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

    public static boolean saveTicketBook(Context ctx, TicketBook book) {
        synchronized (LOCK) {
            book.normalize();
            SharedPreferences sp = Prefs.deContext(ctx).getSharedPreferences("tickets", Context.MODE_PRIVATE);
            return sp.edit().putString("book", GSON.toJson(book)).commit();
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
