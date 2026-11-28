package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;

/**
 * Player independent result of masking one chunk: the highest hidden block of
 * every column plus the tile entities that survive filtering.
 */
public final class ChunkSurface {

    private final int[] top;
    private final TileEntity[] tileEntities;
    private final long builtAt;
    private final int minTop;

    public ChunkSurface(int[] top, TileEntity[] tileEntities, long builtAt) {
        this.top = top;
        this.tileEntities = tileEntities;
        this.builtAt = builtAt;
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

    public boolean hidesAnything() {
        return minTop != MaskSettings.NONE;
    }

    public boolean hides(int blockX, int blockY, int blockZ) {
        int limit = topAt(blockX, blockZ);
        return limit != MaskSettings.NONE && blockY <= limit;
    }

    public TileEntity[] tileEntities() {
        return tileEntities;
    }

    public long builtAt() {
        return builtAt;
    }
}
