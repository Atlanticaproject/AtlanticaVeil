package com.atlantica.veil.packet;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.mask.ChunkMasker;
import com.atlantica.veil.mask.ChunkPacketValidator;
import com.atlantica.veil.mask.ChunkSurface;
import com.atlantica.veil.mask.MaskSettings;
import com.atlantica.veil.mask.SafeChunkFactory;
import com.atlantica.veil.mask.SurfaceCache;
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
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockAction;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockBreakAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateEntityNBT;

import java.util.logging.Level;

/**
 * Rewrites outbound packets before they reach the socket.
 *
 * <p>Everything here may run on a netty thread, so the listener never touches
 * the Bukkit world: the world comes from {@link com.atlantica.veil.session.SessionRegistry},
 * surfaces from a concurrent cache, and block columns are pure data. When the
 * answer is unknown the packet is cancelled instead of leaking: one missing
 * block update is cheap, one visible chest is not.</p>
 */
public final class VeilPacketListener implements PacketListener {

    private static final long FALLBACK_LOG_TTL_MILLIS = 60_000L;
    private static final int FALLBACK_LOG_REASONS = 32;

    private final AtlanticaVeil plugin;
    private final ReasonThrottle fallbackLogged = new ReasonThrottle(FALLBACK_LOG_TTL_MILLIS, FALLBACK_LOG_REASONS);

    private VeilPacketListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    public static VeilPacketListener create(AtlanticaVeil plugin) {
        return new VeilPacketListener(plugin);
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
            } else if (type == PacketType.Play.Server.BLOCK_ACTION) {
                blockAction(event);
            } else if (type == PacketType.Play.Server.BLOCK_BREAK_ANIMATION) {
                blockBreakAnimation(event);
            } else if (isEntityPacket(type)) {
                entity(event, type);
            }
        } catch (Throwable throwable) {
            plugin.getLogger().log(Level.WARNING, "Failed to rewrite packet " + event.getPacketType(), throwable);
            // A packet we could not inspect must not reach the client: dropping
            // one update is harmless, leaking a chest behind the mask is not.
            event.setCancelled(true);
        }
    }

    private void chunk(PacketSendEvent event) {
        User user = event.getUser();
        WorldInfo info = plugin.sessions().info(user.getUUID());
        if (info == null) {
            unknownSession(event, user, "chunk");
            event.setCancelled(true);
            return;
        }
        if (!info.masked()) {
            return;
        }

        WrapperPlayServerChunkData wrapper = new WrapperPlayServerChunkData(event);
        Column column = wrapper.getColumn();
        if (column == null) {
            return;
        }

        ChunkSurface surface = plugin.surfaces().computeFromColumn(info, column);
        if (!surface.hidesAnything()) {
            plugin.stats().chunksSkipped.increment();
            return;
        }

        long started = System.nanoTime();
        Column masked = ChunkMasker.apply(
                column, surface, info.settings(), plugin.config().hideTileEntities());

        ChunkPacketValidator.Result check = ChunkPacketValidator.validate(masked, info.settings());
        if (!check.valid()) {
            if (fallbackLogged.allow(check.summary(), System.currentTimeMillis())) {
                plugin.getLogger().log(Level.SEVERE, "Invalid masked chunk " + column.getX() + "," + column.getZ()
                        + " in " + info.name() + ": " + check.summary() + " - using "
                        + plugin.config().chunkFallback() + " fallback");
            }
            plugin.dirty().submit(info, column.getX(), column.getZ());
            plugin.stats().chunksFallback.increment();
            if ("original".equals(plugin.config().chunkFallback())) {
                wrapper.setColumn(column);
                event.markForReEncode(true);
                plugin.stats().chunksMasked.increment();
                return;
            }
            try {
                masked = SafeChunkFactory.solid(column, info.settings());
            } catch (Throwable throwable) {
                plugin.getLogger().log(Level.SEVERE, "Safe chunk fallback failed for "
                        + column.getX() + "," + column.getZ(), throwable);
                event.setCancelled(true);
                return;
            }
        }

        wrapper.setColumn(masked);
        event.markForReEncode(true);
        plugin.stats().chunksMasked.increment();
        plugin.stats().chunkNanos.add(System.nanoTime() - started);
    }

    private void block(PacketSendEvent event) {
        WrapperPlayServerBlockChange wrapper = new WrapperPlayServerBlockChange(event);
        Vector3i position = wrapper.getBlockPosition();
        BlockDecision decision = decisionFor(event, position);
        if (!decision.hidden()) {
            return;
        }
        if (decision.settings() == null) {
            event.setCancelled(true);
            return;
        }
        wrapper.setBlockState(WrappedBlockState.getByGlobalId(
                decision.settings().version(),
                decision.settings().fillerAt(position.getY()),
                false));
        event.markForReEncode(true);
        plugin.stats().blockUpdates.increment();
    }

    private void multiBlock(PacketSendEvent event) {
        WrapperPlayServerMultiBlockChange wrapper = new WrapperPlayServerMultiBlockChange(event);
        boolean rewritten = false;
        boolean cancel = false;
        for (WrapperPlayServerMultiBlockChange.EncodedBlock block : wrapper.getBlocks()) {
            Vector3i position = new Vector3i(block.getX(), block.getY(), block.getZ());
            BlockDecision decision = decisionFor(event, position);
            if (!decision.hidden()) {
                continue;
            }
            if (decision.settings() == null) {
                cancel = true;
                break;
            }
            block.setBlockId(WrappedBlockState.getByGlobalId(
                    decision.settings().version(),
                    decision.settings().fillerAt(position.getY()),
                    false).getGlobalId());
            rewritten = true;
        }
        if (cancel) {
            event.setCancelled(true);
            return;
        }
        if (rewritten) {
            event.markForReEncode(true);
            plugin.stats().multiBlockUpdates.increment();
        }
    }

    private void blockEntity(PacketSendEvent event) {
        WrapperPlayServerBlockEntityData wrapper = new WrapperPlayServerBlockEntityData(event);
        BlockDecision decision = decisionFor(event, wrapper.getPosition());
        if (!decision.hidden()) {
            return;
        }
        event.setCancelled(true);
        plugin.stats().blockEntities.increment();
    }

    private void blockAction(PacketSendEvent event) {
        WrapperPlayServerBlockAction wrapper = new WrapperPlayServerBlockAction(event);
        if (decisionFor(event, wrapper.getBlockPosition()).hidden()) {
            event.setCancelled(true);
            plugin.stats().blockEntities.increment();
        }
    }

    private void blockBreakAnimation(PacketSendEvent event) {
        WrapperPlayServerBlockBreakAnimation wrapper = new WrapperPlayServerBlockBreakAnimation(event);
        if (decisionFor(event, wrapper.getBlockPosition()).hidden()) {
            event.setCancelled(true);
        }
    }

    /**
     * Entity ids are filtered on netty with the same hidden set the tick thread
     * maintains. A cancelled spawn means the client never sees the entity, not
     * even for one tick.
     */
    private void entity(PacketSendEvent event, PacketTypeCommon type) {
        User user = event.getUser();
        if (plugin.sessions().get(user.getUUID()) == null) {
            unknownSession(event, user, "entity");
            event.setCancelled(true);
            return;
        }
        int entityId = entityId(event, type);
        if (entityId != -1 && plugin.visibility().packetHidden(user.getUUID(), entityId)) {
            event.setCancelled(true);
        }
    }

    private static boolean isEntityPacket(PacketTypeCommon type) {
        return type == PacketType.Play.Server.SPAWN_ENTITY
                || type == PacketType.Play.Server.SPAWN_PLAYER
                || type == PacketType.Play.Server.ENTITY_METADATA
                || type == PacketType.Play.Server.ENTITY_EQUIPMENT
                || type == PacketType.Play.Server.ENTITY_TELEPORT
                || type == PacketType.Play.Server.ENTITY_HEAD_LOOK
                || type == PacketType.Play.Server.ENTITY_VELOCITY
                || type == PacketType.Play.Server.ENTITY_EFFECT
                || type == PacketType.Play.Server.UPDATE_ENTITY_NBT;
    }

    private static int entityId(PacketSendEvent event, PacketTypeCommon type) {
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            return new WrapperPlayServerSpawnEntity(event).getEntityId();
        }
        if (type == PacketType.Play.Server.SPAWN_PLAYER) {
            return new WrapperPlayServerSpawnPlayer(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_METADATA) {
            return new WrapperPlayServerEntityMetadata(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            return new WrapperPlayServerEntityEquipment(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
            return new WrapperPlayServerEntityTeleport(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_HEAD_LOOK) {
            return new WrapperPlayServerEntityHeadLook(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_VELOCITY) {
            return new WrapperPlayServerEntityVelocity(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_EFFECT) {
            return new WrapperPlayServerEntityEffect(event).getEntityId();
        }
        if (type == PacketType.Play.Server.UPDATE_ENTITY_NBT) {
            return new WrapperPlayServerUpdateEntityNBT(event).getEntityId();
        }
        return -1;
    }

    /**
     * @return hidden=false to send as is; hidden=true with null settings means
     * fail closed (cancel the packet); hidden=true with settings means rewrite
     * the state to filler
     */
    private BlockDecision decisionFor(ProtocolPacketEvent event, Vector3i position) {
        if (!plugin.config().rewriteBlockUpdates()) {
            return BlockDecision.ALLOW;
        }
        User user = event.getUser();
        WorldInfo info = plugin.sessions().info(user.getUUID());
        if (info == null) {
            plugin.sessions().queue(user.getUUID());
            plugin.sessions().warnOnce(user.getUUID(), "No session for " + user.getUUID() + " on netty; block packets are being cancelled until registration");
            return BlockDecision.FAIL_CLOSED;
        }
        if (!info.masked()) {
            return BlockDecision.ALLOW;
        }

        int limit = plugin.surfaces().topAt(info, position.getX(), position.getZ());
        if (limit == SurfaceCache.UNKNOWN) {
            plugin.dirty().submit(info, position.getX() >> 4, position.getZ() >> 4);
            return BlockDecision.FAIL_CLOSED;
        }
        if (limit == MaskSettings.NONE || position.getY() > limit) {
            return BlockDecision.ALLOW;
        }
        if (plugin.reveals().isRevealed(user.getUUID(), position.getX(), position.getY(), position.getZ())) {
            return BlockDecision.ALLOW;
        }
        return new BlockDecision(true, info.settings());
    }

    private void unknownSession(PacketSendEvent event, User user, String kind) {
        plugin.sessions().queue(user.getUUID());
        plugin.sessions().warnOnce(user.getUUID(), "No session for " + user.getUUID() + " on netty; " + kind + " packets are cancelled until registration");
    }

    private record BlockDecision(boolean hidden, MaskSettings settings) {
        static final BlockDecision ALLOW = new BlockDecision(false, null);
        static final BlockDecision FAIL_CLOSED = new BlockDecision(true, null);
    }
}

