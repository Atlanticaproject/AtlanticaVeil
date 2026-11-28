package com.atlantica.veil.mask;

/**
 * Player independent result of masking one chunk: the highest hidden block of
 * every column.
 *
 * <p>It holds no tile entities, so the same object can be built from a
 * {@link org.bukkit.ChunkSnapshot} on a worker thread and then reused for every
 * player and every packet. Tile entity filtering happens when a packet is
 * rewritten, because that data belongs to the packet, not to the world.</p>
 */
public final class ChunkSurface {

    /** Where the surface came from; only used for diagnostics. */
    public enum Origin {
        /** Built from a chunk packet column on a netty thread. */
        PACKET,
        /** Built from a chunk snapshot on a worker thread. */
        SNAPSHOT,
        /** Built from the server heightmap on the world thread. */
        HEIGHTMAP
    }

    private final int[] top;
    private final long builtAt;
    private final int minTop;
    private final Origin origin;

    public ChunkSurface(int[] top, long builtAt, Origin origin) {
        this.top = top;
        this.builtAt = builtAt;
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

    public Origin origin() {
        return origin;
    }
}
