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
        private final AtomicLong generation;
        private final AtomicReference<ChunkSurface> surface = new AtomicReference<>();

        private Entry(long generation) {
            this.generation = new AtomicLong(generation);
        }
    }

    private final Stats stats;
    private final IntSupplier maxSize;
    private final IntSupplier ttlSeconds;
    private final Map<UUID, ConcurrentHashMap<Long, Entry>> cache = new ConcurrentHashMap<>();
    /**
     * Monotonic slot clock. A slot is issued a new value on creation, on
     * invalidation and never reused, so a worker that captured the generation of
     * a slot that was since removed cannot publish into the replacement slot.
     */
    private final AtomicLong slotClock = new AtomicLong();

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
        evict();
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
        Map<Long, Entry> chunks = cache.get(worldId);
        if (chunks == null) {
            return;
        }
        Entry entry = chunks.get(key(chunkX, chunkZ));
        if (entry == null) {
            // Nothing cached, so nothing to invalidate. Creating a slot here
            // used to leak one entry per touched chunk until the world unload.
            return;
        }
        entry.generation.set(slotClock.incrementAndGet());
        entry.surface.set(null);
    }

    /**
     * Drops a slot entirely. Called on chunk unload: keeping the slot around
     * made the cache grow with every chunk a player ever visited.
     */
    public void remove(UUID worldId, int chunkX, int chunkZ) {
        Map<Long, Entry> chunks = cache.get(worldId);
        if (chunks == null) {
            return;
        }
        chunks.remove(key(chunkX, chunkZ));
        if (chunks.isEmpty()) {
            cache.remove(worldId, chunks);
        }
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
                .computeIfAbsent(key(chunkX, chunkZ), ignored -> new Entry(slotClock.incrementAndGet()));
    }

    private boolean expired(ChunkSurface surface) {
        return System.currentTimeMillis() - surface.builtAt() > ttlSeconds.getAsInt() * 1000L;
    }

    /**
     * Boots expired and invalidated slots first, then trims the remaining slots
     * down to the configured bound. Runs after a publish, so the cache can never
     * grow past the limit by more than the in flight publishes.
     */
    private void evict() {
        int max = maxSize.getAsInt();
        if (size() <= max) {
            return;
        }
        int target = Math.max(32, max - Math.max(16, max / 10));
        for (Map<Long, Entry> chunks : cache.values()) {
            chunks.entrySet().removeIf(candidate -> {
                ChunkSurface surface = candidate.getValue().surface.get();
                return surface == null || expired(surface);
            });
        }
        int total = size();
        for (Map<Long, Entry> chunks : cache.values()) {
            if (total <= target) {
                break;
            }
            var iterator = chunks.entrySet().iterator();
            while (total > target && iterator.hasNext()) {
                iterator.next();
                iterator.remove();
                total--;
            }
        }
    }
}
