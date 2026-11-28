package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.stream.NetStreamInput;
import com.github.retrooper.packetevents.protocol.stream.NetStreamOutput;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionFactoryTest {

    private static final ClientVersion VERSION = ClientVersion.V_1_21_5;

    @BeforeAll
    static void installPacketEvents() {
        TestPacketEvents.install();
    }

    private static int stone() {
        return WrappedBlockState.getByString(VERSION, "minecraft:stone").getGlobalId();
    }

    @Test
    void solidSectionHasFourThousandNinetySixBlocksAndNoFluid() {
        Chunk_v1_18 section = (Chunk_v1_18) SectionFactory.solid(VERSION, stone(), null);

        assertEquals(4096, section.getBlockCount());
        assertEquals(0, section.getFluidCount());
        assertEquals(stone(), section.getBlockId(0, 0, 0));
        assertEquals(stone(), section.getBlockId(15, 15, 15));
        assertInstanceOf(SingletonPalette.class, section.getChunkData().palette);
        assertFalse(section.isEmpty());
    }

    @Test
    void waterFillerCountsAsFluid() {
        int water = WrappedBlockState.getDefaultState(VERSION, StateTypes.WATER).getGlobalId();
        Chunk_v1_18 section = (Chunk_v1_18) SectionFactory.solid(VERSION, water, null);

        assertEquals(4096, section.getBlockCount());
        assertEquals(4096, section.getFluidCount());
    }

    @Test
    void emptySectionIsAirWithZeroCount() {
        Chunk_v1_18 section = (Chunk_v1_18) SectionFactory.empty(VERSION, null);

        assertEquals(0, section.getBlockCount());
        assertEquals(0, section.getFluidCount());
        assertTrue(section.isEmpty());
        assertEquals(0, section.getBlockId(3, 4, 5));
        assertInstanceOf(SingletonPalette.class, section.getChunkData().palette);
    }

    @Test
    void filledSectionCountsOnlyNonAirStates() {
        int[] states = new int[4096];
        states[0] = stone();
        states[4095] = stone();

        Chunk_v1_18 section = (Chunk_v1_18) SectionFactory.filled(VERSION, states, null);

        assertEquals(2, section.getBlockCount());
        assertEquals(stone(), section.getBlockId(0, 0, 0));
        assertEquals(0, section.getBlockId(1, 0, 0));
        assertEquals(stone(), section.getBlockId(15, 15, 15));
    }

    @Test
    void rejectsUnknownStateIds() {
        assertThrows(IllegalArgumentException.class, () -> SectionFactory.solid(VERSION, 2_000_000, null));
    }

    @Test
    void copyKeepsEveryBlockId() {
        BaseChunk source = SectionFactory.filled(VERSION, states(), null);
        Chunk_v1_18 copy = (Chunk_v1_18) SectionFactory.copy(VERSION, source);

        assertEquals(source.getBlockId(1, 2, 3), copy.getBlockId(1, 2, 3));
        assertEquals(source.getBlockId(15, 15, 15), copy.getBlockId(15, 15, 15));
        assertEquals(2, copy.getBlockCount());
    }

    private static int[] states() {
        int[] states = new int[4096];
        states[(2 << 8) | (3 << 4) | 1] = stone();
        states[(15 << 8) | (15 << 4) | 15] = stone();
        return states;
    }

    @Test
    void biomePaletteIsNonNull() {
        Chunk_v1_18 section = (Chunk_v1_18) SectionFactory.empty(VERSION, null);
        assertEquals(PaletteType.BIOME, section.getBiomeData().paletteType);
    }

    @Test
    void sectionsRoundTripThroughTheModernWireFormat() throws Exception {
        ClientVersion version = ClientVersion.V_26_1;
        int stone = WrappedBlockState.getDefaultState(version, StateTypes.STONE).getGlobalId();

        Chunk_v1_18 solid = (Chunk_v1_18) roundTrip(version,
                SectionFactory.solid(version, stone, null));
        assertEquals(4096, solid.getBlockCount());
        assertEquals(0, solid.getFluidCount());
        assertEquals(stone, solid.getBlockId(7, 8, 9));

        Chunk_v1_18 empty = (Chunk_v1_18) roundTrip(version,
                SectionFactory.empty(version, null));
        assertEquals(0, empty.getBlockCount());
        assertTrue(empty.isEmpty());

        int[] states = new int[4096];
        states[0] = stone;
        states[4095] = stone;
        Chunk_v1_18 filled = (Chunk_v1_18) roundTrip(version,
                SectionFactory.filled(version, states, null));
        assertEquals(2, filled.getBlockCount());
        assertEquals(stone, filled.getBlockId(15, 15, 15));
    }

    private static BaseChunk roundTrip(ClientVersion version, BaseChunk chunk) throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new NetStreamOutput(bytes)) {
            Chunk_v1_18.write(out, (Chunk_v1_18) chunk, false, true);
        }
        try (var in = new NetStreamInput(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            Chunk_v1_18 result = Chunk_v1_18.read(version, in, false, true);
            assertEquals(0, in.available());
            return result;
        }
    }
}

