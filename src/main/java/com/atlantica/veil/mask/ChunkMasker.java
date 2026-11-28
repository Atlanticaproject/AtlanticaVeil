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
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Computes the hidden line of a chunk and rewrites it.
 *
 * <p>Sections that are hidden completely collapse into a singleton palette
 * section (one object, no block data on the wire), which keeps both CPU time
 * and bandwidth low: a typical chunk only has two or three sections that need
 * per-block edits.</p>
 */
public final class ChunkMasker {

    private ChunkMasker() {
    }

    public static ChunkSurface buildSurface(Column column, MaskSettings settings) {
        return buildSurface(column, settings, BlockClassifier::isSurface);
    }

    /**
     * @param isSurface classifier for palette state ids; injectable so the
     *                  masking math can be tested without the PE registry
     */
    public static ChunkSurface buildSurface(Column column, MaskSettings settings, IntPredicate isSurface) {
        int[] top = new int[256];

        if (settings.fixed()) {
            Arrays.fill(top, settings.fixedTopY());
        } else {
            BaseChunk[] sections = column.getChunks();
            int minY = settings.minY();
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int surface = MaskSettings.NONE;
                    for (int i = sections.length - 1; i >= 0 && surface == MaskSettings.NONE; i--) {
                        BaseChunk section = sections[i];
                        if (section == null || section.isEmpty()) {
                            continue;
                        }
                        int baseY = minY + (i << 4);
                        for (int y = 15; y >= 0; y--) {
                            if (isSurface.test(section.getBlockId(x, y, z))) {
                                surface = baseY + y;
                                break;
                            }
                        }
                    }
                    top[(z << 4) | x] = surface == MaskSettings.NONE
                            ? MaskSettings.NONE
                            : surface - settings.depthAllowance();
                }
            }
        }

        for (int i = 0; i < top.length; i++) {
            if (top[i] < settings.minY()) {
                top[i] = MaskSettings.NONE;
            }
        }

        return new ChunkSurface(top, System.currentTimeMillis(), ChunkSurface.Origin.PACKET);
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
        if (!surface.hidesAnything()) {
            return column;
        }

        BaseChunk[] sections = column.getChunks();
        BaseChunk[] result = sections.clone();
        int minY = settings.minY();

        for (int index = 0; index < sections.length; index++) {
            BaseChunk section = sections[index];
            if (section == null) {
                continue;
            }
            int sectionMinY = minY + (index << 4);
            int sectionMaxY = sectionMinY + 15;

            int maxTop = MaskSettings.NONE;
            for (int columnIndex = 0; columnIndex < 256; columnIndex++) {
                int limit = surface.topAtLocal(columnIndex & 15, columnIndex >> 4);
                if (limit == MaskSettings.NONE || limit < sectionMinY) {
                    continue;
                }
                int local = Math.min(limit, sectionMaxY);
                if (local > maxTop) {
                    maxTop = local;
                }
            }
            if (maxTop == MaskSettings.NONE) {
                continue;
            }

            if (maxTop >= sectionMaxY && section instanceof Chunk_v1_18 original) {
                result[index] = solid(original, settings.fillerAt(sectionMinY + 8), settings.version());
                continue;
            }

            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int limit = surface.topAtLocal(x, z);
                    if (limit == MaskSettings.NONE || limit < sectionMinY) {
                        continue;
                    }
                    int last = Math.min(limit, sectionMaxY);
                    for (int y = sectionMinY; y <= last; y++) {
                        section.set(x, y - sectionMinY, z, settings.fillerAt(y));
                    }
                }
            }
        }

        return with(column, result, filterTileEntities(column.getTileEntities(), surface, hideTileEntities));
    }

    private static Chunk_v1_18 solid(Chunk_v1_18 original, int stateId, ClientVersion version) {
        DataPalette palette = new DataPalette(new SingletonPalette(stateId), null, PaletteType.CHUNK);
        return new Chunk_v1_18(version, 4096, 0, palette, original.getBiomeData());
    }

    private static Column with(Column original, BaseChunk[] chunks, TileEntity[] tileEntities) {
        if (original.hasHeightMaps()) {
            return new Column(original.getX(), original.getZ(), original.isFullChunk(), chunks, tileEntities, original.getHeightmaps());
        }
        int[] biomes = original.getBiomeDataInts();
        if (biomes != null) {
            return new Column(original.getX(), original.getZ(), original.isFullChunk(), chunks, tileEntities, biomes);
        }
        return new Column(original.getX(), original.getZ(), original.isFullChunk(), chunks, tileEntities, original.getBiomeDataBytes());
    }
}
