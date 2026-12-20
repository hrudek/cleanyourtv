package com.gathin.tvhome;

import org.junit.Test;
import static com.gathin.tvhome.FireHomeRedirect.FRONT_OTHER;
import static com.gathin.tvhome.FireHomeRedirect.FRONT_OWN_HOME;
import static com.gathin.tvhome.FireHomeRedirect.FRONT_STOCK_HOME;
import static com.gathin.tvhome.FireHomeRedirect.FRONT_UNKNOWN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FireHomeRedirectTest {
    @Test public void aStockHomeEventFromBeforeHomesFocusIsStaleWhileHomeIsInFront() {
        assertTrue(FireHomeRedirect.staleStockHome(1_000, 1_200, true));
    }

    @Test public void aStockHomeEventAfterHomesFocusIsRedirected() {
        assertFalse(FireHomeRedirect.staleStockHome(1_300, 1_200, true));
    }

    // Home focused, then Fire OS started its home over it at sleep: the older event still counts.
    @Test public void anOlderStockHomeEventIsRedirectedOnceHomeLostTheFront() {
        assertFalse(FireHomeRedirect.staleStockHome(1_000, 1_200, false));
    }

    @Test public void activityWindowsSetTheFront() {
        assertEquals(FRONT_STOCK_HOME, FireHomeRedirect.front(FRONT_OWN_HOME, true, false, true));
        assertEquals(FRONT_OWN_HOME, FireHomeRedirect.front(FRONT_STOCK_HOME, false, true, true));
        assertEquals(FRONT_OTHER, FireHomeRedirect.front(FRONT_OWN_HOME, false, false, true));
    }

    @Test public void panelsAndToastsLeaveTheFrontAsItWas() {
        assertEquals(FRONT_OWN_HOME, FireHomeRedirect.front(FRONT_OWN_HOME, false, false, false));
        assertEquals(FRONT_STOCK_HOME, FireHomeRedirect.front(FRONT_STOCK_HOME, false, false, false));
    }

    @Test public void theStockHomeLastInFrontIsRedirectedOnAScreenChange() {
        assertTrue(FireHomeRedirect.redirectOnPowerChange(FRONT_STOCK_HOME, false));
    }

    // Fire OS started its home at sleep without a window event: Home was last seen and is no longer in front.
    @Test public void homeReplacedWithoutAWindowEventIsRedirected() {
        assertTrue(FireHomeRedirect.redirectOnPowerChange(FRONT_OWN_HOME, false));
    }

    @Test public void homeInFrontNeedsNothing() {
        assertFalse(FireHomeRedirect.redirectOnPowerChange(FRONT_STOCK_HOME, true));
        assertFalse(FireHomeRedirect.redirectOnPowerChange(FRONT_OWN_HOME, true));
    }

    @Test public void anotherAppOrNoWindowYetIsLeftAlone() {
        assertFalse(FireHomeRedirect.redirectOnPowerChange(FRONT_OTHER, false));
        assertFalse(FireHomeRedirect.redirectOnPowerChange(FRONT_UNKNOWN, false));
    }

    @Test public void screenOffChecksStayBoundedToNinetySeconds() {
        long[] checks = FireHomeRedirect.SCREEN_OFF_CHECKS_MS;
        assertEquals(4, checks.length);
        for (int i = 1; i < checks.length; i++) assertTrue(checks[i] > checks[i - 1]);
        assertEquals(90_000L, checks[checks.length - 1]);
    }
}
