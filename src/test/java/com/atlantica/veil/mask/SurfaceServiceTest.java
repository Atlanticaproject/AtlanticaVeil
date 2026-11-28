package com.atlantica.veil.mask;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SurfaceServiceTest {

    @Test
    void maskTopIsOneAboveDepthAllowance() {
        assertEquals(63, SurfaceService.maskTop(64, 0, -64));
        assertEquals(62, SurfaceService.maskTop(64, 1, -64));
        assertEquals(59, SurfaceService.maskTop(64, 4, -64));
    }

    @Test
    void surfaceAtMinYHasNothingToHide() {
        assertEquals(MaskSettings.NONE, SurfaceService.maskTop(-64, 0, -64));
        assertEquals(MaskSettings.NONE, SurfaceService.maskTop(-60, 4, -64));
    }

    @Test
    void negativeYSurfaceWorks() {
        assertEquals(-1, SurfaceService.maskTop(0, 0, -64));
        assertEquals(-5, SurfaceService.maskTop(-4, 0, -64));
    }
}
