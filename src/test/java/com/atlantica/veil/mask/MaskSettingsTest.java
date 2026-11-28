package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaskSettingsTest {

    private final MaskSettings settings = new MaskSettings(ClientVersion.V_1_21_5, -64, 384, 4, 11, 22, 0, MaskSettings.NONE);

    @Test
    void picksFillerByHeight() {
        assertEquals(22, settings.fillerAt(-64));
        assertEquals(22, settings.fillerAt(-1));
        assertEquals(11, settings.fillerAt(0));
        assertEquals(11, settings.fillerAt(319));
    }

    @Test
    void reportsFixedMode() {
        assertFalse(settings.fixed());
        MaskSettings nether = new MaskSettings(ClientVersion.V_1_21_5, 0, 256, 4, 1, 1, 0, 96);
        assertTrue(nether.fixed());
        assertEquals(16, nether.sections());
    }
}
