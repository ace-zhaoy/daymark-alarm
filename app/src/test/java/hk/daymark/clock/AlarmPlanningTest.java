package hk.daymark.clock;

import org.junit.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;

import hk.daymark.clock.data.Store;
import hk.daymark.clock.logic.DateRules;
import hk.daymark.clock.logic.DaySummary;
import hk.daymark.clock.logic.LeaveImpact;
import hk.daymark.clock.model.Alarm;
import hk.daymark.clock.model.Leave;
import hk.daymark.clock.model.Source;
import hk.daymark.clock.model.State;
import hk.daymark.clock.model.Ticket;
import hk.daymark.clock.model.TicketBook;

import static org.junit.Assert.*;

public class AlarmPlanningTest {
    private static final LocalDate MON = LocalDate.parse("2026-12-07");
    private static final LocalDate TUE = MON.plusDays(1);
    private static final ZoneId ZONE = ZoneOffset.UTC;
    private static final Instant BEFORE = Instant.parse("2026-12-06T21:10:00Z");
    private final State state = new State();
    private final TicketBook tickets = new TicketBook();

    private Alarm alarm(String id, int mask) {
        Alarm a = new Alarm();
        a.id = id;
        a.mask = mask;
        state.alarms.add(a);
        return a;
    }

    @Test
    public void editorKeepsLiveHistoryAndSourcesWhileSavingItsOwnChoices() {
        Alarm original = alarm("work", Alarm.MASK_DAILY);
        Source before = new Source(), imported = new Source();
        state.sources.put(before.id, before);
        state.sources.put(imported.id, imported);
        original.sources.add(before.id);
        original.history.put("2026-12-01", "fired");
        Alarm draft = original.copy();
        draft.label = "Morning";
        draft.sources.remove(before.id);
        Alarm live = original.copy();
        live.sources.add(imported.id);
        live.history.put("2026-12-07", "fired");
        live.occurrenceTimes.put("2026-12-09", 525);
        live.scheduleVersion = 7;
        Alarm saved = DateRules.prepareEditorSave(original, draft, live, state, BEFORE, ZONE);
        assertEquals("Morning", saved.label);
        assertTrue(saved.sources.contains(imported.id));
        assertFalse(saved.sources.contains(before.id));
        assertEquals(live.history, saved.history);
        assertEquals(live.occurrenceTimes, saved.occurrenceTimes);
        assertEquals(8, saved.scheduleVersion);
    }

    private Leave leave() {
        return new Leave("trip", MON.toString(), MON.plusDays(2).toString(), "年假");
    }

    private LeaveImpact impact(Leave draft) {
        return LeaveImpact.calculate(state, tickets, draft, null, true, BEFORE, ZONE);
    }

    @Test public void fiveDaysCountAllEnabledAlarmsAndOnlyActualSkips() {
        Alarm mon = alarm("Monday", 1);
        alarm("Tuesday", 2);
        Alarm other = alarm("alsoTuesday", 2);
        other.overrides.put(TUE.toString(), false);
        mon.leaves.add(leave()); // A Monday-only alarm taking leave on Tuesday is not a skipped Tuesday.
        alarm("off", 2).enabled = false;
        for (int i = 0; i < 120; i++) alarm("extra"+i, 2);
        DaySummary summary = DaySummary.forDate(state, tickets, TUE, BEFORE, ZONE);
        assertEquals(121, summary.ringing);
        assertEquals(1, summary.skipped);
        assertEquals(0, summary.ended);
        assertEquals(1, DaySummary.forDate(state, tickets, MON, BEFORE, ZONE).skipped);
        assertEquals(0, DaySummary.forDate(state, tickets, MON.minusDays(1), BEFORE, ZONE).ringing);
    }

    @Test public void todayUsesEffectiveTimeAndCountsAnOvernightNapOnce() {
        Alarm a = alarm("commute", Alarm.MASK_DAILY);
        a.occurrenceTimes.put(MON.toString(), 400);
        Instant after = Instant.parse("2026-12-07T07:00:00Z");
        DaySummary elapsed = DaySummary.forDate(state, tickets, MON, after, ZONE);
        assertEquals(0, elapsed.ringing);
        assertEquals(1, elapsed.ended);
        Ticket nap = new Ticket();
        nap.alarm = a.id;
        nap.date = MON.toString();
        nap.due = Instant.parse("2026-12-08T00:03:00Z").toEpochMilli();
        nap.nap = true;
        tickets.pending.put("nap", nap);
        DaySummary tomorrow = DaySummary.forDate(state, tickets, TUE, after, ZONE);
        assertEquals(1, tomorrow.ringing);
        assertTrue(tomorrow.naps.containsKey(a.id));
        assertTrue(DaySummary.forDate(state, tickets, MON, after, ZONE).naps.isEmpty());
    }

    @Test public void onlyTheNextEffectiveDateCanBeChangedAndRestored() {
        Alarm a = alarm("work", Alarm.MASK_WORKDAYS);
        a.overrides.put(MON.toString(), false);
        assertFalse(DateRules.changeNextTime(a,state,MON,6,40,BEFORE,ZONE));
        assertTrue(DateRules.changeNextTime(a,state,TUE,6,40,BEFORE,ZONE));
        assertEquals(Instant.parse("2026-12-08T06:40:00Z"),DateRules.nextOccurrence(a,state,BEFORE,ZONE).trigger.toInstant());
        assertEquals(Instant.parse("2026-12-09T07:30:00Z"),DateRules.nextAfterDay(a,state,TUE,ZONE).trigger.toInstant());
        assertEquals(7,a.hour);
        assertTrue(DateRules.changeNextTime(a,state,TUE,7,30,BEFORE,ZONE));
        assertTrue(a.occurrenceTimes.isEmpty());
        assertFalse(DateRules.changeNextTime(a,state,TUE,6,40,Instant.parse("2026-12-08T07:00:00Z"),ZONE));
    }

    @Test public void delayedOccurrenceDoesNotExpireAtTheNormalTimeAndExtraDayCanBeUndone() {
        Alarm a = alarm("onlyWednesday", 4);
        a.overrides.put(MON.toString(), true);
        assertTrue(DateRules.changeNextTime(a,state,MON,10,0,BEFORE,ZONE));
        Instant afterOriginal = Instant.parse("2026-12-07T09:00:00Z");
        assertEquals(MON,DateRules.nextOccurrence(a,state,afterOriginal,ZONE).date);
        assertTrue(DateRules.skipNext(a,state,tickets,afterOriginal,ZONE));
        assertEquals(1,DaySummary.forDate(state,tickets,MON,afterOriginal,ZONE).skipped);
        assertTrue(DateRules.canUndoSkip(a,tickets,afterOriginal,ZONE));
        assertTrue(DateRules.undoSkip(a,tickets,afterOriginal,ZONE));
        assertEquals(10,DateRules.nextOccurrence(a,state,afterOriginal,ZONE).trigger.getHour());
    }

    @Test public void homeRefreshesOnceWhenTheOriginalTimeCanNoLongerBeRestored() {
        Alarm a = alarm("delayed", Alarm.MASK_DAILY);
        assertTrue(DateRules.changeNextTime(a,state,MON,10,0,BEFORE,ZONE));
        Instant before = Instant.parse("2026-12-07T07:29:00Z");
        String stillUndoable = DateRules.rootDisplaySignature(0,state,tickets,2,true,before,ZONE);
        String past = DateRules.rootDisplaySignature(0,state,tickets,2,true,before.plusSeconds(60),ZONE);
        assertNotEquals(stillUndoable,past);
        assertEquals(past,DateRules.rootDisplaySignature(0,state,tickets,2,true,before.plusSeconds(120),ZONE));
    }

    @Test public void leaveScopeCanIncludeOrExcludeFollowersForOneRangeAcrossBootAndSerialization() {
        Alarm commute = alarm("commute", Alarm.MASK_WORKDAYS);
        Alarm school = alarm("school", 2|8);
        school.sources.add(Source.SHARED_ID);
        Leave holiday = leave();
        holiday.alarmChoices = new LinkedHashMap<>();
        holiday.alarmChoices.put(commute.id,true);
        holiday.alarmChoices.put(school.id,false);
        state.shared.add(holiday);
        state.shared.add(new Leave("other","2026-12-15","2026-12-15","旧休假"));
        State restored = Store.gson().fromJson(Store.gson().toJson(state),State.class);
        State boot = DateRules.buildBootPlan(restored,BEFORE,ZONE);
        for(State s:new State[]{restored,boot}) {
            assertFalse(DateRules.evaluateDay(s.findAlarm(commute.id),s,TUE).ringsByRule);
            assertTrue(DateRules.evaluateDay(s.findAlarm(school.id),s,TUE).ringsByRule);
            assertTrue(DateRules.evaluateDay(s.findAlarm(commute.id),s,TUE.plusWeeks(1)).ringsByRule);
            assertFalse(DateRules.evaluateDay(s.findAlarm(school.id),s,TUE.plusWeeks(1)).ringsByRule);
        }
        assertEquals("",boot.shared.get(0).name);
        assertFalse(commute.usesShared());
        assertTrue(school.usesShared());
    }

    @Test public void oldDataAndRegistrationOnlyLeavePreserveTheirOriginalDefaults() {
        Alarm a = Store.gson().fromJson("{\"id\":\"old\"}",Alarm.class);
        a.normalize();
        state.alarms.add(a);
        Leave draft = Store.gson().fromJson("{\"id\":\"trip\",\"from\":\"2026-12-07\",\"to\":\"2026-12-09\"}",Leave.class);
        assertTrue(a.occurrenceTimes.isEmpty());
        assertEquals(0,impact(draft).total);
        a.sources.add(Source.SHARED_ID);
        assertEquals(3,impact(draft).total);
        state.shared.add(draft);
        assertFalse(DateRules.evaluateDay(a,state,MON).ringsByRule);
    }

    @Test public void leaveImpactMatchesLiveRulesDuringEditsOverlapsAndForceRing() {
        Alarm work = alarm("work",Alarm.MASK_WORKDAYS);
        Alarm school = alarm("school",2|8);
        work.sources.add(Source.SHARED_ID);
        Leave draft = leave();
        state.shared.add(draft.copy()); // Editing the same record must not mask its own impact.
        LeaveImpact original = impact(draft);
        assertEquals(3,original.total);
        LeaveImpact.Row workRow = original.rows.stream().filter(r->r.alarm.id.equals(work.id)).findFirst().get();
        assertEquals(MON.plusDays(3),workRow.recovery.date);
        assertEquals(1,original.rows.stream().filter(r->r.alarm.id.equals(school.id)).findFirst().get().ringing);
        work.leaves.add(new Leave("private",MON.toString(),MON.toString(),"other"));
        work.overrides.put(TUE.toString(),true);
        assertEquals(1,impact(draft).total);
        work.history.put(MON.plusDays(2).toString(),"fired");
        assertEquals(0,impact(draft).total);
    }

    @Test public void aPendingSnoozeIsIncludedWhenItsOriginalDayWillBeExcluded() {
        Alarm once = alarm("one",Alarm.MASK_ONCE);
        once.date = MON.toString();
        once.history.put(once.date,"fired");
        once.sources.add(Source.SHARED_ID);
        Ticket nap = new Ticket();
        nap.alarm=once.id; nap.date=once.date; nap.nap=true;
        nap.due=Instant.parse("2026-12-08T00:03:00Z").toEpochMilli();
        tickets.pending.put("nap",nap);
        Leave single = new Leave("single",once.date,once.date,"");
        assertEquals(1,LeaveImpact.calculate(state,tickets,single,null,true,Instant.parse("2026-12-07T23:59:00Z"),ZONE).total);
    }

    @Test public void reusePreservesSettingsRearmsTodayAndSchedulesExactlyOneFutureDate() {
        Alarm old = alarm("train",Alarm.MASK_ONCE);
        old.date = MON.toString(); old.enabled = false; old.volume = 41; old.tone = "content://tone";
        old.history.put(old.date,"fired");
        old.overrides.put(TUE.plusDays(3).toString(),true);
        Instant now = Instant.parse("2026-12-07T09:00:00Z");
        assertNull(DateRules.reuseOnce(old,state,MON,8,30,false,now,ZONE));
        Alarm again = DateRules.reuseOnce(old,state,MON,10,0,false,now,ZONE);
        assertNotNull(again);
        assertEquals(old.id,again.id);
        assertEquals(41,again.volume);
        assertEquals(old.tone,again.tone);
        assertEquals("fired",again.history.get(old.date));
        assertFalse(DateRules.isConsumed(again,old.date));
        assertEquals(MON,DateRules.nextOccurrence(again,state,now,ZONE).date);
        assertNull(DateRules.nextAfterDay(again,state,MON,ZONE));
        assertFalse(old.enabled);
        assertNull(DateRules.reuseOnce(again,state,TUE,8,0,false,now,ZONE));
    }

    @Test public void reuseRequiresExplicitConfirmationToRingOnLeave() {
        Alarm old = alarm("train",Alarm.MASK_ONCE);
        old.date = MON.minusDays(2).toString(); old.enabled = false;
        old.leaves.add(leave());
        assertNull(DateRules.reuseOnce(old,state,TUE,8,0,false,BEFORE,ZONE));
        Alarm again = DateRules.reuseOnce(old,state,TUE,8,0,true,BEFORE,ZONE);
        assertEquals(TUE,DateRules.nextOccurrence(again,state,BEFORE,ZONE).date);
        assertEquals(1,again.overrides.size());
    }
}
