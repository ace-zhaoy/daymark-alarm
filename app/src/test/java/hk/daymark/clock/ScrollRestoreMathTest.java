package hk.daymark.clock;

import org.junit.Test;

import hk.daymark.clock.ui.ScrollRestoreMath;

import static org.junit.Assert.assertEquals;

public class ScrollRestoreMathTest {

    @Test
    public void clampScrollYClampsNegativeAndOverflow() {
        assertEquals(0, ScrollRestoreMath.clampScrollY(-50, 2000, 800));
        assertEquals(0, ScrollRestoreMath.clampScrollY(0, 2000, 800));
        assertEquals(600, ScrollRestoreMath.clampScrollY(600, 2000, 800));
        assertEquals(1200, ScrollRestoreMath.clampScrollY(1500, 2000, 800));
    }

    @Test
    public void clampScrollYReturnsZeroWhenContentFitsViewport() {
        assertEquals(0, ScrollRestoreMath.clampScrollY(300, 600, 800));
        assertEquals(0, ScrollRestoreMath.clampScrollY(300, 800, 800));
    }

    @Test
    public void anchoredScrollPreservesPositionWhenHeaderHeightUnchanged() {
        int y = ScrollRestoreMath.computeAnchoredScrollY(
                1200, 700, 1200, 2000, 800
        );
        assertEquals(700, y);
    }

    @Test
    public void anchoredScrollCompensatesWhenHeaderShrinks() {
        // Turning off the last enabled alarm shrinks the top hero + warning cards by 180px
        int y = ScrollRestoreMath.computeAnchoredScrollY(
                1200, 700, 1020, 1820, 800
        );
        assertEquals(520, y);
    }

    @Test
    public void anchoredScrollCompensatesWhenHeaderGrows() {
        // Turning on the first alarm expands the top hero + warning cards by 180px
        int y = ScrollRestoreMath.computeAnchoredScrollY(
                900, 400, 1080, 2180, 800
        );
        assertEquals(580, y);
    }

    @Test
    public void anchoredScrollClampsAtBottomWhenShrunkContentTooShort() {
        int y = ScrollRestoreMath.computeAnchoredScrollY(
                1200, 900, 1100, 1400, 800
        );
        // Raw target = 1100 - (1200 - 900) = 800, clamped to maxScroll = 1400 - 800 = 600
        assertEquals(600, y);
    }

    @Test
    public void anchoredScrollClampsAtTopWhenNegative() {
        int y = ScrollRestoreMath.computeAnchoredScrollY(
                500, 100, 200, 1600, 800
        );
        // Raw target = 200 - (500 - 100) = -200, clamped to 0
        assertEquals(0, y);
    }

    @Test
    public void fallbackScrollClampsPreviousScrollY() {
        assertEquals(500, ScrollRestoreMath.computeFallbackScrollY(500, 1500, 800));
        assertEquals(400, ScrollRestoreMath.computeFallbackScrollY(700, 1200, 800));
        assertEquals(0, ScrollRestoreMath.computeFallbackScrollY(700, 600, 800));
    }
}
