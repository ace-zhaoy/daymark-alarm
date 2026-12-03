package hk.daymark.clock.logic;

import java.util.List;
import java.util.regex.Pattern;

public final class WorkdayMatcher {
    private static final String FEST =
            "(?:元旦|春节|春節|农历新年|農曆新年|清明|劳动|勞動|五一|端午|中秋|国庆|國慶)(?:节|節)?";
    private static final String FEST_LIST =
            FEST + "(?:[、,，/·\\s]+" + FEST + ")*";
    private static final String MARK =
            "(?:补班|補班|调休上班|調休上班|调休补班|調休補班|补上班|補上班|调班上班|調班上班)";
    private static final String ORD =
            "第\\s*\\d+\\s*天(?:\\s*/\\s*共\\s*\\d+\\s*天)?";
    private static final String SEP = "[\\s\\-·:：/（(]*";
    private static final String CLOSE = "[\\s)）]*";

    private static final Pattern PATTERN_PREFIX_MARK = Pattern.compile(
            "^(?:" + FEST_LIST + SEP + ")?" + MARK + CLOSE + "(?:" + SEP + ORD + CLOSE + ")?$"
    );
    private static final Pattern PATTERN_MARK_FIRST = Pattern.compile(
            "^" + MARK + SEP + FEST_LIST + CLOSE + "(?:" + SEP + ORD + CLOSE + ")?$"
    );
    private static final Pattern PATTERN_PAREN_MARK = Pattern.compile(
            "^(?:" + FEST_LIST + "[\\s\\-·:：/]*)?[（(]" + MARK + "[）)](?:" + SEP + ORD + CLOSE + ")?$"
    );

    private WorkdayMatcher() {
    }

    public static boolean isMakeupWorkdayTitle(String title) {
        if (title == null) return false;
        String t = title.replace('\u3000', ' ').trim();
        if (t.isEmpty()) return false;
        return PATTERN_PREFIX_MARK.matcher(t).matches()
                || PATTERN_MARK_FIRST.matcher(t).matches()
                || PATTERN_PAREN_MARK.matcher(t).matches();
    }

    public static boolean hasHoliday(List<String> titles) {
        if (titles == null || titles.isEmpty()) return false;
        for (String t : titles) {
            if (!isMakeupWorkdayTitle(t)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasMakeup(List<String> titles) {
        if (titles == null || titles.isEmpty()) return false;
        for (String t : titles) {
            if (isMakeupWorkdayTitle(t)) {
                return true;
            }
        }
        return false;
    }

    public static int countHolidayDays(java.util.Map<String, List<String>> days) {
        if (days == null) return 0;
        int count = 0;
        for (List<String> titles : days.values()) {
            if (hasHoliday(titles)) count++;
        }
        return count;
    }

    public static int countMakeupDays(java.util.Map<String, List<String>> days) {
        if (days == null) return 0;
        int count = 0;
        for (List<String> titles : days.values()) {
            if (!hasHoliday(titles) && hasMakeup(titles)) count++;
        }
        return count;
    }
}
