package hk.daymark.clock;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import hk.daymark.clock.data.Store;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;
import hk.daymark.clock.system.AlarmScheduler;

import static org.junit.Assert.*;

public class StoreEditTest {
    private final Map<String, Map<String, Object>> files = new HashMap<>();
    private int alarmManagerRequests;
    private final Context ctx = new ContextWrapper(null) {
        @Override public Context createDeviceProtectedStorageContext() { return this; }

        @Override public Object getSystemService(String name) {
            if (Context.ALARM_SERVICE.equals(name)) alarmManagerRequests++;
            return null;
        }

        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            Map<String, Object> entries = files.computeIfAbsent(name, k -> new HashMap<>());
            return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                        if ("edit".equals(method.getName())) return editor(entries);
                        return entries.getOrDefault(args[0], args[1]);
                    });
        }
    };

    private SharedPreferences.Editor editor(Map<String, Object> entries) {
        Map<String, Object> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> {
                    if ("commit".equals(method.getName())) {
                        entries.putAll(pending);
                        return true;
                    }
                    pending.put((String) args[0], args[1]);
                    return proxy;
                });
    }

    @Test
    public void savingAnOpenFormPreservesTheLatestSourceAndDeliveryHistory() {
        Alarm alarm = new Alarm();
        assertTrue(Store.editState(ctx, state -> state.alarms.add(alarm)));
        State displayed = Store.loadState(ctx);
        assertTrue(Store.editState(ctx, state -> {
            state.sources.get(Source.HK_ID).updated = 100L;
            state.findAlarm(alarm.id).history.put("2026-12-08", "fired");
            return true;
        }));
        assertTrue(Store.editState(ctx, state -> {
            state.findAlarm(displayed.alarms.get(0).id).label = "Morning";
            return true;
        }));
        State saved = Store.loadState(ctx);
        assertEquals("Morning", saved.findAlarm(alarm.id).label);
        assertEquals("fired", saved.findAlarm(alarm.id).history.get("2026-12-08"));
        assertEquals(100L, saved.sources.get(Source.HK_ID).updated);
        assertTrue(saved.storageVersion > displayed.storageVersion);
        assertEquals(saved.storageVersion, Store.loadBootPlan(ctx).storageVersion);
    }

    @Test
    public void skippingAPendingNapCancelsItsSystemRegistrationAndUndoRearmsIt() {
        State state = new State();
        Alarm alarm = new Alarm();
        alarm.mask = Alarm.MASK_ONCE;
        alarm.date = LocalDate.now().toString();
        alarm.history.put(alarm.date, "fired");
        state.alarms.add(alarm);
        Ticket nap = new Ticket();
        nap.nap = true;
        nap.registered = true;
        nap.due = System.currentTimeMillis() + 300_000;
        nap.alarm = alarm.id;
        nap.date = alarm.date;
        nap.key = Ticket.napKey(nap.alarm, nap.date);
        TicketBook book = new TicketBook();
        book.pending.put(nap.key, nap);
        Store.saveTicketBook(ctx, book);

        assertTrue(AlarmScheduler.changeSkip(ctx, state, alarm.id, false));
        assertEquals(1, alarmManagerRequests);
        assertFalse(Store.loadTicketBook(ctx).pending.containsKey(nap.key));
        assertTrue(Store.loadTicketBook(ctx).skippedNaps.containsKey(alarm.id));
        assertTrue(AlarmScheduler.changeSkip(ctx, state, alarm.id, true));
        assertFalse(Store.loadTicketBook(ctx).pending.get(nap.key).registered);
    }
}
