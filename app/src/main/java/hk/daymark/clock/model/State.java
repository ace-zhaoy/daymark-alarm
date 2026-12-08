package hk.daymark.clock.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class State {
    /** Storage revision of this snapshot, used when computing root display signatures. */
    public transient long storageVersion;
    public List<Alarm> alarms;
    public Map<String, Source> sources;
    public List<Leave> shared;

    public State() {
        this.alarms = new ArrayList<>();
        this.sources = new LinkedHashMap<>();
        this.shared = new ArrayList<>();
    }

    public void normalize() {
        if (alarms == null) alarms = new ArrayList<>();
        for (Alarm a : alarms) {
            if (a != null) a.normalize();
        }
        if (sources == null) sources = new LinkedHashMap<>();
        for (Source s : sources.values()) {
            if (s != null) s.normalize();
        }
        if (shared == null) shared = new ArrayList<>();
    }

    public Alarm findAlarm(String id) {
        if (id == null || alarms == null) return null;
        for (Alarm a : alarms) {
            if (id.equals(a.id)) return a;
        }
        return null;
    }

    public boolean updateSharedLeave(String id, String from, String to, String name) {
        Leave found = findSharedLeave(id);
        if (found == null) return false;
        found.from = from;
        found.to = to;
        found.name = name;
        return true;
    }

    public Leave findSharedLeave(String id) {
        if (id == null || shared == null) return null;
        for (Leave leave : shared) {
            if (leave != null && id.equals(leave.id)) return leave;
        }
        return null;
    }

    /**
     * Returns alarms sorted stably by (hour, minute) ascending; ties keep creation order.
     */
    public List<Alarm> sortedAlarms() {
        List<Alarm> list = new ArrayList<>(alarms != null ? alarms : new ArrayList<>());
        list.sort(Comparator.comparingInt((Alarm a) -> a.hour * 60 + a.minute));
        return list;
    }

    public State copy() {
        normalize();
        State c = new State();
        for (Alarm a : alarms) {
            c.alarms.add(a.copy());
        }
        for (Map.Entry<String, Source> e : sources.entrySet()) {
            c.sources.put(e.getKey(), e.getValue().copy());
        }
        for (Leave l : shared) {
            c.shared.add(l.copy());
        }
        return c;
    }
}
