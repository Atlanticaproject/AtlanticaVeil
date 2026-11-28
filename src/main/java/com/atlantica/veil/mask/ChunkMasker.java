package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;

import java.util.ArrayList;
import java.util.List;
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

        BaseChunk copy(ClientVersion version, BaseChunk source);

        BaseChunk solid(ClientVersion version, int stateId, BaseChunk biomeSource);
    }

    public static final SectionAllocator DEFAULT_ALLOCATOR = new SectionAllocator() {
        @Override
        public BaseChunk create(ClientVersion version) {
            return new Chunk_v1_18(version);
        }

        @Override
        public BaseChunk copy(ClientVersion version, BaseChunk source) {
            Chunk_v1_18 copy = new Chunk_v1_18(version);
            if (source != null) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            copy.set(x, y, z, source.getBlockId(x, y, z));
                        }
                    }
                }
            }
            return copy;
        }

        @Override
        public BaseChunk solid(ClientVersion version, int stateId, BaseChunk biomeSource) {
            DataPalette palette = new DataPalette(new SingletonPalette(stateId), null, PaletteType.CHUNK);
            DataPalette biomes = biomeSource instanceof Chunk_v1_18 original
                    ? original.getBiomeData()
                    : null;
            return new Chunk_v1_18(version, 4096, 0, palette, biomes);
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
        int minY = settings.minY();
        int maxY = minY + settings.height() - 1;

        for (int index = 0; index < sections.length; index++) {
            int sectionMinY = minY + (index << 4);
            int sectionMaxY = sectionMinY + 15;
            if (sectionMinY > maxY) {
                break;
            }
            int clippedMax = Math.min(sectionMaxY, maxY);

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
                result[index] = allocator.solid(settings.version(), settings.fillerAt(sectionMinY), sections[index]);
                continue;
            }

            BaseChunk target = allocator.copy(settings.version(), sections[index]);
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int limit = surface.topAtLocal(x, z);
                    if (limit == MaskSettings.NONE || limit < sectionMinY) {
                        continue;
                    }
                    int last = Math.min(limit, clippedMax);
                    for (int y = sectionMinY; y <= last; y++) {
                        target.set(x, y - sectionMinY, z, settings.fillerAt(y));
                    }
                }
            }
            result[index] = target;
        }

        return with(column, result, filterTileEntities(column.getTileEntities(), surface, hideTileEntities));
    }

    private static Column with(Column original, BaseChunk[] chunks, TileEntity[] tileEntities) {
        int x = original.getX();
        int z = original.getZ();
        boolean full = original.isFullChunk();
        int[] biomes = original.getBiomeDataInts();
        byte[] biomeBytes = original.getBiomeDataBytes();
        if (original.hasHeightMaps()) {
            var heightmaps = original.getHeightMaps();
            if (biomes != null) {
                return new Column(x, z, full, chunks, tileEntities, heightmaps, biomes);
            }
            if (biomeBytes != null) {
                return new Column(x, z, full, chunks, tileEntities, heightmaps, biomeBytes);
            }
            return new Column(x, z, full, chunks, tileEntities, original.getHeightmaps());
        }
        if (biomes != null) {
            return new Column(x, z, full, chunks, tileEntities, biomes);
        }
        return new Column(x, z, full, chunks, tileEntities, biomeBytes);
    }
}
