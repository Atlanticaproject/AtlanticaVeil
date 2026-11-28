package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

/**
 * Builds wire-valid 1.18+ chunk sections.
 *
 * <p>The client decodes a section as {@code blockCount, fluidCount, palette,
 * biome palette}. A single wrong count or offset desynchronises the whole
 * chunk packet, so every section is created with explicit counters instead of
 * mutating a palette that belongs to another packet.</p>
 *
 * <p>{@link Chunk_v1_18#set} reads the previous state through
 * {@code DataPalette.getAndSet}, which returns the new state for a singleton
 * palette. Counters are therefore always recomputed from the final states.</p>
 */
public final class SectionFactory {

    /** Air state id in every supported version. */
    private static final int AIR = 0;
    /** Plains; only used when no source biome palette exists (tests, envelopes). */
    private static final int DEFAULT_BIOME = 1;

    private SectionFactory() {
    }

    /** Air section with the biome palette of {@code biomeSource}. */
    public static BaseChunk empty(ClientVersion version, BaseChunk biomeSource) {
        DataPalette chunkData = new DataPalette(new SingletonPalette(AIR), null, PaletteType.CHUNK);
        return new Chunk_v1_18(version, 0, 0, chunkData, biomes(biomeSource));
    }

    /** One filler state in all 4096 positions. */
    public static BaseChunk solid(ClientVersion version, int stateId, BaseChunk biomeSource) {
        WrappedBlockState state = state(version, stateId);
        DataPalette chunkData = new DataPalette(new SingletonPalette(stateId), null, PaletteType.CHUNK);
        return new Chunk_v1_18(version, 4096, isFluid(state) ? 4096 : 0, chunkData, biomes(biomeSource));
    }

    /**
     * Section from 4096 block state ids, index {@code y * 256 + z * 16 + x}.
     */
    public static BaseChunk filled(ClientVersion version, int[] states, BaseChunk biomeSource) {
        if (states == null || states.length != 4096) {
            throw new IllegalArgumentException("a chunk section needs exactly 4096 states");
        }
        Chunk_v1_18 section = new Chunk_v1_18(version);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                int row = (y << 8) | (z << 4);
                for (int x = 0; x < 16; x++) {
                    section.set(x, y, z, states[row | x]);
                }
            }
        }
        Counts counts = counts(version, states);
        section.setBlockCount(counts.blocks());
        section.setFluidCount(counts.fluids());
        return section;
    }

    /** Reads a foreign section into a fresh one without touching its palette. */
    public static BaseChunk copy(ClientVersion version, BaseChunk source) {
        if (source == null) {
            return empty(version, null);
        }
        int[] states = new int[4096];
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    states[(y << 8) | (z << 4) | x] = source.getBlockId(x, y, z);
                }
            }
        }
        return filled(version, states, source);
    }

    public static DataPalette biomes(BaseChunk source) {
        if (source instanceof Chunk_v1_18 chunk) {
            DataPalette palette = chunk.getBiomeData();
            if (palette != null && palette.palette.size() > 0) {
                return palette;
            }
        }
        return new DataPalette(new SingletonPalette(DEFAULT_BIOME), null, PaletteType.BIOME);
    }

    public static WrappedBlockState state(ClientVersion version, int stateId) {
        WrappedBlockState state = WrappedBlockState.getByGlobalId(version, stateId, false);
        if (state.getGlobalId() != stateId) {
            throw new IllegalArgumentException("state id " + stateId + " is not valid for " + version);
        }
        return state;
    }

    private static Counts counts(ClientVersion version, int[] states) {
        int blocks = 0;
        int fluids = 0;
        for (int stateId : states) {
            WrappedBlockState state = WrappedBlockState.getByGlobalId(version, stateId, false);
            if (!state.getType().isAir()) {
                blocks++;
            }
            if (isFluid(state)) {
                fluids++;
            }
        }
        return new Counts(blocks, fluids);
    }

    private static boolean isFluid(WrappedBlockState state) {
        String name = state.getType().getName().toUpperCase();
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(colon + 1);
        }
        return name.equals("WATER") || name.equals("LAVA") || name.equals("BUBBLE_COLUMN");
    }

    private record Counts(int blocks, int fluids) {
    }
}
