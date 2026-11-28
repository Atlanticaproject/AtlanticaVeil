package com.atlantica.veil.world;

import com.atlantica.veil.mask.MaskSettings;

import java.util.UUID;

/**
 * Everything the packet layer needs to know about a world, resolved once.
 * Safe to read from any thread.
 */
public record WorldInfo(
        UUID id,
        String name,
        int minY,
        int height,
        boolean masked,
        MaskSettings settings
) {
}
