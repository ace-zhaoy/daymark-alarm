package hk.daymark.clock.model;

import java.time.LocalDate;
import java.util.UUID;

public class Leave {
    public String id;
    public String from;
    public String to;
    public String name;

    public Leave() {
        this.id = UUID.randomUUID().toString();
        this.from = "";
        this.to = "";
        this.name = "";
    }

    public Leave(String id, String from, String to, String name) {
        this.id = id != null && !id.isEmpty() ? id : UUID.randomUUID().toString();
        this.from = from != null ? from : "";
        this.to = to != null ? to : "";
        this.name = name != null ? name : "";
    }

    public boolean contains(LocalDate date) {
        if (date == null || from == null || to == null || from.isEmpty() || to.isEmpty()) {
            return false;
        }
        String key = date.toString();
        return key.compareTo(from) >= 0 && key.compareTo(to) <= 0;
    }

    public Leave copy() {
        return new Leave(id, from, to, name);
    }
}
