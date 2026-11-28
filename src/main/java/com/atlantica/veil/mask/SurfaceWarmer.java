package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;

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
 * ticking. When a chunk packet arrives for a warmed chunk the rewrite is a pure
 * memory operation on the netty thread.</p>
 */
public final class SurfaceWarmer implements AutoCloseable {

    /** How many non-terrain blocks (tree tops) to skip before giving up. */
    private static final int MAX_DECORATION_SKIP = 12;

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
                new ArrayBlockingQueue<>(2048), factory, new ThreadPoolExecutor.DiscardPolicy());
        this.executor.allowCoreThreadTimeOut(true);
    }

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
        ChunkSnapshot snapshot;
        try {
            snapshot = chunk.getChunkSnapshot(true, false, false);
        } catch (Throwable unsupported) {
            stats.surfacesDropped.increment();
            return;
        }
        int chunkX = chunk.getX();
        int chunkZ = chunk.getZ();
        try {
            executor.execute(() -> build(info, chunkX, chunkZ, snapshot));
        } catch (RejectedExecutionException rejected) {
            stats.surfacesDropped.increment();
        }
    }

    private void build(WorldInfo info, int chunkX, int chunkZ, ChunkSnapshot snapshot) {
        long started = System.nanoTime();
        try {
            MaskSettings settings = info.settings();
            int[] top = new int[256];
            int depth = settings.depthAllowance();
            int minY = settings.minY();
            int maxY = minY + settings.height() - 1;
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int surface = surfaceOf(snapshot, x, z, minY, maxY);
                    int limit = surface == MaskSettings.NONE ? MaskSettings.NONE : surface - depth;
                    top[(z << 4) | x] = limit < minY ? MaskSettings.NONE : limit;
                }
            }
            plugin.surfaces().seed(info, chunkX, chunkZ, new ChunkSurface(top, System.currentTimeMillis(), ChunkSurface.Origin.SNAPSHOT));
            stats.chunkNanos.add(System.nanoTime() - started);
        } catch (Throwable throwable) {
            plugin.getLogger().warning("Surface worker failed for chunk " + chunkX + "," + chunkZ + ": " + throwable);
        }
    }

    /**
     * Highest terrain block of one column, ignoring tree tops so a forest does
     * not push the mask line above the ground.
     */
    static int surfaceOf(ChunkSnapshot snapshot, int x, int z, int minY, int maxY) {
        int y = snapshot.getHighestBlockYAt(x, z);
        if (y > maxY) {
            y = maxY;
        }
        for (int skip = 0; skip <= MAX_DECORATION_SKIP; skip++) {
            if (y < minY) {
                return MaskSettings.NONE;
            }
            if (isSurfaceBlock(snapshot.getBlockType(x, y, z))) {
                return y;
            }
            y--;
        }
        return Math.min(y + 1, maxY);
    }

    private static boolean isSurfaceBlock(Material material) {
        if (material == Material.AIR || material == Material.CAVE_AIR || material == Material.VOID_AIR) {
            return false;
        }
        String name = material.name();
        if (name.endsWith("_LEAVES") || name.endsWith("_LOG") || name.endsWith("_WOOD")
                || name.endsWith("_STEM") || name.endsWith("_HYPHAE") || name.endsWith("_SAPLING")) {
            return false;
        }
        return material != Material.BAMBOO && material != Material.CACTUS
                && material != Material.SUGAR_CANE && material != Material.VINE
                && material != Material.TWISTING_VINES && material != Material.WEEPING_VINES;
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
