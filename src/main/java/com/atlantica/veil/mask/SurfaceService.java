package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;

import java.util.function.IntPredicate;

/**
 * The one and only place a {@link ChunkSurface} is built.
 *
 * <p>Both the async warmer (chunk snapshot) and the packet path (chunk column)
 * run this same scan, so the mask line cannot disagree between the two. The
 * scan is top-down, ignores decoration and fluids, and never invents a surface:
 * a column without solid ground is {@link MaskSettings#NONE}.</p>
 */
public final class SurfaceService {

    /** Receives the mask line of every column. */
    public interface Sink {
        void column(int x, int z, int maskTop);
    }

    private SurfaceService() {
    }

    /**
     * Mask line for one column: everything at or below it is hidden.
     */
    public static int maskTop(int surfaceY, int depthAllowance, int minY) {
        if (surfaceY == MaskSettings.NONE) {
            return MaskSettings.NONE;
        }
        int limit = surfaceY - depthAllowance - 1;
        return limit < minY ? MaskSettings.NONE : limit;
    }

    public static ChunkSurface fromColumn(Column column, MaskSettings settings, long generation) {
        return fromColumn(column, settings, generation, TerrainSurfaceClassifier::isTerrainSurfaceId);
    }

    public static ChunkSurface fromColumn(Column column, MaskSettings settings, long generation, IntPredicate isSurface) {
        if (settings.fixed()) {
            return fixed(settings, generation);
        }
        BaseChunk[] sections = column.getChunks();
        int minY = settings.minY();
        int maxY = minY + settings.height() - 1;
        int[] top = new int[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int surface = scanColumn(sections, x, z, minY, maxY, isSurface);
                top[(z << 4) | x] = maskTop(surface, settings.depthAllowance(), minY);
            }
        }
        return new ChunkSurface(top, System.currentTimeMillis(), generation, ChunkSurface.Origin.PACKET);
    }

    public static ChunkSurface fromSnapshot(ChunkSnapshot snapshot, MaskSettings settings, long generation) {
        if (settings.fixed()) {
            return fixed(settings, generation);
        }
        int minY = settings.minY();
        int maxY = minY + settings.height() - 1;
        int[] top = new int[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int surface = scanSnapshot(snapshot, x, z, minY, maxY);
                top[(z << 4) | x] = maskTop(surface, settings.depthAllowance(), minY);
            }
        }
        return new ChunkSurface(top, System.currentTimeMillis(), generation, ChunkSurface.Origin.SNAPSHOT);
    }

    public static ChunkSurface fixed(MaskSettings settings, long generation) {
        int[] top = new int[256];
        java.util.Arrays.fill(top, settings.fixedTopY());
        return new ChunkSurface(top, System.currentTimeMillis(), generation, ChunkSurface.Origin.FIXED);
    }

    /**
     * Snapshot path. Scans down to minY; water, ice, kelp and other decoration
     * are rejected by the classifier, so the first terrain block is the seabed
     * under an ocean and the ground under a forest.
     */
    static int scanSnapshot(ChunkSnapshot snapshot, int x, int z, int minY, int maxY) {
        int start = maxY;
        try {
            // WORLD_SURFACE is only an upper bound: it may be water or a leaf,
            // so every block from here down is still validated by the classifier.
            start = Math.min(maxY, snapshot.getHighestBlockYAt(x, z));
        } catch (Throwable ignored) {
            // fall back to a full scan
        }
        for (int y = start; y >= minY; y--) {
            Material material = snapshot.getBlockType(x, y, z);
            if (TerrainSurfaceClassifier.isTerrainSurface(material)) {
                return y;
            }
        }
        return MaskSettings.NONE;
    }

    /**
     * Netty path. Only reads the packet column, skipping empty sections, so the
     * cost is O(sections * 256) and never touches a Bukkit world.
     */
    static int scanColumn(BaseChunk[] sections, int x, int z, int minY, int maxY, IntPredicate isSurface) {
        for (int index = sections.length - 1; index >= 0; index--) {
            BaseChunk section = sections[index];
            if (section == null || section.isEmpty()) {
                continue;
            }
            int baseY = minY + (index << 4);
            if (baseY > maxY) {
                continue;
            }
            int start = Math.min(15, maxY - baseY);
            for (int y = start; y >= 0; y--) {
                int worldY = baseY + y;
                if (worldY < minY) {
                    break;
                }
                if (isSurface.test(section.getBlockId(x, y, z))) {
                    return worldY;
                }
            }
        }
        return MaskSettings.NONE;
    }
}
