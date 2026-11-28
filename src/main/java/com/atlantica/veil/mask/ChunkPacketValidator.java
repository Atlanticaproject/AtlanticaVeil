package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.Palette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.SingletonPalette;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Structural check of a column right before it is written to the wire.
 *
 * <p>Runs on netty and only inspects the already decoded {@link Column}; no
 * Bukkit call is made. Any problem means the packet is not sent: the client
 * gets a plain solid column instead of a disconnect.</p>
 */
public final class ChunkPacketValidator {

    private ChunkPacketValidator() {
    }

    public record Result(List<String> problems) {
        public boolean valid() {
            return problems.isEmpty();
        }

        public String summary() {
            return String.join("; ", problems);
        }
    }

    public static Result validate(Column column, MaskSettings settings) {
        List<String> problems = new ArrayList<>();
        if (column == null) {
            problems.add("column is null");
            return new Result(List.copyOf(problems));
        }

        BaseChunk[] sections = column.getChunks();
        if (sections == null) {
            problems.add("sections are null");
            return new Result(List.copyOf(problems));
        }
        if (column.isFullChunk() && sections.length != settings.sections()) {
            problems.add("section count " + sections.length + " != " + settings.sections());
        }

        int maxY = settings.minY() + settings.height() - 1;
        for (int index = 0; index < sections.length; index++) {
            BaseChunk section = sections[index];
            if (section == null) {
                problems.add("section " + index + " is null");
                continue;
            }
            if (!(section instanceof Chunk_v1_18 chunk)) {
                problems.add("section " + index + " is not 1.18 format");
                continue;
            }
            if (chunk.getBlockCount() < 0 || chunk.getBlockCount() > 4096) {
                problems.add("section " + index + " blockCount " + chunk.getBlockCount());
            }
            if (chunk.getFluidCount() < 0 || chunk.getFluidCount() > 4096) {
                problems.add("section " + index + " fluidCount " + chunk.getFluidCount());
            }
            checkPalette(problems, index, "blocks", chunk.getChunkData(), settings, true);
            checkPalette(problems, index, "biomes", chunk.getBiomeData(), settings, false);
        }

        if (column.isFullChunk() && column.hasHeightMaps()) {
            Map<?, long[]> heightmaps = column.getHeightmaps();
            if (heightmaps == null || heightmaps.isEmpty()) {
                problems.add("heightmaps are empty");
            } else {
                for (Map.Entry<?, long[]> entry : heightmaps.entrySet()) {
                    long[] values = entry.getValue();
                    if (values == null || values.length < 36) {
                        problems.add("heightmap " + entry.getKey() + " length "
                                + (values == null ? "null" : values.length));
                    }
                }
            }
        }

        TileEntity[] tileEntities = column.getTileEntities();
        if (tileEntities != null) {
            for (TileEntity tileEntity : tileEntities) {
                if (tileEntity == null) {
                    problems.add("null tile entity");
                    continue;
                }
                if (tileEntity.getY() < settings.minY() || tileEntity.getY() > maxY) {
                    problems.add("tile entity y " + tileEntity.getY() + " outside world");
                }
            }
        }

        return new Result(List.copyOf(problems));
    }

    private static void checkPalette(
            List<String> problems,
            int index,
            String what,
            DataPalette palette,
            MaskSettings settings,
            boolean blockStates) {
        if (palette == null) {
            problems.add("section " + index + " " + what + " palette is null");
            return;
        }
        Palette entries = palette.palette;
        if (entries == null || entries.size() < 1) {
            problems.add("section " + index + " " + what + " palette is empty");
            return;
        }
        if (palette.storage != null) {
            int bits = palette.storage.getBitsPerEntry();
            if (bits < 1 || bits > 15 || palette.storage.getData() == null) {
                problems.add("section " + index + " " + what + " storage bits " + bits);
            }
        }
        if (blockStates && entries instanceof SingletonPalette) {
            int stateId = entries.idToState(0);
            try {
                WrappedBlockState state = WrappedBlockState.getByGlobalId(settings.version(), stateId, false);
                if (state.getGlobalId() != stateId) {
                    problems.add("section " + index + " " + what + " state id " + stateId);
                }
            } catch (Throwable throwable) {
                problems.add("section " + index + " " + what + " state id " + stateId + " is unknown");
            }
        }
    }
}
