package hk.daymark.clock.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class TicketBook {
    public Map<String, Ticket> pending;
    public Map<String, Ticket> active;
    public Map<String, Ticket> skippedNaps;
    public List<Receipt> receipts;

    public TicketBook() {
        this.pending = new LinkedHashMap<>();
        this.active = new LinkedHashMap<>();
        this.skippedNaps = new LinkedHashMap<>();
        this.receipts = new ArrayList<>();
    }

    public void activate(Ticket ticket, Alarm alarm, long nowWall, long nowElapsed) {
        pending.remove(ticket.key);
        ticket.started = nowWall;
        ticket.startedElapsed = nowElapsed;
        ticket.label = alarm.label;
        ticket.tone = alarm.tone;
        ticket.volume = alarm.volume;
        ticket.delay = alarm.snooze;
        ticket.vibrating = alarm.vibrate;
        active.put(ticket.token, ticket);
        if (!ticket.nap) recordOutcome(alarm, ticket.date, "fired");
    }

    public void recordOutcome(Alarm alarm, String day, String status) {
        alarm.history.put(day, status);
        alarm.rearmedDates.remove(day);
        receipts.add(new Receipt(alarm.id, day, status, alarm.scheduleVersion));
    }

    /** Apply the journal to either storage area. Only the credential store acknowledges it. */
    public boolean applyReceipts(State state) {
        boolean changed = false;
        for (Receipt receipt : receipts) {
            Alarm alarm = state.findAlarm(receipt.id);
            if (alarm != null && alarm.scheduleVersion == receipt.scheduleVersion) {
                alarm.history.put(receipt.day, receipt.status);
                alarm.rearmedDates.remove(receipt.day);
                changed = true;
            }
        }
        return changed;
    }

    public void normalize() {
        if (pending == null) pending = new LinkedHashMap<>();
        if (active == null) active = new LinkedHashMap<>();
        if (skippedNaps == null) skippedNaps = new LinkedHashMap<>();
        if (receipts == null) receipts = new ArrayList<>();
    }
}
