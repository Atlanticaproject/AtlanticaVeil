package com.atlantica.veil.reveal;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RevealServiceTest {

    @Test
    void packsEveryBlockOfARevealSphereUniquely() {
        Set<Long> keys = new HashSet<>();
        for (int x = -8; x <= 8; x++) {
            for (int y = -64; y <= 320; y += 13) {
                for (int z = -8; z <= 8; z++) {
                    assertTrue(keys.add(RevealService.pack(x, y, z)), "duplicate key for " + x + "/" + y + "/" + z);
                }
            }
        }
    }

    @Test
    void packsFarApartPositionsUniquely() {
        Set<Long> keys = new HashSet<>();
        for (int x = -30_000_000; x <= 30_000_000; x += 8_000_000) {
            assertTrue(keys.add(RevealService.pack(x, 64, -x)));
        }
    }
}
