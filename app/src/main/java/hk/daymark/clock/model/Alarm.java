package hk.daymark.clock.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

public class Alarm {
    public static final int MASK_ONCE = 0;
    public static final int MASK_WORKDAYS = 31;
    public static final int MASK_DAILY = 127;

    public String id;
    public String label;
    public int hour;
    public int minute;
    public int mask;
    public String date;
    public boolean enabled;
    public int volume;
    public boolean vibrate;
    public int snooze;
    public String tone;
    public Set<String> sources;
    public List<Leave> leaves;
    public Map<String, Boolean> overrides;
    /** Local minute of day for a single occurrence of a repeating alarm. */
    public Map<String, Integer> occurrenceTimes;
    public Map<String, String> history;
    public int scheduleVersion;
    public Set<String> rearmedDates;
    public String undoDate;
    public Boolean undoChoice;

    public Alarm() {
        this.id = UUID.randomUUID().toString();
        this.label = "";
        this.hour = 7;
        this.minute = 30;
        this.mask = MASK_WORKDAYS;
        this.date = "";
        this.enabled = true;
        this.volume = 80; // Legacy default per spec; new alarm form explicitly sets 75
        this.vibrate = true;
        this.snooze = 5;
        this.tone = "";
        this.sources = new LinkedHashSet<>();
        this.leaves = new ArrayList<>();
        this.overrides = new TreeMap<>();
        this.occurrenceTimes = new TreeMap<>();
        this.history = new TreeMap<>();
        this.scheduleVersion = 0;
        this.rearmedDates = new LinkedHashSet<>();
        this.undoDate = null;
        this.undoChoice = null;
    }

    public void normalize() {
        if (id == null || id.isEmpty()) id = UUID.randomUUID().toString();
        if (label == null) label = "";
        if (date == null) date = "";
        if (tone == null) tone = "";
        if (sources == null) sources = new LinkedHashSet<>();
        if (leaves == null) leaves = new ArrayList<>();
        if (overrides == null) overrides = new TreeMap<>();
        else if (!(overrides instanceof TreeMap)) overrides = new TreeMap<>(overrides);
        if (occurrenceTimes == null) occurrenceTimes = new TreeMap<>();
        if (history == null) history = new TreeMap<>();
        else if (!(history instanceof TreeMap)) history = new TreeMap<>(history);
        if (rearmedDates == null) rearmedDates = new LinkedHashSet<>();
        if (volume < 0) volume = 0;
        if (volume > 100) volume = 100;
        if (snooze != 5 && snooze != 10 && snooze != 15) snooze = 5;
    }

    public boolean isOnce() {
        return mask == MASK_ONCE;
    }

    public boolean usesHongKong() {
        return sources != null && sources.contains(Source.HK_ID);
    }

    public boolean usesShared() {
        return sources != null && sources.contains(Source.SHARED_ID);
    }

    public Alarm copy() {
        normalize();
        Alarm c = new Alarm();
        c.id = id;
        c.label = label;
        c.hour = hour;
        c.minute = minute;
        c.mask = mask;
        c.date = date;
        c.enabled = enabled;
        c.volume = volume;
        c.vibrate = vibrate;
        c.snooze = snooze;
        c.tone = tone;
        c.sources = new LinkedHashSet<>(sources);
        c.leaves = new ArrayList<>();
        for (Leave l : leaves) {
            c.leaves.add(l.copy());
        }
        c.overrides = new TreeMap<>(overrides);
        c.occurrenceTimes = new TreeMap<>(occurrenceTimes);
        c.history = new TreeMap<>(history);
        c.scheduleVersion = scheduleVersion;
        c.rearmedDates = new LinkedHashSet<>(rearmedDates);
        c.undoDate = undoDate;
        c.undoChoice = undoChoice;
        return c;
    }
}
