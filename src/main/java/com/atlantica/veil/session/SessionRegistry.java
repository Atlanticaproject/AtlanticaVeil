package com.atlantica.veil.session;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.world.WorldInfo;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Immutable UUID -> world snapshot used by the packet layer.
 *
 * <p>PacketEvents dispatches send events on netty threads. Calling
 * {@code Bukkit.getPlayer(...).getWorld()} there is unsafe under Leaf parallel
 * world ticking and Folia, so the netty path only reads this registry. Unknown
 * sessions fail closed and are queued for registration, which is retried on the
 * player's own entity scheduler: the global region thread never reads a world.</p>
 */
public final class SessionRegistry {

    /** A packet storm from a client without a session must not grow this queue. */
    private static final int MAX_PENDING = 4096;
    private static final int DRAIN_PER_TICK = 64;

    public record Session(
            UUID playerId,
            UUID worldId,
            ClientVersion clientVersion,
            long joinedAt
    ) {
    }

    private final AtlanticaVeil plugin;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Set<UUID> warned = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();

    public SessionRegistry(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    public void join(Player player) {
        join(player.getUniqueId(), player.getWorld().getUID(), clientVersion(player));
    }

    /**
     * Testable core: does not touch Bukkit.
     */
    public Session join(UUID playerId, UUID worldId, ClientVersion version) {
        Session session = new Session(playerId, worldId, version, System.currentTimeMillis());
        sessions.put(playerId, session);
        pending.remove(playerId);
        warned.remove(playerId);
        return session;
    }

    public void worldChange(Player player) {
        join(player);
    }

    public void respawn(Player player) {
        join(player);
    }

    public void quit(UUID playerId) {
        sessions.remove(playerId);
        pending.remove(playerId);
        warned.remove(playerId);
    }

    public Session get(UUID playerId) {
        return sessions.get(playerId);
    }

    /**
     * Resolved world snapshot, or null when the player is not registered yet.
     * Never touches Bukkit.
     */
    public WorldInfo info(UUID playerId) {
        Session session = sessions.get(playerId);
        return session == null ? null : plugin.worlds().info(session.worldId());
    }

    /**
     * Remembers a session that was missing on the packet path.
     */
    public void queue(UUID playerId) {
        if (pending.size() < MAX_PENDING) {
            pending.add(playerId);
        }
    }

    public void warnOnce(UUID playerId, String message) {
        if (warned.add(playerId)) {
            plugin.getLogger().warning(message);
        }
    }

    /**
     * Runs on the global region thread. Only the UUID is carried across; the
     * player object is never dereferenced here, because reading its world on the
     * global thread is illegal under Leaf PWT. Registration itself runs on the
     * player's entity scheduler.
     */
    public void drainPending() {
        if (plugin == null || !plugin.isEnabled()) {
            return;
        }
        int drained = 0;
        for (UUID id : pending) {
            if (drained++ >= DRAIN_PER_TICK) {
                return;
            }
            pending.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                continue;
            }
            try {
                var task = player.getScheduler().run(plugin, scheduled -> {
                    if (player.isOnline()) {
                        join(player);
                    }
                }, null);
                if (task == null && player.isOnline()) {
                    queue(id);
                }
            } catch (Throwable unsupported) {
                queue(id);
                return;
            }
        }
    }

    public int size() {
        return sessions.size();
    }

    public int pending() {
        return pending.size();
    }

    public void clear() {
        sessions.clear();
        pending.clear();
        warned.clear();
    }

    private static ClientVersion clientVersion(Player player) {
        try {
            var user = PacketEvents.getAPI().getPlayerManager().getUser(player);
            if (user != null) {
                return user.getClientVersion();
            }
        } catch (Throwable ignored) {
            // fall through to the server version
        }
        return PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();
    }
}
