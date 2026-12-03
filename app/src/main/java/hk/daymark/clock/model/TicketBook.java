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

    public void normalize() {
        if (pending == null) pending = new LinkedHashMap<>();
        if (active == null) active = new LinkedHashMap<>();
        if (skippedNaps == null) skippedNaps = new LinkedHashMap<>();
        if (receipts == null) receipts = new ArrayList<>();
    }
}
