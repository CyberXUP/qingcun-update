package com.douyin.pocket;

import org.junit.Test;
import static org.junit.Assert.*;

public class PanelStatusTest {
    @Test public void onlyIdleHeadingsCanOfferAnUpdate() {
        for (PanelStatus status : PanelStatus.values()) {
            assertEquals(status.name(), status == PanelStatus.LINK || status == PanelStatus.EMPTY,
                    status.allowsUpdate(false, false, false));
            assertFalse(status.allowsUpdate(true, false, false));
            assertFalse(status.allowsUpdate(false, true, false));
            assertFalse(status.allowsUpdate(false, false, true));
        }
    }

    @Test public void aHiddenOfferSurvivesUntilTheLastCardIsCleared() {
        var checks = new UpdateChecks();
        var feed = new UpdateFeed(56, "3.1.6", 42, "", "更新摘要", UpdateFeed.Source.Gitee);
        checks.begin(UpdateChecks.Entry.OVERLAY, true);
        checks.finish(feed, 55, true, 0);
        assertFalse(PanelStatus.DOWNLOADING.allowsUpdate(true, true, false));
        assertFalse(PanelStatus.FAILED.allowsUpdate(false, true, true));
        assertFalse(PanelStatus.CANCELLED.allowsUpdate(false, false, true));
        assertFalse(PanelStatus.EMPTY.allowsUpdate(false, true, false));
        assertTrue(PanelStatus.EMPTY.allowsUpdate(false, false, false));
        assertSame(feed, checks.badge());
        checks.ignore(56);
        assertNull(checks.badge());
    }

    @Test public void cancelledAndPausedTransfersNeverShowAMovingArrow() {
        assertEquals(PanelStatus.DOWNLOADING, PanelStatus.transfer(false, false));
        assertEquals(PanelStatus.PAUSED, PanelStatus.transfer(true, false));
        assertEquals(PanelStatus.CANCELLED, PanelStatus.transfer(true, true));
        assertEquals(PanelStatus.CANCELLED, PanelStatus.transfer(false, true));
    }
}
