package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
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
 */
public final class SurfaceWarmer implements AutoCloseable {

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
                new ArrayBlockingQueue<>(1024), factory, new ThreadPoolExecutor.CallerRunsPolicy());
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
        snapshotAndBuild(chunk, info);
    }

    /**
     * Rebuilds a chunk after a block change. Called from the region thread that
     * owns the chunk, so the snapshot is always legal.
     */
    public void rebuild(Chunk chunk) {
        if (closed) {
            return;
        }
        WorldInfo info = plugin.worlds().info(chunk.getWorld());
        if (info == null || !info.masked() || info.settings().fixed()) {
            return;
        }
        if (!plugin.config().asyncSurfaces()) {
            // Async is off: compute on the region thread that already owns the
            // chunk. Doing it here is still safe and avoids a permanent
            // fail-closed cache after the invalidation.
            long generation = plugin.surfaces().generation(info, chunk.getX(), chunk.getZ());
            try {
                plugin.surfaces().seed(info, chunk.getX(), chunk.getZ(), generation,
                        SurfaceService.fromSnapshot(chunk.getChunkSnapshot(true, false, false),
                                info.settings(), generation));
            } catch (Throwable failure) {
                stats.surfacesDropped.increment();
            }
            return;
        }
        snapshotAndBuild(chunk, info);
    }

    private void snapshotAndBuild(Chunk chunk, WorldInfo info) {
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
