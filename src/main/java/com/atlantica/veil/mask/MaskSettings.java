package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;

/**
 * Per-world, pre-resolved settings used by the (allocation-free) masking code.
 * {@code fixedTopY != Integer.MIN_VALUE} means "ignore the terrain surface and
 * mask everything at or below this Y" (nether).
 */
public record MaskSettings(
        ClientVersion version,
        int minY,
        int height,
        int depthAllowance,
        int fillerUpper,
        int fillerLower,
        int fillerLowerY,
        int fixedTopY
) {

    public static final int NONE = Integer.MIN_VALUE;

    public int fillerAt(int y) {
        return y >= fillerLowerY ? fillerUpper : fillerLower;
    }

    public boolean fixed() {
        return fixedTopY != NONE;
    }

    public int sections() {
        return height >> 4;
    }
}
