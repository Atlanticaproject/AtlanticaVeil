package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.HeightmapType;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkPacketValidatorTest {

    private static final ClientVersion VERSION = ClientVersion.V_1_21_5;
    private static final int SECTIONS = 24;
    private static final MaskSettings SETTINGS =
            new MaskSettings(VERSION, -64, SECTIONS * 16, 0, 9, 8, 0, MaskSettings.NONE);

    @BeforeAll
    static void installPacketEvents() {
        TestPacketEvents.install();
    }

    private static int stone() {
        return WrappedBlockState.getByString(VERSION, "minecraft:stone").getGlobalId();
    }

    private static BaseChunk[] solidSections() {
        BaseChunk[] sections = new BaseChunk[SECTIONS];
        for (int index = 0; index < SECTIONS; index++) {
            sections[index] = SectionFactory.solid(VERSION, stone(), null);
        }
        return sections;
    }

    private static Map<HeightmapType, long[]> heightmaps() {
        Map<HeightmapType, long[]> map = new LinkedHashMap<>();
        map.put(HeightmapType.WORLD_SURFACE, new long[36]);
        map.put(HeightmapType.OCEAN_FLOOR, new long[36]);
        return map;
    }

    private static Column valid() {
        return new Column(0, 0, true, solidSections(), new TileEntity[0], heightmaps());
    }

    @Test
    void acceptsAValidModernColumn() {
        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(valid(), SETTINGS);
        assertTrue(result.valid(), result.summary());
    }

    @Test
    void rejectsNullSections() {
        BaseChunk[] sections = solidSections();
        sections[0] = null;
        Column column = new Column(0, 0, true, sections, new TileEntity[0], heightmaps());

        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(column, SETTINGS);
        assertFalse(result.valid());
        assertTrue(result.summary().contains("section 0 is null"));
    }

    @Test
    void rejectsWrongSectionCountForAFullChunk() {
        BaseChunk[] sections = new BaseChunk[10];
        System.arraycopy(solidSections(), 0, sections, 0, sections.length);
        Column column = new Column(0, 0, true, sections, new TileEntity[0], heightmaps());

        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(column, SETTINGS);
        assertFalse(result.valid());
        assertTrue(result.summary().contains("section count 10"));
    }

    @Test
    void rejectsMissingHeightmaps() {
        Column column = new Column(0, 0, true, solidSections(), new TileEntity[0], Map.of());
        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(column, SETTINGS);
        assertFalse(result.valid());
        assertTrue(result.summary().contains("heightmaps are empty"));
    }

    @Test
    void rejectsTileEntityOutsideTheWorld() {
        FakeTile tile = new FakeTile(0, 500, 0);
        Column column = new Column(0, 0, true, solidSections(), new TileEntity[]{tile}, heightmaps());
        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(column, SETTINGS);
        assertFalse(result.valid());
        assertTrue(result.summary().contains("outside world"));
    }

    @Test
    void rejectsUnknownBlockStateId() {
        DataPalette palette = new DataPalette(new SingletonPalette(2_000_000), null, PaletteType.CHUNK);
        BaseChunk[] sections = solidSections();
        sections[3] = new Chunk_v1_18(VERSION, 4096, 0, palette, PaletteType.BIOME.create());
        Column column = new Column(0, 0, true, sections, new TileEntity[0], heightmaps());

        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(column, SETTINGS);
        assertFalse(result.valid());
        assertTrue(result.summary().contains("state id"));
    }

    @Test
    void rejectsImpossibleBlockCount() {
        DataPalette palette = new DataPalette(new SingletonPalette(stone()), null, PaletteType.CHUNK);
        BaseChunk[] sections = solidSections();
        sections[2] = new Chunk_v1_18(VERSION, 5000, 0, palette, PaletteType.BIOME.create());
        Column column = new Column(0, 0, true, sections, new TileEntity[0], heightmaps());

        ChunkPacketValidator.Result result = ChunkPacketValidator.validate(column, SETTINGS);
        assertFalse(result.valid());
        assertTrue(result.summary().contains("blockCount"));
    }

    @Test
    void safeFallbackIsValidAndSolid() {
        Column original = valid();
        Column safe = SafeChunkFactory.solid(original, SETTINGS);

        assertTrue(ChunkPacketValidator.validate(safe, SETTINGS).valid());
        assertEquals(SECTIONS, safe.getChunks().length);
        assertEquals(0, safe.getTileEntities().length);
        assertTrue(safe.hasHeightMaps());
        assertFalse(safe.hasBiomeData());
        for (BaseChunk section : safe.getChunks()) {
            assertNotNull(section);
            assertEquals(4096, ((Chunk_v1_18) section).getBlockCount());
        }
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
}
