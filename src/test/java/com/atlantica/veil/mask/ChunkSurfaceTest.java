package com.atlantica.veil.mask;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkSurfaceTest {

    private static ChunkSurface surface(int limitX, int limitZ, int limitY) {
        int[] top = new int[256];
        Arrays.fill(top, MaskSettings.NONE);
        top[(limitZ << 4) | limitX] = limitY;
        return new ChunkSurface(top, 0L, 1L, ChunkSurface.Origin.PACKET);
    }

    @Test
    void emptySurfaceHidesNothing() {
        ChunkSurface surface = surface(0, 0, MaskSettings.NONE);
        assertFalse(surface.hidesAnything());
        assertFalse(surface.hides(0, -64, 0));
    }

    @Test
    void hidesAtAndBelowTheLimitOnly() {
        ChunkSurface surface = surface(3, 7, 60);
        assertTrue(surface.hidesAnything());
        assertTrue(surface.hides(3, 60, 7));
        assertTrue(surface.hides(3, -64, 7));
        assertFalse(surface.hides(3, 61, 7));
        assertFalse(surface.hides(4, 0, 7));
    }

    @Test
    void handlesNegativeWorldCoordinates() {
        ChunkSurface surface = surface(15, 15, 30);
        assertTrue(surface.hides(-1, 30, -1));
        assertFalse(surface.hides(-16, 1, -16));
        assertTrue(surface.hides(-17, 1, -17));
    }

    @Test
    void keepsGenerationAndOrigin() {
        ChunkSurface surface = surface(0, 0, 10);
        assertEquals(1L, surface.generation());
        assertEquals(ChunkSurface.Origin.PACKET, surface.origin());
    }
}
