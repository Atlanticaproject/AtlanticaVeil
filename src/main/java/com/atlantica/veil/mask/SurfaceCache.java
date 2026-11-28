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
 * Bounded, expiring cache of {@link ChunkSurface} objects, shared by all
 * players of a world.
 *
 * <p>Entries are usually seeded by {@link SurfaceWarmer} from a chunk snapshot
 * on a worker thread. The packet path only builds a surface itself when the
 * race is lost, which keeps the netty thread free of chunk scanning.</p>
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
     * Cache only lookup, safe on any thread.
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

    /**
     * Synchronous fallback used by the packet path when the async warmer has not
     * produced the chunk yet. Safe on netty threads: it only reads the packet.
     */
    public ChunkSurface computeIfAbsent(WorldInfo world, Column column) {
        ChunkSurface cached = get(world, column.getX(), column.getZ());
        if (cached != null) {
            return cached;
        }
        ChunkSurface built = ChunkMasker.buildSurface(column, world.settings());
        stats.surfacesSync.increment();
        put(world, column.getX(), column.getZ(), built);
        return built;
    }

    /**
     * Publishes a surface built off-thread. Never overwrites a fresh entry, so a
     * stale worker result cannot resurrect an outdated mask.
     */
    public void seed(WorldInfo world, int chunkX, int chunkZ, ChunkSurface surface) {
        Map<Long, ChunkSurface> chunks = cache.computeIfAbsent(world.id(), ignored -> new ConcurrentHashMap<>());
        ChunkSurface existing = chunks.putIfAbsent(key(chunkX, chunkZ), surface);
        if (existing != null && !expired(existing)) {
            return;
        }
        if (existing != null) {
            chunks.put(key(chunkX, chunkZ), surface);
        }
        stats.surfacesAsync.increment();
        evict(chunks);
    }

    private void put(WorldInfo world, int chunkX, int chunkZ, ChunkSurface surface) {
        Map<Long, ChunkSurface> chunks = cache.computeIfAbsent(world.id(), ignored -> new ConcurrentHashMap<>());
        chunks.put(key(chunkX, chunkZ), surface);
        evict(chunks);
    }

    /**
     * Highest hidden block of a column, cache only. Returns
     * {@link MaskSettings#NONE} when the chunk is unknown, which callers treat
     * as "nothing hidden".
     */
    public int topAt(WorldInfo world, int blockX, int blockZ) {
        if (world.settings().fixed()) {
            return world.settings().fixedTopY();
        }
        ChunkSurface surface = get(world, blockX >> 4, blockZ >> 4);
        return surface == null ? MaskSettings.NONE : surface.topAt(blockX, blockZ);
    }

    /**
     * Same as {@link #topAt} but allowed to read the server heightmap. Must only
     * be called on the thread that owns the world (block events, chunk load).
     * Under Leaf parallel world ticking a foreign read would deadlock or throw.
     */
    public int topAtWorldThread(WorldInfo world, int blockX, int blockZ) {
        if (world.settings().fixed()) {
            return world.settings().fixedTopY();
        }
        ChunkSurface surface = get(world, blockX >> 4, blockZ >> 4);
        if (surface != null) {
            return surface.topAt(blockX, blockZ);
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
