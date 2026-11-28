package com.atlantica.veil.packet;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Log throttle keyed by reason: the same failure is reported at most once per
 * TTL, and only the most recent {@code maxReasons} distinct reasons are kept.
 *
 * <p>Used instead of a growing set of chunk coordinates, which logged every
 * distinct chunk once and therefore grew with the world. Bounded and safe on
 * netty threads.</p>
 */
final class ReasonThrottle {

    private final long ttlMillis;
    private final int maxReasons;
    private final Map<String, Long> lastLogged = new ConcurrentHashMap<>();

    ReasonThrottle(long ttlMillis, int maxReasons) {
        this.ttlMillis = ttlMillis;
        this.maxReasons = maxReasons;
    }

    boolean allow(String reason, long nowMillis) {
        if (reason == null || maxReasons <= 0) {
            return false;
        }
        if (lastLogged.size() >= maxReasons) {
            lastLogged.entrySet().removeIf(entry -> nowMillis - entry.getValue() >= ttlMillis);
            if (lastLogged.size() >= maxReasons) {
                return false;
            }
        }
        boolean[] allowed = {false};
        lastLogged.compute(reason, (key, previous) -> {
            if (previous != null && nowMillis - previous < ttlMillis) {
                return previous;
            }
            allowed[0] = true;
            return nowMillis;
        });
        return allowed[0];
    }

    int size() {
        return lastLogged.size();
    }
}
