package com.atlantica.veil.mask;

/**
 * Player independent result of masking one chunk: the highest hidden block of
 * every column plus the cache generation it was built for.
 *
 * <p>It holds no tile entities, so the same immutable object can be built from
 * a {@link org.bukkit.ChunkSnapshot} on a worker thread and reused for every
 * player and packet. A surface built for an older generation is rejected by
 * {@link SurfaceCache#seed}, which is what stops a slow worker from
 * resurrecting a cave that was just dug open.</p>
 */
public final class ChunkSurface {

    /** Where the surface came from; only used for diagnostics. */
    public enum Origin {
        /** Built from a chunk packet column on a netty thread. */
        PACKET,
        /** Built from a chunk snapshot on a worker thread. */
        SNAPSHOT,
        /** Fixed mask line (nether ceiling). */
        FIXED
    }

    private final int[] top;
    private final long builtAt;
    private final long generation;
    private final int minTop;
    private final Origin origin;

    public ChunkSurface(int[] top, long builtAt, long generation, Origin origin) {
        this.top = top;
        this.builtAt = builtAt;
        this.generation = generation;
        this.origin = origin;
        int min = MaskSettings.NONE;
        for (int value : top) {
            if (value == MaskSettings.NONE) {
                continue;
            }
            if (min == MaskSettings.NONE || value < min) {
                min = value;
            }
        }
        this.minTop = min;
    }

    public int topAt(int blockX, int blockZ) {
        return top[((blockZ & 15) << 4) | (blockX & 15)];
    }

    public int topAtLocal(int x, int z) {
        return top[(z << 4) | x];
    }

    public int[] top() {
        return top;
    }

    public boolean hidesAnything() {
        return minTop != MaskSettings.NONE;
    }

    public boolean hides(int blockX, int blockY, int blockZ) {
        int limit = topAt(blockX, blockZ);
        return limit != MaskSettings.NONE && blockY <= limit;
    }

    public long builtAt() {
        return builtAt;
    }

    public long generation() {
        return generation;
    }

    public Origin origin() {
        return origin;
    }
}
