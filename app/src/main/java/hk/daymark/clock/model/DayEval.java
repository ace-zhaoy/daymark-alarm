package hk.daymark.clock.model;

import java.util.ArrayList;
import java.util.List;

public class DayEval {
    public enum ReasonKind {
        OFF,
        EXTRA,
        SKIP,
        HOLIDAY,
        LEAVE,
        SHARED,
        MAKEUP,
        NORMAL,
        REST
    }

    public static class Reason {
        public final ReasonKind kind;
        public final String sourceId;
        public final String sourceTitle;
        public final String detail;

        public Reason(ReasonKind kind, String sourceId, String sourceTitle, String detail) {
            this.kind = kind;
            this.sourceId = sourceId != null ? sourceId : "";
            this.sourceTitle = sourceTitle != null ? sourceTitle : "";
            this.detail = detail != null ? detail : "";
        }
    }

    public final boolean ringsByRule;
    public final List<Reason> reasons;
    public final boolean uncovered;

    public DayEval(boolean ringsByRule, List<Reason> reasons, boolean uncovered) {
        this.ringsByRule = ringsByRule;
        this.reasons = reasons != null ? reasons : new ArrayList<>();
        this.uncovered = uncovered;
    }

    public List<ReasonKind> reasonKinds() {
        List<ReasonKind> kinds = new ArrayList<>();
        for (Reason r : reasons) {
            if (!kinds.contains(r.kind)) {
                kinds.add(r.kind);
            }
        }
        return kinds;
    }

    public ReasonKind primaryKind() {
        return reasons.isEmpty() ? ReasonKind.REST : reasons.get(0).kind;
    }
}
