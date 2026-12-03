package hk.daymark.clock.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

public class Source {
    public static final String HK_ID = "hong-kong";
    public static final String SHARED_ID = "my-leave";

    public static final String KIND_OFFICIAL = "official";
    public static final String KIND_URL = "url";
    public static final String KIND_PHONE = "phone";
    public static final String KIND_FILE = "file";

    public String id;
    public String kind;
    public String title;
    public String location;
    public String identity;
    public String from;
    public String to;
    public Map<String, List<String>> days;
    public Map<String, String> traditional;
    public Set<Integer> years;
    public long updated;
    public String error;
    public boolean follow;
    public boolean readTimedWorkdays;

    public Source() {
        this.id = UUID.randomUUID().toString();
        this.kind = KIND_FILE;
        this.title = "";
        this.location = "";
        this.identity = "";
        this.from = "";
        this.to = "";
        this.days = new TreeMap<>();
        this.traditional = new LinkedHashMap<>();
        this.years = new TreeSet<>();
        this.updated = 0L;
        this.error = "";
        this.follow = false;
        this.readTimedWorkdays = false;
    }

    public void normalize() {
        if (id == null || id.isEmpty()) id = UUID.randomUUID().toString();
        if (kind == null) kind = KIND_FILE;
        if (title == null) title = "";
        if (location == null) location = "";
        if (identity == null) identity = "";
        if (from == null) from = "";
        if (to == null) to = "";
        if (days == null) days = new TreeMap<>();
        else if (!(days instanceof TreeMap)) days = new TreeMap<>(days);
        if (traditional == null) traditional = new LinkedHashMap<>();
        if (years == null) years = new TreeSet<>();
        else if (!(years instanceof TreeSet)) years = new TreeSet<>(years);
        if (error == null) error = "";
    }

    public Source copy() {
        normalize();
        Source c = new Source();
        c.id = id;
        c.kind = kind;
        c.title = title;
        c.location = location;
        c.identity = identity;
        c.from = from;
        c.to = to;
        c.days = new TreeMap<>();
        for (Map.Entry<String, List<String>> e : days.entrySet()) {
            c.days.put(e.getKey(), new ArrayList<>(e.getValue()));
        }
        c.traditional = new LinkedHashMap<>(traditional);
        c.years = new TreeSet<>(years);
        c.updated = updated;
        c.error = error;
        c.follow = follow;
        c.readTimedWorkdays = readTimedWorkdays;
        return c;
    }
}
