package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;

/**
 * Last-resort column used when masking produced something the client cannot
 * decode. A fully solid chunk costs one bad frame; a disconnect costs the
 * session, so the solid column is always preferred.
 */
public final class SafeChunkFactory {

    private SafeChunkFactory() {
    }

    public static Column solid(Column original, MaskSettings settings) {
        BaseChunk biomeSource = biomeSource(original);
        BaseChunk[] chunks = new BaseChunk[settings.sections()];
        int minY = settings.minY();
        for (int index = 0; index < chunks.length; index++) {
            int sectionMinY = minY + (index << 4);
            chunks[index] = SectionFactory.solid(settings.version(), settings.fillerAt(sectionMinY), biomeSource);
        }

        TileEntity[] noTileEntities = new TileEntity[0];
        int x = original == null ? 0 : original.getX();
        int z = original == null ? 0 : original.getZ();
        if (original != null && original.hasHeightMaps()) {
            return new Column(x, z, true, chunks, noTileEntities, original.getHeightmaps());
        }
        return new Column(x, z, true, chunks, noTileEntities);
    }

    private static BaseChunk biomeSource(Column original) {
        if (original != null && original.getChunks() != null) {
            for (BaseChunk section : original.getChunks()) {
                if (section != null) {
                    return section;
                }
            }
        }
        return null;
    }
}
