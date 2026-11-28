package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;

/**
 * Bounded, expiring cache of {@link ChunkSurface} objects, shared by all
 * players of a world.
 *
 * <p>Every chunk slot carries a generation counter. {@link #invalidate} bumps
 * it, so a worker that started before a block change can no longer publish its
 * stale result. The packet path never reads a Bukkit world: it either finds a
 * surface or builds one from the chunk column that is already in the packet.</p>
 */
public final class SurfaceCache {

    /** Returned by {@link #topAt} when the chunk has no surface yet. */
    public static final int UNKNOWN = Integer.MAX_VALUE - 1;

    private static final class Entry {
        private final AtomicLong generation = new AtomicLong();
        private final AtomicReference<ChunkSurface> surface = new AtomicReference<>();
    }

    private final Stats stats;
    private final IntSupplier maxSize;
    private final IntSupplier ttlSeconds;
    private final Map<UUID, ConcurrentHashMap<Long, Entry>> cache = new ConcurrentHashMap<>();

    public SurfaceCache(AtlanticaVeil plugin, Stats stats) {
        this(stats, () -> plugin.config().cacheSize(), () -> plugin.config().cacheTtlSeconds());
    }

    public SurfaceCache(Stats stats, IntSupplier maxSize, IntSupplier ttlSeconds) {
        this.stats = stats;
        this.maxSize = maxSize;
        this.ttlSeconds = ttlSeconds;
    }

    private static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /**
     * Cache only lookup, safe on any thread.
     */
    public ChunkSurface get(WorldInfo world, int chunkX, int chunkZ) {
        Map<Long, Entry> chunks = cache.get(world.id());
        if (chunks == null) {
            return null;
        }
        Entry entry = chunks.get(key(chunkX, chunkZ));
        if (entry == null) {
            return null;
        }
        ChunkSurface surface = entry.surface.get();
        if (surface == null) {
            return null;
        }
        if (expired(surface)) {
            entry.surface.compareAndSet(surface, null);
            return null;
        }
        return surface;
    }

    /**
     * Current generation of a chunk slot. Captured before a worker starts and
     * checked again by {@link #seed}.
     */
    public long generation(WorldInfo world, int chunkX, int chunkZ) {
        return entry(world, chunkX, chunkZ).generation.get();
    }

    /**
     * Publishes a surface built off-thread. Rejected when the chunk was
     * invalidated after the worker captured its generation.
     */
    public boolean seed(WorldInfo world, int chunkX, int chunkZ, long generation, ChunkSurface surface) {
        Entry entry = entry(world, chunkX, chunkZ);
        if (entry.generation.get() != generation) {
            stats.surfacesDropped.increment();
            return false;
        }
        entry.surface.set(surface);
        stats.surfacesAsync.increment();
        evict(cache.get(world.id()));
        return true;
    }

    /**
     * Packet path fallback. Pure function of the packet column: no Bukkit world
     * access, O(sections * 256).
     */
    public ChunkSurface computeFromColumn(WorldInfo world, Column column) {
        int chunkX = column.getX();
        int chunkZ = column.getZ();
        ChunkSurface cached = get(world, chunkX, chunkZ);
        if (cached != null) {
            return cached;
        }
        long generation = generation(world, chunkX, chunkZ);
        ChunkSurface built = SurfaceService.fromColumn(column, world.settings(), generation);
        if (seed(world, chunkX, chunkZ, generation, built)) {
            stats.surfacesSync.increment();
        }
        return built;
    }

    /**
     * Highest hidden block of a column. Fixed-top worlds always answer;
     * {@link #UNKNOWN} means "not ready", which callers must treat as
     * fail-closed, never as "nothing hidden".
     */
    public int topAt(WorldInfo world, int blockX, int blockZ) {
        if (world.settings().fixed()) {
            return world.settings().fixedTopY();
        }
        ChunkSurface surface = get(world, blockX >> 4, blockZ >> 4);
        return surface == null ? UNKNOWN : surface.topAt(blockX, blockZ);
    }

    public void invalidate(UUID worldId, int chunkX, int chunkZ) {
        Entry entry = entry(worldId, chunkX, chunkZ);
        entry.generation.incrementAndGet();
        entry.surface.set(null);
    }

    public boolean knows(WorldInfo world, int chunkX, int chunkZ) {
        return get(world, chunkX, chunkZ) != null;
    }

    public void clear() {
        cache.clear();
    }

    public int size() {
        int size = 0;
        for (Map<Long, Entry> chunks : cache.values()) {
            size += chunks.size();
        }
        return size;
    }

    private Entry entry(WorldInfo world, int chunkX, int chunkZ) {
        return cache.computeIfAbsent(world.id(), ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(key(chunkX, chunkZ), ignored -> new Entry());
    }

    private Entry entry(UUID worldId, int chunkX, int chunkZ) {
        return cache.computeIfAbsent(worldId, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(key(chunkX, chunkZ), ignored -> new Entry());
    }

    private boolean expired(ChunkSurface surface) {
        return System.currentTimeMillis() - surface.builtAt() > ttlSeconds.getAsInt() * 1000L;
    }

    private void evict(Map<Long, Entry> chunks) {
        if (chunks == null) {
            return;
        }
        int max = maxSize.getAsInt();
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
