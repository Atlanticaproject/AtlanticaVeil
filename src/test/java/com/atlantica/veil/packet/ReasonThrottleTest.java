package com.atlantica.veil.packet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReasonThrottleTest {

    @Test
    void allowsOneLogPerReasonPerTtl() {
        ReasonThrottle throttle = new ReasonThrottle(1000L, 8);

        assertTrue(throttle.allow("empty section", 0L));
        assertFalse(throttle.allow("empty section", 999L));
        assertTrue(throttle.allow("empty section", 1000L));
    }

    @Test
    void differentReasonsDoNotSuppressEachOther() {
        ReasonThrottle throttle = new ReasonThrottle(1000L, 8);

        assertTrue(throttle.allow("a", 0L));
        assertTrue(throttle.allow("b", 0L));
    }

    @Test
    void staysBoundedWhenManyReasonsArrive() {
        ReasonThrottle throttle = new ReasonThrottle(1000L, 4);

        for (int i = 0; i < 4; i++) {
            assertTrue(throttle.allow("reason-" + i, 0L));
        }
        assertFalse(throttle.allow("reason-4", 1L), "a full throttle must drop instead of grow");
        assertTrue(throttle.size() <= 4);
    }

    @Test
    void expiredReasonsAreDroppedAndMakeRoom() {
        ReasonThrottle throttle = new ReasonThrottle(100L, 2);

        assertTrue(throttle.allow("a", 0L));
        assertTrue(throttle.allow("b", 0L));
        assertFalse(throttle.allow("c", 1L));

        assertTrue(throttle.allow("c", 200L));
        assertTrue(throttle.size() <= 2);
    }
}
