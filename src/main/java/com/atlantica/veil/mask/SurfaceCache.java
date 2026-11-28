package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded, expiring cache of {@link ChunkSurface} objects. Building a surface
 * reads a whole chunk column, so it happens once per chunk change instead of
 * once per player.
 */
public final class SurfaceCache {

    private final AtlanticaVeil plugin;
    private final Stats stats;
    private final Map<UUID, ConcurrentHashMap<Long, ChunkSurface>> cache = new ConcurrentHashMap<>();

    public SurfaceCache(AtlanticaVeil plugin, Stats stats) {
        this.plugin = plugin;
        this.stats = stats;
    }

    private static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /**
     * Cache only lookup, safe on packet threads.
     */
    public ChunkSurface get(WorldInfo world, int chunkX, int chunkZ) {
        Map<Long, ChunkSurface> chunks = cache.get(world.id());
        if (chunks == null) {
            return null;
        }
        long key = key(chunkX, chunkZ);
        ChunkSurface surface = chunks.get(key);
        if (surface == null) {
            return null;
        }
        if (expired(surface)) {
            chunks.remove(key, surface);
            return null;
        }
        return surface;
    }

    public ChunkSurface computeIfAbsent(WorldInfo world, Column column) {
        Map<Long, ChunkSurface> chunks = cache.computeIfAbsent(world.id(), ignored -> new ConcurrentHashMap<>());
        long key = key(column.getX(), column.getZ());
        ChunkSurface existing = chunks.get(key);
        if (existing != null && !expired(existing)) {
            return existing;
        }

        long started = System.nanoTime();
        ChunkSurface built = ChunkMasker.buildSurface(column, world.settings(), plugin.config().hideTileEntities());
        stats.chunkNanos.add(System.nanoTime() - started);
        chunks.put(key, built);
        evict(chunks);
        return built;
    }

    /**
     * Highest hidden block of a column. Falls back to the server heightmap,
     * which is only valid on the main thread. Returns {@link MaskSettings#NONE}
     * when the column hides nothing.
     */
    public int topAt(WorldInfo world, int blockX, int blockZ) {
        if (world.settings().fixed()) {
            return world.settings().fixedTopY();
        }
        ChunkSurface surface = get(world, blockX >> 4, blockZ >> 4);
        if (surface != null) {
            return surface.topAt(blockX, blockZ);
        }
        if (!Bukkit.isPrimaryThread()) {
            return MaskSettings.NONE;
        }
        World bukkit = Bukkit.getWorld(world.id());
        if (bukkit == null || !bukkit.isChunkLoaded(blockX >> 4, blockZ >> 4)) {
            return MaskSettings.NONE;
        }
        return bukkit.getHighestBlockYAt(blockX, blockZ) - plugin.config().depthAllowance();
    }

    public void invalidate(UUID worldId, int chunkX, int chunkZ) {
        Map<Long, ChunkSurface> chunks = cache.get(worldId);
        if (chunks != null) {
            chunks.remove(key(chunkX, chunkZ));
        }
    }

    public void clear() {
        cache.clear();
    }

    public int size() {
        int size = 0;
        for (Map<Long, ChunkSurface> chunks : cache.values()) {
            size += chunks.size();
        }
        return size;
    }

    private boolean expired(ChunkSurface surface) {
        return System.currentTimeMillis() - surface.builtAt() > plugin.config().cacheTtlSeconds() * 1000L;
    }

    private void evict(Map<Long, ChunkSurface> chunks) {
        int max = plugin.config().cacheSize();
        if (chunks.size() <= max) {
            return;
        }
        int target = max - Math.max(16, max / 10);
        var iterator = chunks.entrySet().iterator();
        while (chunks.size() > target && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }
}
