package hk.daymark.clock.ui;

/**
 * Pure-Java math helpers for clamping and anchor-aligned scroll restoration.
 */
public final class ScrollRestoreMath {
    private ScrollRestoreMath() {
    }

    public static int clampScrollY(int targetY, int contentHeight, int viewportHeight) {
        int maxScroll = Math.max(0, contentHeight - viewportHeight);
        if (targetY <= 0) {
            return 0;
        }
        return Math.min(targetY, maxScroll);
    }

    public static int computeAnchoredScrollY(int oldCardTop, int oldScrollY,
                                             int newCardTop, int newContentHeight,
                                             int newViewportHeight) {
        int oldOffset = oldCardTop - oldScrollY;
        return clampScrollY(newCardTop - oldOffset, newContentHeight, newViewportHeight);
    }

    public static int computeFallbackScrollY(int prevScrollY, int newContentHeight, int newViewportHeight) {
        return clampScrollY(prevScrollY, newContentHeight, newViewportHeight);
    }
}
