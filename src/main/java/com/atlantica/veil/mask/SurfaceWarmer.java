package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Builds chunk surfaces ahead of the packet.
 *
 * <p>{@link Chunk#getChunkSnapshot} is a thread safe copy, so the expensive
 * part (scanning 256 columns) runs on a small worker pool while the world keeps
 * ticking. The generation captured before the snapshot is passed to
 * {@link SurfaceCache#seed}, so a worker that lost a race with a block change
 * cannot publish an outdated mask.</p>
 *
 * <p>The pool never runs work on the submitting thread: if the bounded queue is
 * full the build is dropped and retried once on the owning region thread a few
 * ticks later. A saturated pool must not turn a block event into a full chunk
 * scan on the region thread.</p>
 */
public final class SurfaceWarmer implements AutoCloseable {

    private static final int MAX_REBUILD_ATTEMPTS = 2;

    private final AtlanticaVeil plugin;
    private final Stats stats;
    private final ThreadPoolExecutor executor;
    private volatile boolean closed;

    public SurfaceWarmer(AtlanticaVeil plugin, Stats stats) {
        this.plugin = plugin;
        this.stats = stats;
        int threads = Math.max(1, plugin.config().asyncThreads());
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "AtlanticaVeil-surface-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ThreadPoolExecutor(
                threads, threads, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1024), factory, new ThreadPoolExecutor.AbortPolicy());
        this.executor.allowCoreThreadTimeOut(true);
    }

    /**
     * Warms a chunk on load. Skips chunks that already have a surface.
     */
    public void submit(Chunk chunk) {
        if (closed || !plugin.config().asyncSurfaces()) {
            return;
        }
        WorldInfo info = plugin.worlds().info(chunk.getWorld());
        if (info == null || !info.masked() || info.settings().fixed()) {
            return;
        }
        if (plugin.surfaces().get(info, chunk.getX(), chunk.getZ()) != null) {
            return;
        }
        buildFrom(chunk, info, 0);
    }

    /**
     * Rebuilds a chunk after a block change. Called from the region thread that
     * owns the chunk, so the snapshot is always legal; the scan itself always
     * runs on a worker, even when proactive warming is disabled, because a full
     * column scan inside a block event is exactly the stall this class exists
     * to avoid.
     */
    public void rebuild(Chunk chunk) {
        if (closed) {
            return;
        }
        WorldInfo info = plugin.worlds().info(chunk.getWorld());
        if (info == null || !info.masked() || info.settings().fixed()) {
            return;
        }
        buildFrom(chunk, info, 0);
    }

    private void buildFrom(Chunk chunk, WorldInfo info, int attempt) {
        int chunkX = chunk.getX();
        int chunkZ = chunk.getZ();
        long generation = plugin.surfaces().generation(info, chunkX, chunkZ);
        ChunkSnapshot snapshot;
        try {
            snapshot = chunk.getChunkSnapshot(true, false, false);
        } catch (Throwable unsupported) {
            stats.surfacesDropped.increment();
            return;
        }
        try {
            executor.execute(() -> build(info, chunkX, chunkZ, generation, snapshot));
        } catch (RejectedExecutionException rejected) {
            stats.surfacesDropped.increment();
            retryLater(chunk, info, attempt);
        }
    }

    /**
     * Queue is full: ask the owning region thread to try again in a couple of
     * ticks. Bounded by {@link #MAX_REBUILD_ATTEMPTS} so a permanently saturated
     * pool only logs counters instead of spinning; the next block change or
     * chunk packet schedules another rebuild anyway.
     */
    private void retryLater(Chunk chunk, WorldInfo info, int attempt) {
        if (attempt >= MAX_REBUILD_ATTEMPTS || closed || !plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getRegionScheduler().runDelayed(plugin, chunk.getWorld(), chunk.getX(), chunk.getZ(),
                    task -> {
                        if (!closed && plugin.isEnabled() && chunk.isLoaded()) {
                            stats.surfacesRetried.increment();
                            buildFrom(chunk, info, attempt + 1);
                        }
                    }, 2L);
        } catch (Throwable unsupported) {
            // No region scheduler: stay fail closed, the cache entry stays empty.
        }
    }

    private void build(WorldInfo info, int chunkX, int chunkZ, long generation, ChunkSnapshot snapshot) {
        long started = System.nanoTime();
        try {
            ChunkSurface surface = SurfaceService.fromSnapshot(snapshot, info.settings(), generation);
            plugin.surfaces().seed(info, chunkX, chunkZ, generation, surface);
            stats.chunkNanos.add(System.nanoTime() - started);
        } catch (Throwable throwable) {
            plugin.getLogger().warning("Surface worker failed for chunk " + chunkX + "," + chunkZ + ": " + throwable);
        }
    }

    public boolean closed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        executor.shutdownNow();
    }
}
