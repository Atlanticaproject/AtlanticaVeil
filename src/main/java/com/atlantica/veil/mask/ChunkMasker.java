package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * Rewrites a chunk column into the masked column that is sent to the client.
 *
 * <p>Pure function of {@code Column} -> {@code Column}: the input sections are
 * never mutated, because the same {@link Column} instance is shared with the
 * chunk cache and with the packets of other players.</p>
 *
 * <p>Every section that intersects the mask line is materialised. A null or
 * empty section below the line becomes solid filler instead of staying air,
 * which closes the "holes in the ground" defect of 1.1.0.</p>
 */
public final class ChunkMasker {

    private ChunkMasker() {
    }

    /**
     * Creates and copies sections. The real implementation produces compact
     * palette chunks; tests inject a plain implementation so the masking math
     * does not need the PacketEvents registry.
     */
    public interface SectionAllocator {
        BaseChunk create(ClientVersion version);

        default BaseChunk empty(ClientVersion version, BaseChunk biomeSource) {
            return create(version);
        }

        BaseChunk copy(ClientVersion version, BaseChunk source);

        default BaseChunk copy(ClientVersion version, BaseChunk source, BaseChunk biomeSource) {
            return copy(version, source);
        }

        /** Builds a section from 4096 states without mutating a foreign palette. */
        default BaseChunk filled(ClientVersion version, int[] states, BaseChunk biomeSource) {
            BaseChunk chunk = create(version);
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        chunk.set(x, y, z, states[(y << 8) | (z << 4) | x]);
                    }
                }
            }
            return chunk;
        }

        BaseChunk solid(ClientVersion version, int stateId, BaseChunk biomeSource);
    }

    public static final SectionAllocator DEFAULT_ALLOCATOR = new SectionAllocator() {
        @Override
        public BaseChunk create(ClientVersion version) {
            return SectionFactory.empty(version, null);
        }

        @Override
        public BaseChunk empty(ClientVersion version, BaseChunk biomeSource) {
            return SectionFactory.empty(version, biomeSource);
        }

        @Override
        public BaseChunk copy(ClientVersion version, BaseChunk source) {
            return SectionFactory.copy(version, source);
        }

        @Override
        public BaseChunk copy(ClientVersion version, BaseChunk source, BaseChunk biomeSource) {
            return SectionFactory.copy(version, source == null ? SectionFactory.empty(version, biomeSource) : source);
        }

        @Override
        public BaseChunk filled(ClientVersion version, int[] states, BaseChunk biomeSource) {
            return SectionFactory.filled(version, states, biomeSource);
        }

        @Override
        public BaseChunk solid(ClientVersion version, int stateId, BaseChunk biomeSource) {
            return SectionFactory.solid(version, stateId, biomeSource);
        }
    };

    public static ChunkSurface buildSurface(Column column, MaskSettings settings) {
        return buildSurface(column, settings, TerrainSurfaceClassifier::isTerrainSurfaceId);
    }

    /**
     * @param isSurface classifier for palette state ids; injectable so the
     *                  masking math can be tested without the PE registry
     */
    public static ChunkSurface buildSurface(Column column, MaskSettings settings, IntPredicate isSurface) {
        return SurfaceService.fromColumn(column, settings, 0L, isSurface);
    }

    /**
     * Drops tile entities that sit below the mask line. Runs per packet: the
     * list is small and belongs to the packet we are about to send.
     */
    public static TileEntity[] filterTileEntities(TileEntity[] tileEntities, ChunkSurface surface, boolean hideTileEntities) {
        if (!hideTileEntities || tileEntities.length == 0 || !surface.hidesAnything()) {
            return tileEntities;
        }
        List<TileEntity> kept = new ArrayList<>(tileEntities.length);
        for (TileEntity tileEntity : tileEntities) {
            int limit = surface.topAtLocal(tileEntity.getX() & 15, tileEntity.getZ() & 15);
            if (limit == MaskSettings.NONE || tileEntity.getY() > limit) {
                kept.add(tileEntity);
            }
        }
        return kept.toArray(new TileEntity[0]);
    }

    public static Column apply(Column column, ChunkSurface surface, MaskSettings settings, boolean hideTileEntities) {
        return apply(column, surface, settings, hideTileEntities, DEFAULT_ALLOCATOR);
    }

    public static Column apply(
            Column column,
            ChunkSurface surface,
            MaskSettings settings,
            boolean hideTileEntities,
            SectionAllocator allocator) {

        if (!surface.hidesAnything()) {
            return column;
        }

        BaseChunk[] sections = column.getChunks();
        BaseChunk[] result = sections.clone();
        BaseChunk biomeSource = firstSection(sections);
        int minY = settings.minY();
        int maxY = minY + settings.height() - 1;

        for (int index = 0; index < sections.length; index++) {
            int sectionMinY = minY + (index << 4);
            int sectionMaxY = sectionMinY + 15;
            if (sectionMinY > maxY) {
                break;
            }
            int clippedMax = Math.min(sectionMaxY, maxY);

            // A full chunk must carry one section per index; the packet writer
            // casts every entry and would throw on null. Air above the mask line
            // still needs a valid empty section.
            if (result[index] == null) {
                result[index] = allocator.empty(settings.version(), biomeSource);
            }

            boolean any = false;
            boolean full = true;
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int limit = surface.topAtLocal(x, z);
                    if (limit == MaskSettings.NONE || limit < sectionMinY) {
                        full = false;
                        continue;
                    }
                    any = true;
                    if (limit < clippedMax) {
                        full = false;
                    }
                }
            }
            if (!any) {
                continue;
            }

            if (full && settings.fillerAt(sectionMinY) == settings.fillerAt(clippedMax)) {
                result[index] = allocator.solid(settings.version(), settings.fillerAt(sectionMinY), biomeSource);
                continue;
            }

            int[] states = new int[4096];
            if (sections[index] != null) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            states[(y << 8) | (z << 4) | x] = sections[index].getBlockId(x, y, z);
                        }
                    }
                }
            }
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int limit = surface.topAtLocal(x, z);
                    if (limit == MaskSettings.NONE || limit < sectionMinY) {
                        continue;
                    }
                    int last = Math.min(limit, clippedMax);
                    for (int y = sectionMinY; y <= last; y++) {
                        states[((y - sectionMinY) << 8) | (z << 4) | x] = settings.fillerAt(y);
                    }
                }
            }
            result[index] = allocator.filled(settings.version(), states, biomeSource);
        }

        return with(column, result, filterTileEntities(column.getTileEntities(), surface, hideTileEntities));
    }

    private static BaseChunk firstSection(BaseChunk[] sections) {
        for (BaseChunk section : sections) {
            if (section != null) {
                return section;
            }
        }
        return null;
    }

    /**
     * Rebuilds the column without changing the biome/heightmap wire flags.
     *
     * <p>This was the join crash: taking {@code getBiomeDataInts()} from a
     * modern column returns a non-null default array, so the legacy
     * {@code Column(..., NBTCompound, int[])} constructor was used and set
     * {@code hasBiomeData = true}. The 1.18+ writer then appends a 256 byte
     * biome array that the client does not expect and decoding desynchronises.
     * Modern columns keep {@code hasBiomeData = false} and use the heightmap
     * map constructor.</p>
     */
    private static Column with(Column original, BaseChunk[] chunks, TileEntity[] tileEntities) {
        int x = original.getX();
        int z = original.getZ();
        boolean full = original.isFullChunk();
        if (original.hasHeightMaps()) {
            Map<com.github.retrooper.packetevents.protocol.world.chunk.HeightmapType, long[]> heightmaps =
                    original.getHeightmaps();
            return new Column(x, z, full, chunks, tileEntities, heightmaps);
        }
        if (original.hasBiomeData()) {
            byte[] biomeBytes = original.getBiomeDataBytes();
            if (biomeBytes != null) {
                return new Column(x, z, full, chunks, tileEntities, biomeBytes);
            }
            int[] biomes = original.getBiomeDataInts();
            if (biomes != null) {
                return new Column(x, z, full, chunks, tileEntities, biomes);
            }
        }
        return new Column(x, z, full, chunks, tileEntities);
    }
}
