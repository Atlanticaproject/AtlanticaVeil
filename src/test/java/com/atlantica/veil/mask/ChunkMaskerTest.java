package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Synthetic column: grass at y=64 above stone, depth allowance 4, so the mask
 * line is surface - depth - 1 = 59.
 */
class ChunkMaskerTest {

    private static final ClientVersion VERSION = ClientVersion.V_1_21_5;
    private static final int MIN_Y = -64;
    private static final int SECTIONS = 24;
    private static final int GRASS_Y = 64;
    private static final int MASK_TOP = 59;

    private static final int AIR = 0;
    private static final int STONE = 1;
    private static final int GRASS = 2;
    private static final int DEEPSLATE_FILLER = 8;
    private static final int STONE_FILLER = 9;

    private static final MaskSettings SETTINGS = new MaskSettings(
            VERSION, MIN_Y, SECTIONS * 16, 4, STONE_FILLER, DEEPSLATE_FILLER, 0, MaskSettings.NONE);

    private static final MaskSettings BOUNDARY = new MaskSettings(
            VERSION, MIN_Y, SECTIONS * 16, 4, STONE_FILLER, DEEPSLATE_FILLER, 56, MaskSettings.NONE);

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
        public void set(int x, int y, int z, com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState state) {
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
    }

    private static final ChunkMasker.SectionAllocator ALLOCATOR = new ChunkMasker.SectionAllocator() {
        @Override
        public BaseChunk create(ClientVersion version) {
            return new TestChunk();
        }

        @Override
        public BaseChunk copy(ClientVersion version, BaseChunk source) {
            TestChunk copy = new TestChunk();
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
            TestChunk solid = new TestChunk();
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        solid.set(x, y, z, stateId);
                    }
                }
            }
            return solid;
        }
    };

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

    private static ChunkSurface surface(Column column, MaskSettings settings) {
        return ChunkMasker.buildSurface(column, settings, id -> id == STONE || id == GRASS);
    }

    @Test
    void findsTheSurfaceAndHidesBelowIt() {
        ChunkSurface surface = surface(column(), SETTINGS);
        assertTrue(surface.hidesAnything());
        assertEquals(MASK_TOP, surface.topAt(0, 0));
        assertEquals(MASK_TOP, surface.topAt(15, 15));
    }

    @Test
    void replacesHiddenBlocksWithFiller() {
        Column source = column();
        Column masked = ChunkMasker.apply(source, surface(source, SETTINGS), SETTINGS, true, ALLOCATOR);

        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[3].getBlockId(0, 0, 0)); // y = -48
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 0, 0));     // y = 48
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 11, 0));    // y = 59
    }

    @Test
    void keepsSurfaceBlocksAndAirAbove() {
        Column source = column();
        Column masked = ChunkMasker.apply(source, surface(source, SETTINGS), SETTINGS, true, ALLOCATOR);

        assertEquals(STONE, masked.getChunks()[7].getBlockId(0, 12, 0)); // y = 60, untouched
        assertEquals(GRASS, masked.getChunks()[8].getBlockId(0, 0, 0));  // y = 64
        assertEquals(AIR, masked.getChunks()[8].getBlockId(0, 1, 0));    // y = 65
        assertEquals(AIR, masked.getChunks()[9].getBlockId(0, 0, 0));    // y = 80
    }

    @Test
    void switchesToLowerFillerBelowTheConfiguredY() {
        Column source = column();
        Column masked = ChunkMasker.apply(source, surface(source, SETTINGS), SETTINGS, true, ALLOCATOR);

        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[1].getBlockId(5, 15, 5)); // y = -33
        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[3].getBlockId(5, 0, 5));  // y = -16
        assertEquals(STONE_FILLER, masked.getChunks()[4].getBlockId(5, 0, 5));     // y = 0
    }

    @Test
    void boundarySectionIsFilledPerBlock() {
        Column source = column();
        Column masked = ChunkMasker.apply(source, surface(source, BOUNDARY), BOUNDARY, true, ALLOCATOR);

        // Section 7 covers 48..63 and crosses lower-y 56.
        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[7].getBlockId(0, 7, 0));  // y = 55
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 8, 0));     // y = 56
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 11, 0));    // y = 59
        assertEquals(STONE, masked.getChunks()[7].getBlockId(0, 12, 0));           // y = 60
    }

    @Test
    void ignoresColumnsWithoutTerrain() {
        BaseChunk[] sections = new BaseChunk[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            sections[i] = new TestChunk();
        }
        Column empty = new Column(0, 0, true, sections, new TileEntity[0], new int[1024]);
        ChunkSurface surface = surface(empty, SETTINGS);
        assertFalse(surface.hidesAnything());
        assertEquals(MaskSettings.NONE, surface.topAt(0, 0));
        assertSame(empty, ChunkMasker.apply(empty, surface, SETTINGS, true, ALLOCATOR));
    }

    @Test
    void materialisesMissingSections() {
        BaseChunk[] sections = new BaseChunk[SECTIONS];
        TestChunk grass = new TestChunk();
        grass.set(0, 0, 0, GRASS);
        sections[8] = grass; // y = 64

        Column sparse = new Column(0, 0, true, sections, new TileEntity[0], new int[1024]);
        ChunkSurface surface = surface(sparse, SETTINGS);
        assertEquals(MASK_TOP, surface.topAt(0, 0));

        Column masked = ChunkMasker.apply(sparse, surface, SETTINGS, true, ALLOCATOR);
        for (int index = 0; index < SECTIONS; index++) {
            assertNotNull(masked.getChunks()[index], "section " + index + " must be materialised");
        }
        assertNull(sparse.getChunks()[0], "source must not be modified");
        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[0].getBlockId(0, 0, 0)); // y = -64
        assertEquals(DEEPSLATE_FILLER, masked.getChunks()[3].getBlockId(0, 0, 0)); // y = -16
        assertEquals(STONE_FILLER, masked.getChunks()[4].getBlockId(0, 0, 0));     // y = 0
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 11, 0));    // y = 59
        assertEquals(AIR, masked.getChunks()[7].getBlockId(0, 12, 0));             // y = 60
        assertEquals(AIR, masked.getChunks()[23].getBlockId(0, 0, 0));             // y = 304
    }

    @Test
    void doesNotMutateTheInputColumn() {
        Column source = column();
        Column masked = ChunkMasker.apply(source, surface(source, SETTINGS), SETTINGS, true, ALLOCATOR);

        assertEquals(STONE, source.getChunks()[7].getBlockId(0, 0, 0));
        assertEquals(STONE_FILLER, masked.getChunks()[7].getBlockId(0, 0, 0));
        assertFalse(source.getChunks()[7] == masked.getChunks()[7]);
    }

    @Test
    void oceanKeepsWaterAndMasksTheSeabed() {
        int sand = 3;
        int water = 4;
        BaseChunk[] sections = new BaseChunk[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            sections[i] = new TestChunk();
        }
        for (int y = MIN_Y; y < 64; y++) {
            int state = y < 40 ? STONE : y == 40 ? sand : y <= 62 ? water : AIR;
            if (state == AIR) {
                continue;
            }
            int section = (y - MIN_Y) >> 4;
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    sections[section].set(x, y - (MIN_Y + section * 16), z, state);
                }
            }
        }
        Column ocean = new Column(0, 0, true, sections, new TileEntity[0], new int[1024]);
        ChunkSurface surface = ChunkMasker.buildSurface(ocean, SETTINGS, id -> id == STONE || id == sand);
        assertEquals(35, surface.topAt(0, 0));

        Column masked = ChunkMasker.apply(ocean, surface, SETTINGS, true, ALLOCATOR);
        assertEquals(STONE_FILLER, masked.getChunks()[6].getBlockId(0, 3, 0)); // y = 35
        assertEquals(sand, masked.getChunks()[6].getBlockId(0, 8, 0));         // y = 40, seabed stays
        assertEquals(water, masked.getChunks()[6].getBlockId(0, 9, 0));        // y = 41, water stays
        assertEquals(water, masked.getChunks()[7].getBlockId(0, 14, 0));       // y = 62
    }

    @Test
    void modernColumnKeepsHeightmapModeWithoutLegacyBiomeArray() {
        Column source = column();
        BaseChunk[] sections = source.getChunks();
        Column modern = new Column(0, 0, true, sections, new TileEntity[0],
                java.util.Map.of(com.github.retrooper.packetevents.protocol.world.chunk.HeightmapType.WORLD_SURFACE,
                        new long[36]));
        assertTrue(modern.hasHeightMaps());
        assertFalse(modern.hasBiomeData());

        Column masked = ChunkMasker.apply(modern, surface(modern, SETTINGS), SETTINGS, true, ALLOCATOR);
        assertTrue(masked.hasHeightMaps(), "heightmap map mode must survive masking");
        assertFalse(masked.hasBiomeData(), "1.18+ columns must not set the legacy biome flag");
        assertEquals(36, masked.getHeightmaps()
                .get(com.github.retrooper.packetevents.protocol.world.chunk.HeightmapType.WORLD_SURFACE).length);
    }

    @Test
    void legacyColumnKeepsItsBiomeArrayFlag() {
        Column source = column();
        assertTrue(source.hasBiomeData());
        Column masked = ChunkMasker.apply(source, surface(source, SETTINGS), SETTINGS, true, ALLOCATOR);
        assertTrue(masked.hasBiomeData(), "legacy columns keep their biome array");
        assertFalse(masked.hasHeightMaps());
    }

    private static final class FakeTile extends TileEntity {
        private final int x;
        private final int y;
        private final int z;

        private FakeTile(int x, int y, int z) {
            super(new com.github.retrooper.packetevents.protocol.nbt.NBTCompound());
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public int getX() {
            return x;
        }

        @Override
        public int getY() {
            return y;
        }

        @Override
        public int getZ() {
            return z;
        }
    }

    @Test
    void undergroundBaseIsFilledAndItsTileEntitiesDropped() {
        int chest = 5;
        int spawner = 6;
        Column source = column();
        BaseChunk sectionOne = source.getChunks()[5]; // y = 16..31
        for (int y = 20; y <= 30; y++) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    sectionOne.set(x, y - 16, z, AIR);
                }
            }
        }
        sectionOne.set(4, 25 - 16, 4, chest);
        sectionOne.set(8, 26 - 16, 8, spawner);

        TileEntity buried = new FakeTile(4, 25, 4);
        TileEntity above = new FakeTile(0, 70, 0);

        Column base = new Column(0, 0, true, source.getChunks(),
                new TileEntity[]{buried, above}, new int[1024]);
        Column masked = ChunkMasker.apply(base, surface(base, SETTINGS), SETTINGS, true, ALLOCATOR);

        assertEquals(STONE_FILLER, masked.getChunks()[5].getBlockId(4, 9, 4));  // y = 25
        assertEquals(STONE_FILLER, masked.getChunks()[5].getBlockId(8, 10, 8)); // y = 26
        assertEquals(1, masked.getTileEntities().length);
        assertEquals(70, masked.getTileEntities()[0].getY());
    }
}
