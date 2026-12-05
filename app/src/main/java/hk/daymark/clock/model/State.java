package hk.daymark.clock.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class State {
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
        if (id == null || shared == null) return false;
        for (Leave leave : shared) {
            if (leave != null && id.equals(leave.id)) {
                leave.from = from;
                leave.to = to;
                leave.name = name;
                return true;
            }
        }
        return false;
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
