package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the masking math on a synthetic column: grass at y=64 above stone,
 * depth allowance 4, so everything at or below y=60 becomes filler and
 * everything above stays untouched.
 *
 * <p>Uses a plain {@link BaseChunk} double because the real palette classes
 * need a running PacketEvents platform to resolve block states.</p>
 */
class ChunkMaskerTest {

    private static final ClientVersion VERSION = ClientVersion.V_1_21_5;
    private static final int MIN_Y = -64;
    private static final int SECTIONS = 24;
    private static final int GRASS_Y = 64;
    private static final int MASK_TOP = 60;

    private static final int AIR = 0;
    private static final int STONE = 1;
    private static final int GRASS = 2;
    private static final int DEEPSLATE_FILLER = 8;
    private static final int STONE_FILLER = 9;

    private static final MaskSettings SETTINGS = new MaskSettings(
            VERSION, MIN_Y, SECTIONS * 16, 4, STONE_FILLER, DEEPSLATE_FILLER, 0, MaskSettings.NONE);

    private static final class TestChunk implements BaseChunk {
        private final int[] blocks = new int[16 * 16 * 16];
        private int nonAir;

        @Override
        public int getBlockId(int x, int y, int z) {
            return blocks[(y << 8) | (z << 4) | x];
        }

        @Override
        public void set(int x, int y, int z, int stateId) {
            int index = (y << 8) | (z << 4) | x;
            int previous = blocks[index];
            if (previous == AIR && stateId != AIR) {
                nonAir++;
            } else if (previous != AIR && stateId == AIR) {
                nonAir--;
            }
            blocks[index] = stateId;
        }

        @Override
        public void set(int x, int y, int z, WrappedBlockState state) {
            set(x, y, z, state.getGlobalId());
        }

        @Override
        public void set(ClientVersion version, int x, int y, int z, int stateId) {
            set(x, y, z, stateId);
        }

        @Override
        public boolean isEmpty() {
            return nonAir == 0;
        }

        @Override
        public WrappedBlockState get(ClientVersion version, int x, int y, int z) {
            return null;
        }
    }

    private static Column column() {
        BaseChunk[] sections = new BaseChunk[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            sections[i] = new TestChunk();
        }
        for (int section = 0; section < SECTIONS; section++) {
            int baseY = MIN_Y + section * 16;
            for (int y = 0; y < 16; y++) {
                int worldY = baseY + y;
                int state = worldY < GRASS_Y ? STONE : worldY == GRASS_Y ? GRASS : AIR;
                if (state == AIR) {
                    continue;
                }
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        sections[section].set(x, y, z, state);
                    }
                }
            }
        }
        return new Column(0, 0, true, sections, new TileEntity[0], new int[1024]);
    }

    private static ChunkSurface surface(Column column) {
        return ChunkMasker.buildSurface(column, SETTINGS, id -> id == STONE || id == GRASS);
    }

    @Test
    void findsTheSurfaceAndHidesFourBlocksLess() {
        ChunkSurface surface = surface(column());
        assertTrue(surface.hidesAnything());
        assertEquals(MASK_TOP, surface.topAt(0, 0));
        assertEquals(MASK_TOP, surface.topAt(15, 15));
    }

    @Test
    void replacesHiddenBlocksWithFiller() {
        Column source = column();
        ChunkSurface surface = surface(source);
        Column masked = ChunkMasker.apply(source, surface, SETTINGS, true);

        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[3].getBlockId(0, 0, 0)); // y = -48
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 0, 0));     // y = 48
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 12, 0));    // y = 60
    }

    @Test
    void keepsSurfaceBlocksAndAirAbove() {
        Column source = column();
        ChunkSurface surface = surface(source);
        Column masked = ChunkMasker.apply(source, surface, SETTINGS, true);

        assertEquals(STONE, masked.getChunks()[7].getBlockId(0, 13, 0)); // y = 61, untouched
        assertEquals(GRASS, masked.getChunks()[8].getBlockId(0, 0, 0));  // y = 64
        assertEquals(AIR, masked.getChunks()[8].getBlockId(0, 1, 0));    // y = 65
        assertEquals(AIR, masked.getChunks()[9].getBlockId(0, 0, 0));    // y = 80
    }

    @Test
    void switchesToLowerFillerBelowTheConfiguredY() {
        Column source = column();
        ChunkSurface surface = surface(source);
        Column masked = ChunkMasker.apply(source, surface, SETTINGS, true);

        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[1].getBlockId(5, 15, 5)); // y = -33
        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[3].getBlockId(5, 0, 5));  // y = -16
        assertEquals(STONE_FILLER, masked.getChunks()[4].getBlockId(5, 0, 5));     // y = 0
    }

    @Test
    void ignoresColumnsWithoutTerrain() {
        BaseChunk[] sections = new BaseChunk[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            sections[i] = new TestChunk();
        }
        Column empty = new Column(0, 0, true, sections, new TileEntity[0], new int[1024]);
        ChunkSurface surface = surface(empty);
        assertFalse(surface.hidesAnything());
        assertEquals(MaskSettings.NONE, surface.topAt(0, 0));
    }
}
