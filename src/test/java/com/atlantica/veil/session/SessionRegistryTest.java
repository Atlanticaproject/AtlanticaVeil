package com.atlantica.veil.session;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SessionRegistryTest {

    @Test
    void joinReplaceAndQuit() {
        SessionRegistry sessions = new SessionRegistry(null);
        UUID player = UUID.randomUUID();
        UUID world = UUID.randomUUID();

        SessionRegistry.Session session = sessions.join(player, world, ClientVersion.V_1_21_5);
        assertEquals(world, session.worldId());
        assertEquals(session, sessions.get(player));

        UUID otherWorld = UUID.randomUUID();
        sessions.join(player, otherWorld, ClientVersion.V_1_21_5);
        assertEquals(otherWorld, sessions.get(player).worldId());
        assertEquals(1, sessions.size());

        sessions.quit(player);
        assertNull(sessions.get(player));
        assertEquals(0, sessions.size());
    }

    @Test
    void unknownSessionIsQueuedForRetry() {
        SessionRegistry sessions = new SessionRegistry(null);
        UUID player = UUID.randomUUID();
        sessions.queue(player);
        assertEquals(1, sessions.pending());

        sessions.join(player, UUID.randomUUID(), ClientVersion.V_1_21_5);
        assertEquals(0, sessions.pending());
        assertNotNull(sessions.get(player));
    }
}
