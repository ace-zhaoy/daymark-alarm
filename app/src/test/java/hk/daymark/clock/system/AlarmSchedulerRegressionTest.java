package hk.daymark.clock.system;

import android.content.Context;
import android.content.ContextWrapper;

import org.junit.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

import static org.junit.Assert.*;

public class AlarmSchedulerRegressionTest {
    private static final String DAY = "2026-12-07";
    private static final long DUE = Instant.parse(DAY + "T07:30:00Z").toEpochMilli();

    private final State state = new State();
    private final TicketBook book = new TicketBook();

    private Alarm addAlarm(int mask) {
        Alarm alarm = new Alarm();
        alarm.mask = mask;
        alarm.date = DAY;
        alarm.hour = 7;
        alarm.minute = 30;
        state.alarms.add(alarm);
        return alarm;
    }

    private void reconcile(long now) {
        plan(state, book, now, false, false);
    }

    private static void plan(State state, TicketBook book, long now, boolean boot, boolean clockChange) {
        // A reboot has a fresh elapsed clock. Wall time is deliberately independent.
        AlarmScheduler.prepareTickets(null, state, book, now, boot ? 100 : 1_000_000,
                ZoneOffset.UTC, boot, clockChange);
    }

    @Test
    public void skippingAFutureRegularDayPreservesCurrentPlaybackAndUndo() {
        Alarm alarm = addAlarm(Alarm.MASK_DAILY);
        reconcile(DUE - 1000);
        Ticket current = regular(alarm);
        book.activate(current, alarm, DUE, 990_000);
        Instant now = Instant.ofEpochMilli(DUE + 1000);
        assertTrue(DateRules.skipNext(alarm, state, book, now, ZoneOffset.UTC));
        reconcile(now.toEpochMilli());
        assertSame(current, book.active.get(current.token));
        assertTrue(DateRules.undoSkip(alarm, book, now, ZoneOffset.UTC));
        reconcile(now.toEpochMilli());
        assertSame(current, book.active.get(current.token));
        alarm.overrides.put(DAY, false);
        reconcile(now.toEpochMilli());
        assertTrue(book.active.isEmpty());
    }

    @Test
    public void ringingTimeoutUsesElapsedTimeAcrossWallClockChanges() {
        Alarm alarm = addAlarm(Alarm.MASK_DAILY);
        reconcile(DUE - 1000);
        Ticket active = regular(alarm);
        book.activate(active, alarm, DUE, 50_000);
        AlarmScheduler.prepareTickets(null, state, book, DUE + 3_600_000L, 55_000,
                ZoneOffset.UTC, false, true);
        assertSame(active, book.active.get(active.token));
        AlarmScheduler.prepareTickets(null, state, book, DUE - 3_600_000L, 50_000 + AlarmScheduler.AUTO_STOP_MS,
                ZoneOffset.UTC, false, true);
        assertTrue(book.active.isEmpty());
    }

    private Ticket regular(Alarm alarm) {
        return book.pending.get(Ticket.regularKey(alarm.id));
    }

    @Test
    public void changingOneOccurrenceReplacesOnlyItsRegularTicketAndSurvivesDirectBoot() {
        Alarm work = addAlarm(Alarm.MASK_WORKDAYS);
        Alarm other = addAlarm(Alarm.MASK_DAILY);
        long before = DUE - 3_600_000;
        reconcile(before);
        Ticket old = regular(work);
        Ticket independent = regular(other);
        independent.registered = true;
        LocalDate date = LocalDate.parse(DAY);
        assertTrue(DateRules.changeNextTime(work,state,date,7,10,Instant.ofEpochMilli(before),ZoneOffset.UTC));
        State boot = DateRules.buildBootPlan(state,Instant.ofEpochMilli(before),ZoneOffset.UTC);
        plan(boot,book,before,true,false);
        Ticket moved = regular(work);
        assertNotEquals(old.token,moved.token);
        assertEquals(DUE - 20 * 60_000,moved.due);
        assertEquals(DateRules.triggerTime(boot.findAlarm(work.id),date,ZoneOffset.UTC).toInstant().toEpochMilli(),moved.due);
        assertSame(independent,regular(other));
        assertTrue(independent.registered);
        book.activate(moved,work,moved.due, 0L);
        reconcile(moved.due + 1);
        assertEquals(DUE + 86_400_000L,regular(work).due);
        assertEquals("fired",work.history.get(DAY));
    }

    @Test
    public void obsoleteDueTimeCannotBeKeptAsLateOrConsumeTheNewOccurrence() {
        Alarm a = addAlarm(Alarm.MASK_DAILY);
        reconcile(DUE - 1000);
        assertTrue(DateRules.changeNextTime(a,state,LocalDate.parse(DAY),8,0,Instant.ofEpochMilli(DUE-1),ZoneOffset.UTC));
        reconcile(DUE + 1);
        assertEquals(DUE + 30 * 60_000,regular(a).due);
        assertTrue(a.history.isEmpty());
    }

    @Test
    public void registrationPersistsOnlyChangesIncludingRebootedMonotonicDeadline() {
        Ticket ticket = new Ticket();
        ticket.due = DUE;
        ticket.dueElapsed = 9_000;
        assertFalse(ticket.recordRegistration(false, DUE - 500, 100));
        assertEquals(9_000, ticket.dueElapsed);
        assertTrue(ticket.recordRegistration(true, DUE - 500, 100));
        assertTrue(ticket.registered);
        assertEquals(600, ticket.dueElapsed);
        assertFalse(ticket.recordRegistration(true, DUE - 400, 200));
        assertTrue(ticket.recordRegistration(true, DUE - 400, 10));
        assertEquals(410, ticket.dueElapsed);
        assertTrue(ticket.recordRegistration(false, DUE - 300, 110));
        assertFalse(ticket.registered);
        assertFalse(ticket.recordRegistration(false, DUE - 200, 210));
    }

    @Test
    public void failedRegistrationIsRetriedWithoutReportingASecondStateChange() {
        int[] attempts = {0};
        Context noAlarmManager = new ContextWrapper(null) {
            @Override public Object getSystemService(String name) {
                if (Context.ALARM_SERVICE.equals(name)) attempts[0]++;
                return null;
            }
        };
        Ticket ticket = new Ticket();
        ticket.registered = true;
        ticket.dueElapsed = 9_000;
        assertTrue(AlarmScheduler.refreshRegistration(noAlarmManager, ticket, DUE, 100));
        assertFalse(AlarmScheduler.refreshRegistration(noAlarmManager, ticket, DUE + 60_000, 60_100));
        assertEquals(2, attempts[0]);
        assertFalse(ticket.registered);
        assertEquals(9_000, ticket.dueElapsed);
    }

    @Test
    public void oneTimeDeliverySurvivesReceiptMergeAndFinishesAfterLastSnooze() {
        Alarm once = addAlarm(Alarm.MASK_ONCE);
        Alarm other = addAlarm(Alarm.MASK_DAILY);
        other.hour++;
        reconcile(DUE - 1000);
        Ticket otherTicket = regular(other);
        otherTicket.registered = true;
        Ticket firing = regular(once);
        State unlocked = state.copy();
        book.activate(firing, once, DUE, 0L);
        assertTrue(book.applyReceipts(unlocked));
        book.receipts.clear();
        Alarm live = unlocked.findAlarm(once.id);
        plan(unlocked, book, DUE + 1, false, false);
        assertTrue(live.enabled);
        assertEquals("fired", live.history.get(DAY));
        assertSame(firing, book.active.get(firing.token));
        assertNull(regular(live));
        assertSame(otherTicket, regular(other));
        assertTrue(otherTicket.registered);

        Ticket nap = firing.copy();
        nap.nap = true;
        nap.key = Ticket.napKey(live.id, DAY);
        nap.due = DUE + 300_000;
        nap.token = Ticket.napToken(nap.key, nap.due, live.scheduleVersion);
        book.active.remove(firing.token);
        book.pending.put(nap.key, nap);
        plan(unlocked, book, DUE + 1000, false, false);
        assertTrue(live.enabled);
        assertSame(nap, book.pending.get(nap.key));

        Instant beforeNap = Instant.ofEpochMilli(nap.due - 1000);
        assertTrue(DateRules.skipNext(live, unlocked, book, beforeNap, ZoneOffset.UTC));
        plan(unlocked, book, beforeNap.toEpochMilli(), false, false);
        assertTrue(live.enabled);
        assertTrue(DateRules.undoSkip(live, book, beforeNap, ZoneOffset.UTC));
        book.activate(nap, live, nap.due, 0L);
        assertTrue(book.receipts.isEmpty());
        plan(unlocked, book, nap.due + 1, false, false);
        assertSame(nap, book.active.get(nap.token));
        book.active.remove(nap.token);
        plan(unlocked, book, nap.due + 2, false, false);
        assertFalse(live.enabled);
        assertTrue(book.active.isEmpty());
        assertTrue(regular(other).registered);
    }

    @Test
    public void timeoutCompletesOnceButKeepsFutureExplicitOccurrence() {
        Alarm once = addAlarm(Alarm.MASK_ONCE);
        Alarm extra = addAlarm(Alarm.MASK_ONCE);
        extra.overrides.put("2026-12-09", true);
        reconcile(DUE - 1000);
        book.activate(regular(once), once, DUE, 0L);
        book.activate(regular(extra), extra, DUE, 0L);
        reconcile(DUE + AlarmScheduler.AUTO_STOP_MS);
        assertFalse(once.enabled);
        assertTrue(book.active.isEmpty());
        assertTrue(extra.enabled);
        assertEquals("2026-12-09", regular(extra).date);
    }

    @Test
    public void bootRetainsIndependentLateTicketsUntilTheExclusiveDeadline() {
        Alarm once = addAlarm(Alarm.MASK_ONCE);
        Alarm daily = addAlarm(Alarm.MASK_DAILY);
        reconcile(DUE - 1000);
        Ticket first = regular(once);
        Ticket second = regular(daily);
        first.registered = second.registered = true;
        book.active.put("prior-boot", new Ticket());
        plan(state, book, DUE + AlarmScheduler.LATE_WINDOW_MS - 1, true, false);
        assertTrue(book.active.isEmpty());
        assertSame(first, regular(once));
        assertSame(second, regular(daily));
        assertTrue(once.enabled);
        assertTrue(book.receipts.isEmpty());

        State credentialState = state.copy();
        plan(state, book, DUE + AlarmScheduler.LATE_WINDOW_MS, true, false);
        assertFalse(once.enabled);
        assertNull(regular(once));
        assertEquals(LocalDate.parse(DAY).plusDays(1).toString(), regular(daily).date);
        // The same serialized ticket book carries both the new schedule and both missed receipts.
        TicketBook restored = Store.gson().fromJson(Store.gson().toJson(book), TicketBook.class);
        assertEquals(2, restored.receipts.size());
        assertTrue(restored.applyReceipts(credentialState));
        assertEquals("missed", credentialState.findAlarm(daily.id).history.get(DAY));
        assertEquals("missed", credentialState.findAlarm(once.id).history.get(DAY));
        plan(credentialState, restored, DUE + AlarmScheduler.LATE_WINDOW_MS + 1, false, false);
        assertFalse(credentialState.findAlarm(once.id).enabled);
        assertEquals(2, restored.receipts.size());
    }

    @Test
    public void forwardClockJumpAndManualDisableStillInvalidateTickets() {
        Alarm daily = addAlarm(Alarm.MASK_DAILY);
        Alarm manual = addAlarm(Alarm.MASK_ONCE);
        reconcile(DUE - 60_000);
        book.activate(regular(manual), manual, DUE, 0L);
        manual.enabled = false;
        plan(state, book, DUE + 1000, false, true);
        assertEquals("missed", daily.history.get(DAY));
        assertNotEquals(DAY, regular(daily).date);
        assertTrue(book.active.isEmpty());
        assertNull(regular(manual));
    }

    @Test
    public void unlockIgnoresReceiptsForAnEditedOrDeletedAlarm() {
        Alarm edited = addAlarm(Alarm.MASK_DAILY);
        Alarm deleted = addAlarm(Alarm.MASK_DAILY);
        State unlocked = state.copy();
        book.recordOutcome(edited, DAY, "missed");
        book.recordOutcome(deleted, DAY, "fired");
        unlocked.findAlarm(edited.id).scheduleVersion++;
        unlocked.alarms.remove(unlocked.findAlarm(deleted.id));
        assertFalse(book.applyReceipts(unlocked));
        assertTrue(unlocked.findAlarm(edited.id).history.isEmpty());
    }
}
