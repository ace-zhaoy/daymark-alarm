package hk.daymark.clock.model;

public class Ticket {
    public String alarm;
    public String date;
    public String label;
    public String tone;
    public String key;
    public String token;
    public long due;
    public long started;
    public long startedElapsed;
    public int volume;
    public int delay;
    public boolean vibrating;
    public boolean nap;
    public int scheduleVersion;
    public boolean registered;
    public long dueElapsed;

    public Ticket() {
        this.alarm = "";
        this.date = "";
        this.label = "";
        this.tone = "";
        this.key = "";
        this.token = "";
        this.registered = false;
        this.dueElapsed = 0L;
    }

    public static String regularKey(String alarmId) {
        return alarmId + "/regular";
    }

    public static String napKey(String alarmId, String date) {
        return alarmId + "/nap/" + date;
    }

    public static String regularToken(String key, String date, long due, int scheduleVersion) {
        String base = key + "/" + date + "/" + due;
        return scheduleVersion != 0 ? base + "/" + scheduleVersion : base;
    }

    public static String napToken(String key, long due, int scheduleVersion) {
        return key + "/" + due + "/" + scheduleVersion;
    }

    /** Returns whether the persisted registration flag or monotonic deadline changed. */
    public boolean recordRegistration(boolean success, long nowWall, long nowElapsed) {
        long deadline = success ? nowElapsed + Math.max(0L, due - nowWall) : dueElapsed;
        if (registered == success && dueElapsed == deadline) return false;
        registered = success;
        dueElapsed = deadline;
        return true;
    }

    public long ringingAge(long nowWall, long nowElapsed) {
        // Older tickets only have a wall-clock start. A reboot clears all active tickets.
        return Math.max(0L, startedElapsed > 0 ? nowElapsed - startedElapsed : nowWall - started);
    }

    public Ticket copy() {
        Ticket c = new Ticket();
        c.alarm = alarm;
        c.date = date;
        c.label = label;
        c.tone = tone;
        c.key = key;
        c.token = token;
        c.due = due;
        c.started = started;
        c.startedElapsed = startedElapsed;
        c.volume = volume;
        c.delay = delay;
        c.vibrating = vibrating;
        c.nap = nap;
        c.scheduleVersion = scheduleVersion;
        c.registered = registered;
        c.dueElapsed = dueElapsed;
        return c;
    }
}
