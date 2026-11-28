package com.atlantica.veil.mask;

import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurfaceCacheTest {

    private static final MaskSettings SETTINGS = new MaskSettings(
            ClientVersion.V_1_21_5, -64, 384, 0, 9, 8, 0, MaskSettings.NONE);

    private static ChunkSurface surface(long generation, int limit) {
        int[] top = new int[256];
        Arrays.fill(top, limit);
        return new ChunkSurface(top, System.currentTimeMillis(), generation, ChunkSurface.Origin.SNAPSHOT);
    }

    @Test
    void publishesOnlyTheCurrentGeneration() {
        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 4096, () -> 120);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world", -64, 384, true, SETTINGS, null);

        long generation = cache.generation(world, 0, 0);
        ChunkSurface first = surface(generation, 40);
        assertTrue(cache.seed(world, 0, 0, generation, first));
        assertSame(first, cache.get(world, 0, 0));

        cache.invalidate(world.id(), 0, 0);
        assertNull(cache.get(world, 0, 0));
        assertFalse(cache.seed(world, 0, 0, generation, first), "stale build must not publish");

        long next = cache.generation(world, 0, 0);
        assertTrue(next > generation);
        assertTrue(cache.seed(world, 0, 0, next, surface(next, 42)));
        assertEquals(42, cache.topAt(world, 0, 0));
    }

    @Test
    void unknownChunkIsExplicitlyUnknown() {
        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 4096, () -> 120);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world", -64, 384, true, SETTINGS, null);
        assertEquals(SurfaceCache.UNKNOWN, cache.topAt(world, 5, 5));
        assertFalse(cache.knows(world, 0, 0));
    }

    @Test
    void fixedWorldUsesTheConfiguredTop() {
        MaskSettings nether = new MaskSettings(
                ClientVersion.V_1_21_5, 0, 256, 0, 7, 7, 0, 60);
        ChunkSurface fixed = SurfaceService.fixed(nether, 0L);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world_nether", 0, 256, true, nether, fixed);

        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 4096, () -> 120);
        assertEquals(60, cache.topAt(world, 100, -100));
    }

    @Test
    void invalidatingAnUnknownChunkDoesNotCreateASlot() {
        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 4096, () -> 120);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world", -64, 384, true, SETTINGS, null);

        cache.invalidate(world.id(), 7, 7);
        cache.invalidate(world.id(), 8, 8);
        assertEquals(0, cache.size(), "invalidation must not allocate tombstones");
    }

    @Test
    void removeDropsTheSlotAndInFlightBuildCannotResurrectIt() {
        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 4096, () -> 120);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world", -64, 384, true, SETTINGS, null);

        long generation = cache.generation(world, 3, 3);
        assertTrue(cache.seed(world, 3, 3, generation, surface(generation, 40)));
        assertEquals(1, cache.size());

        cache.remove(world.id(), 3, 3);
        assertEquals(0, cache.size());
        assertFalse(cache.seed(world, 3, 3, generation, surface(generation, 40)),
                "a worker that started before the unload must not publish");
        assertNull(cache.get(world, 3, 3));
    }

    @Test
    void cacheSizeIsBounded() {
        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 64, () -> 120);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world", -64, 384, true, SETTINGS, null);

        for (int x = 0; x < 200; x++) {
            long generation = cache.generation(world, x, 0);
            cache.seed(world, x, 0, generation, surface(generation, 40));
        }

        assertTrue(cache.size() <= 64, "cache grew to " + cache.size());
    }

    @Test
    void evictionDropsInvalidatedSlotsFirst() {
        SurfaceCache cache = new SurfaceCache(new Stats(), () -> 64, () -> 120);
        WorldInfo world = new WorldInfo(UUID.randomUUID(), "world", -64, 384, true, SETTINGS, null);

        for (int x = 0; x < 64; x++) {
            long generation = cache.generation(world, x, 0);
            cache.seed(world, x, 0, generation, surface(generation, 40));
            cache.invalidate(world.id(), x, 0);
        }
        assertEquals(64, cache.size());

        long generation = cache.generation(world, 500, 0);
        cache.seed(world, 500, 0, generation, surface(generation, 40));

        assertEquals(1, cache.size(), "invalidated slots should be evicted before live ones");
    }
}
