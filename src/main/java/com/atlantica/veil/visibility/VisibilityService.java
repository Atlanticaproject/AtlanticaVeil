package com.atlantica.veil.visibility;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.entity.EntityCategory;
import com.atlantica.veil.mask.MaskSettings;
import com.atlantica.veil.mask.SurfaceCache;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides which entities and players a client may know about and keeps a
 * thread safe set of hidden entity ids for the packet filter.
 *
 * <p>Two layers, both fail closed:</p>
 * <ul>
 *   <li>the entity id set is consulted on netty for every spawn, metadata,
 *   equipment, teleport and velocity packet, so a hidden entity is never sent
 *   even once;</li>
 *   <li>{@link Player#hideEntity} is used as a fallback so the server tracker
 *   stops sending updates as well.</li>
 * </ul>
 *
 * <p>World reads only happen on the tick thread that owns the viewer. The
 * surface cache is the only shared state read by both layers.</p>
 */
public final class VisibilityService {

    private static final double SAMPLE_STEP = 0.5;

    private final AtlanticaVeil plugin;
    private final Stats stats;
    private final Map<UUID, Set<Integer>> hiddenIds = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, Entity>> hidden = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextCheck = new ConcurrentHashMap<>();

    public VisibilityService(AtlanticaVeil plugin, Stats stats) {
        this.plugin = plugin;
        this.stats = stats;
    }

    /**
     * Netty safe: no Bukkit calls, only a concurrent set lookup.
     */
    public boolean packetHidden(UUID viewer, int entityId) {
        Set<Integer> ids = hiddenIds.get(viewer);
        return ids != null && ids.contains(entityId);
    }

    /**
     * Runs on the viewer's tick thread once per tick.
     */
    public void scanFor(Player player) {
        var config = plugin.config();
        if (!config.entitiesEnabled() || !config.entityPacketLevel()) {
            return;
        }
        if (player.isDead()) {
            return;
        }
        if (player.getGameMode() == GameMode.SPECTATOR) {
            clear(player);
            return;
        }
        WorldInfo info = plugin.worlds().info(player.getWorld());
        if (info == null || !info.masked()) {
            return;
        }

        // Players are cheap to compare and are the worst ESP target, so they are
        // re-evaluated every tick; mobs and items use the configured interval.
        scanPlayers(player, info);

        UUID id = player.getUniqueId();
        long now = player.getTicksLived();
        Long next = nextCheck.get(id);
        if (next != null && now < next) {
            return;
        }
        nextCheck.put(id, now + config.entityIntervalTicks());
        scan(player, info, config.entityChecksPerTick());
    }

    private void scanPlayers(Player viewer, WorldInfo info) {
        if (!plugin.config().hides(EntityCategory.PLAYER)) {
            return;
        }
        for (Player target : viewer.getWorld().getPlayers()) {
            if (target == viewer || target.isDead()) {
                continue;
            }
            update(viewer, target, isVisible(viewer, target, info));
        }
    }

    private void scan(Player player, WorldInfo info, int budget) {
        World world = player.getWorld();
        double radius = plugin.config().entityDistance();
        Collection<Entity> nearby = world.getNearbyEntities(player.getLocation(), radius, radius, radius, entity -> entity != player);
        int used = 0;

        for (Entity entity : nearby) {
            if (used >= budget) {
                break;
            }
            if (!entity.isValid() || entity.isDead()) {
                continue;
            }
            if (!plugin.config().hides(EntityCategory.of(entity))) {
                continue;
            }
            if (entity.getVehicle() == player || player.getVehicle() == entity) {
                continue;
            }
            used++;
            update(player, entity, isVisible(player, entity, info));
        }

        prune(player);
        stats.entityChecks.add(used);
    }

    /**
     * Hides a freshly spawned entity before the tracker can send it. The id is
     * marked immediately (thread safe) and the Bukkit hide is scheduled on the
     * viewer's own region thread.
     */
    public void hideIfBuried(Entity entity) {
        if (entity instanceof Player) {
            return;
        }
        var config = plugin.config();
        if (!config.entitiesEnabled() || !config.entityPacketLevel() || !config.hides(EntityCategory.of(entity))) {
            return;
        }
        World world = entity.getWorld();
        WorldInfo info = plugin.worlds().info(world);
        if (info == null || !info.masked()) {
            return;
        }
        Location center = entity.getLocation().add(0.0, entity.getBoundingBox().getHeight() * 0.5, 0.0);
        int limit = plugin.surfaces().topAt(info, center.getBlockX(), center.getBlockZ());
        boolean unknown = limit == SurfaceCache.UNKNOWN;
        if (!unknown && (limit == MaskSettings.NONE || center.getY() > limit)) {
            return;
        }
        double radius = config.entityDistance();
        double radiusSquared = radius * radius;
        for (Player viewer : world.getPlayers()) {
            if (viewer.isDead() || viewer.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            if (viewer.getLocation().distanceSquared(center) > radiusSquared) {
                continue;
            }
            int playerLimit = plugin.surfaces().topAt(info, viewer.getLocation().getBlockX(), viewer.getLocation().getBlockZ());
            if (!unknown && playerLimit != MaskSettings.NONE && playerLimit != SurfaceCache.UNKNOWN
                    && viewer.getEyeLocation().getY() <= playerLimit) {
                continue; // both underground, the ambient bubble decides
            }
            hide(viewer, entity);
        }
    }

    /**
     * Fail-closed first spawn for players: a joining player is hidden from
     * everyone in the same world until the next visibility pass proves they are
     * visible. Without this the spawn packet reaches ESP clients before the
     * first tick.
     */
    public void onJoin(Player joined) {
        if (!plugin.config().entitiesEnabled() || !plugin.config().entityPlayers()) {
            return;
        }
        UUID joinedWorld = joined.getWorld().getUID();
        int entityId = joined.getEntityId();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer == joined) {
                continue;
            }
            var session = plugin.sessions().get(viewer.getUniqueId());
            if (session == null || !session.worldId().equals(joinedWorld)) {
                continue;
            }
            hiddenIds(viewer).add(entityId);
            scheduleHide(viewer, joined);
        }
    }

    private boolean isVisible(Player player, Entity entity, WorldInfo info) {
        if (entity == player) {
            return true;
        }
        if (entity instanceof Player target) {
            if (target.getGameMode() == GameMode.SPECTATOR || player.getGameMode() == GameMode.SPECTATOR) {
                return true;
            }
        }
        if (entity.getVehicle() == player || player.getVehicle() == entity) {
            return true;
        }

        Location eye = player.getEyeLocation();
        Location target = entity.getLocation().add(0.0, entity.getBoundingBox().getHeight() * 0.5, 0.0);

        int entityLimit = plugin.surfaces().topAt(info, target.getBlockX(), target.getBlockZ());
        int playerLimit = plugin.surfaces().topAt(info, eye.getBlockX(), eye.getBlockZ());
        if (entityLimit == SurfaceCache.UNKNOWN || playerLimit == SurfaceCache.UNKNOWN) {
            return false;
        }

        boolean buried = entityLimit != MaskSettings.NONE && target.getY() <= entityLimit;
        boolean playerAboveGround = playerLimit == MaskSettings.NONE || eye.getY() > playerLimit;
        if (buried && playerAboveGround) {
            return false;
        }
        if (!sampledVisible(player, eye, target, info)) {
            return false;
        }
        return !plugin.config().entityRaycast() || player.hasLineOfSight(entity);
    }

    /**
     * Walks the ray eye -> entity center and rejects it when it crosses masked
     * terrain that the client renders as filler.
     */
    private boolean sampledVisible(Player player, Location eye, Location target, WorldInfo info) {
        double dx = target.getX() - eye.getX();
        double dy = target.getY() - eye.getY();
        double dz = target.getZ() - eye.getZ();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 0.01) {
            return true;
        }
        int steps = (int) Math.ceil(distance / SAMPLE_STEP);
        UUID id = player.getUniqueId();

        for (int step = 1; step < steps; step++) {
            double t = step / (double) steps;
            int x = (int) Math.floor(eye.getX() + dx * t);
            int y = (int) Math.floor(eye.getY() + dy * t);
            int z = (int) Math.floor(eye.getZ() + dz * t);

            int limit = plugin.surfaces().topAt(info, x, z);
            if (limit == SurfaceCache.UNKNOWN) {
                return false;
            }
            if (limit == MaskSettings.NONE || y > limit) {
                continue;
            }
            if (plugin.reveals().isRevealed(id, x, y, z)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private void update(Player player, Entity entity, boolean visible) {
        if (visible) {
            Set<Integer> ids = hiddenIds(player);
            boolean removed = ids.remove(entity.getEntityId());
            Map<UUID, Entity> set = hidden.get(player.getUniqueId());
            if (set != null && set.remove(entity.getUniqueId()) != null) {
                safeShow(player, entity);
                stats.entitiesShown.increment();
            } else if (removed) {
                safeShow(player, entity);
                stats.entitiesShown.increment();
            }
        } else {
            hide(player, entity);
        }
    }

    private void hide(Player viewer, Entity entity) {
        hiddenIds(viewer).add(entity.getEntityId());
        Map<UUID, Entity> set = hidden(viewer);
        if (set.putIfAbsent(entity.getUniqueId(), entity) == null) {
            scheduleHide(viewer, entity);
            stats.entitiesHidden.increment();
        }
    }

    private void scheduleHide(Player viewer, Entity entity) {
        try {
            viewer.getScheduler().run(plugin, task -> {
                if (viewer.isOnline() && entity.isValid() && packetHidden(viewer.getUniqueId(), entity.getEntityId())) {
                    viewer.hideEntity(plugin, entity);
                }
            }, null);
        } catch (Throwable unsupported) {
            // The packet filter still prevents new data from being sent.
        }
    }

    private void prune(Player player) {
        Map<UUID, Entity> set = hidden.get(player.getUniqueId());
        if (set == null || set.isEmpty()) {
            return;
        }
        Set<Integer> ids = hiddenIds(player);
        set.entrySet().removeIf(entry -> {
            Entity entity = entry.getValue();
            if (entity.isValid() && !entity.isDead()) {
                return false;
            }
            ids.remove(entity.getEntityId());
            return true;
        });
    }

    private Set<Integer> hiddenIds(Player player) {
        return hiddenIds.computeIfAbsent(player.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet());
    }

    private Map<UUID, Entity> hidden(Player player) {
        return hidden.computeIfAbsent(player.getUniqueId(), ignored -> new ConcurrentHashMap<>());
    }

    public int hiddenCount(Player player) {
        Set<Integer> ids = hiddenIds.get(player.getUniqueId());
        return ids == null ? 0 : ids.size();
    }

    /**
     * Shows everything this plugin hid for one player. Called on world change,
     * quit and when entering spectator mode.
     */
    public void clear(Player player) {
        Map<UUID, Entity> set = hidden.remove(player.getUniqueId());
        hiddenIds.remove(player.getUniqueId());
        nextCheck.remove(player.getUniqueId());
        if (set == null) {
            return;
        }
        for (Entity entity : set.values()) {
            safeShow(player, entity);
        }
    }

    private void safeShow(Player player, Entity entity) {
        if (!entity.isValid() || !entity.getWorld().equals(player.getWorld())) {
            return;
        }
        try {
            player.showEntity(plugin, entity);
        } catch (Throwable ignored) {
            // entity unloaded between the check and the call
        }
    }

    public void unhideAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            clear(player);
        }
        hidden.clear();
        hiddenIds.clear();
        nextCheck.clear();
    }

    public int hiddenTotal() {
        int total = 0;
        for (Set<Integer> ids : hiddenIds.values()) {
            total += ids.size();
        }
        return total;
    }
}
