package com.atlantica.veil.packet;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.mask.ChunkMasker;
import com.atlantica.veil.mask.ChunkSurface;
import com.atlantica.veil.mask.MaskSettings;
import com.atlantica.veil.world.WorldInfo;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.ProtocolPacketEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.logging.Level;

/**
 * Rewrites outbound chunk and block packets before they reach the socket.
 * Everything here must stay allocation light and thread safe: PacketEvents can
 * dispatch send events from netty threads.
 */
public final class VeilPacketListener implements PacketListener {

    private final AtlanticaVeil plugin;

    public VeilPacketListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        try {
            PacketTypeCommon type = event.getPacketType();
            if (type == PacketType.Play.Server.CHUNK_DATA) {
                chunk(event);
            } else if (type == PacketType.Play.Server.BLOCK_CHANGE) {
                block(event);
            } else if (type == PacketType.Play.Server.MULTI_BLOCK_CHANGE) {
                multiBlock(event);
            } else if (type == PacketType.Play.Server.BLOCK_ENTITY_DATA) {
                blockEntity(event);
            }
        } catch (Throwable throwable) {
            plugin.getLogger().log(Level.WARNING, "Failed to rewrite packet " + event.getPacketType(), throwable);
        }
    }

    private void chunk(PacketSendEvent event) {
        User user = event.getUser();
        WorldInfo info = world(user);
        if (info == null || !info.masked()) {
            return;
        }

        WrapperPlayServerChunkData wrapper = new WrapperPlayServerChunkData(event);
        Column column = wrapper.getColumn();
        if (column == null) {
            return;
        }

        ChunkSurface surface = plugin.surfaces().computeIfAbsent(info, column);
        if (!surface.hidesAnything()) {
            plugin.stats().chunksSkipped.increment();
            return;
        }

        long started = System.nanoTime();
        wrapper.setColumn(ChunkMasker.apply(column, surface, info.settings(), plugin.config().hideTileEntities()));
        event.markForReEncode(true);
        plugin.stats().chunksMasked.increment();
        plugin.stats().chunkNanos.add(System.nanoTime() - started);
    }

    private void block(PacketSendEvent event) {
        WrapperPlayServerBlockChange wrapper = new WrapperPlayServerBlockChange(event);
        Vector3i position = wrapper.getBlockPosition();
        MaskSettings settings = settingsFor(event, position);
        if (settings == null) {
            return;
        }
        wrapper.setBlockState(WrappedBlockState.getByGlobalId(settings.version(), settings.fillerAt(position.getY()), false));
        event.markForReEncode(true);
        plugin.stats().blockUpdates.increment();
    }

    private void multiBlock(PacketSendEvent event) {
        WrapperPlayServerMultiBlockChange wrapper = new WrapperPlayServerMultiBlockChange(event);
        boolean changed = false;
        for (WrapperPlayServerMultiBlockChange.EncodedBlock block : wrapper.getBlocks()) {
            Vector3i position = new Vector3i(block.getX(), block.getY(), block.getZ());
            MaskSettings settings = settingsFor(event, position);
            if (settings == null) {
                continue;
            }
            block.setBlockId(WrappedBlockState.getByGlobalId(settings.version(), settings.fillerAt(position.getY()), false).getGlobalId());
            changed = true;
        }
        if (changed) {
            event.markForReEncode(true);
            plugin.stats().multiBlockUpdates.increment();
        }
    }

    private void blockEntity(PacketSendEvent event) {
        WrapperPlayServerBlockEntityData wrapper = new WrapperPlayServerBlockEntityData(event);
        if (settingsFor(event, wrapper.getPosition()) == null) {
            return;
        }
        event.setCancelled(true);
        plugin.stats().blockEntities.increment();
    }

    /**
     * Returns the settings when the position must stay hidden for this user.
     */
    private MaskSettings settingsFor(ProtocolPacketEvent event, Vector3i position) {
        if (!plugin.config().rewriteBlockUpdates()) {
            return null;
        }
        User user = event.getUser();
        WorldInfo info = world(user);
        if (info == null || !info.masked()) {
            return null;
        }
        int limit = plugin.surfaces().topAt(info, position.getX(), position.getZ());
        if (limit == MaskSettings.NONE || position.getY() > limit) {
            return null;
        }
        if (plugin.reveals().isRevealed(user.getUUID(), position.getX(), position.getY(), position.getZ())) {
            return null;
        }
        return info.settings();
    }

    private WorldInfo world(User user) {
        Player player = Bukkit.getPlayer(user.getUUID());
        if (player == null) {
            return null;
        }
        return plugin.worlds().info(player.getWorld());
    }
}
