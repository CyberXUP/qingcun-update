package com.douyin.pocket;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.douyin.pocket.UpdateChecks.Entry.*;

public class UpdateChecksTest {
    private final UpdateChecks checks = new UpdateChecks();
    private final UpdateFeed update = new UpdateFeed(56,"3.1.6",500,"","",UpdateFeed.Source.Gitee);

    @Test public void eachHomeLaunchChecksAgainAndFocusConsumesOnlyOnce() {
        for (int i=0; i<3; i++) {
            assertTrue(checks.begin(HOME,true));
            checks.finish(update,55,true,0);
            assertSame(update,checks.take().feed());
            assertNull(checks.take());
        }
    }

    @Test public void openDuringCheckMovesOfferToHomeWithoutSecondRequest() {
        assertTrue(checks.begin(OVERLAY,true));
        checks.openHome(0,false);
        checks.finish(update,55,true,0);
        assertNull(checks.badge());
        assertFalse(checks.take().download());
    }

    @Test public void overlayOnlyOffersUntilUserActsAndChecksActionVersion() {
        checks.begin(OVERLAY,true);
        checks.finish(update,55,true,0);
        assertSame(update,checks.badge());
        assertNull(checks.take());
        checks.openHome(55,true);
        assertNull(checks.take());
        checks.openHome(56,false);
        assertFalse(checks.take().download());
        checks.openHome(56,true);
        assertTrue(checks.take().download());
        assertNull(checks.take());
    }

    @Test public void ignoreSurvivesRecheckButDoesNotHideNextRelease() {
        checks.begin(OVERLAY,true);
        checks.finish(update,55,true,0);
        checks.ignore(56);
        assertNull(checks.badge());
        checks.begin(HOME,true);
        checks.finish(update,55,true,56);
        assertNull(checks.take());
        checks.begin(OVERLAY,true);
        var later = new UpdateFeed(57,"3.1.7",500,"","",UpdateFeed.Source.GitHub);
        checks.finish(later,55,true,56);
        assertSame(later,checks.badge());
    }

    @Test public void manualCheckWorksEvenWhenDisabledOrIgnored() {
        assertFalse(checks.begin(HOME,false));
        assertTrue(checks.begin(MANUAL,false));
        assertFalse(checks.begin(OVERLAY,true));
        checks.finish(update,55,false,56);
        assertTrue(checks.take().manual());
        assertNull(checks.badge());
    }

    @Test public void failedRequestDoesNotPreventRetryAndToggleCancelsNotification() {
        checks.begin(HOME,true);
        checks.finish(null,55,true,0);
        assertNull(checks.take());
        assertTrue(checks.begin(OVERLAY,true));
        checks.disable();
        checks.finish(update,55,false,0);
        assertNull(checks.badge());
        assertNull(checks.take());
    }
}
