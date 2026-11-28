package com.atlantica.veil.entity;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.mask.MaskSettings;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hides entities the player cannot see with the server side entity tracking
 * API ({@link Player#hideEntity}), so they never reach the client at all.
 *
 * <p>Visibility is tested against the masked world: an entity under the mask
 * line stays invisible even when the real caves around it are open.</p>
 */
public final class EntityHider {

    private static final double SAMPLE_STEP = 0.5;

    private final AtlanticaVeil plugin;
    private final Stats stats;
    private final Map<UUID, Map<UUID, Entity>> hidden = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextCheck = new ConcurrentHashMap<>();

    public EntityHider(AtlanticaVeil plugin, Stats stats) {
        this.plugin = plugin;
        this.stats = stats;
    }

    public void tick() {
        var config = plugin.config();
        if (!config.entitiesEnabled() || config.entityTargets().isEmpty()) {
            return;
        }
        long now = Bukkit.getCurrentTick();
        int budget = config.entityChecksPerTick();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            UUID id = player.getUniqueId();
            Long next = nextCheck.get(id);
            if (next != null && now < next) {
                continue;
            }
            if (budget <= 0) {
                nextCheck.put(id, now + 1);
                continue;
            }
            budget -= scan(player, budget);
            nextCheck.put(id, now + config.entityIntervalTicks());
        }
    }

    private int scan(Player player, int budget) {
        World world = player.getWorld();
        WorldInfo info = plugin.worlds().info(world);
        if (info == null || !info.masked()) {
            return 0;
        }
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

        stats.entityChecks.add(used);
        return used;
    }

    private boolean isVisible(Player player, Entity entity, WorldInfo info) {
        Location eye = player.getEyeLocation();
        Location target = entity.getLocation().add(0.0, entity.getBoundingBox().getHeight() * 0.5, 0.0);

        int entityLimit = plugin.surfaces().topAt(info, target.getBlockX(), target.getBlockZ());
        int playerLimit = plugin.surfaces().topAt(info, eye.getBlockX(), eye.getBlockZ());

        boolean buried = entityLimit != MaskSettings.NONE && target.getY() <= entityLimit;
        boolean playerAboveGround = playerLimit == MaskSettings.NONE || eye.getY() > playerLimit;
        if (buried && playerAboveGround) {
            return false;
        }
        if (!sampledVisible(player, eye, target, info)) {
            return false;
        }
        return !plugin.config().entityLineOfSight() || player.hasLineOfSight(entity);
    }

    /**
     * Walks the ray eye -> entity center and reports whether every sample is
     * outside masked terrain or inside the player's revealed bubble.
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
        Map<UUID, Entity> set = hidden.computeIfAbsent(player.getUniqueId(), ignored -> new ConcurrentHashMap<>());
        UUID entityId = entity.getUniqueId();
        if (!visible) {
            if (set.put(entityId, entity) == null) {
                player.hideEntity(plugin, entity);
                stats.entitiesHidden.increment();
            }
        } else if (set.remove(entityId) != null) {
            player.showEntity(plugin, entity);
            stats.entitiesShown.increment();
        }
    }

    public int hiddenCount(Player player) {
        Map<UUID, Entity> set = hidden.get(player.getUniqueId());
        return set == null ? 0 : set.size();
    }

    /**
     * Shows everything this plugin hid. Called on disable and reload so a
     * restart never leaves mobs invisible.
     */
    public void unhideAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Map<UUID, Entity> set = hidden.remove(player.getUniqueId());
            if (set == null) {
                continue;
            }
            for (Entity entity : set.values()) {
                player.showEntity(plugin, entity);
            }
        }
        nextCheck.clear();
    }

    public void clear(Player player) {
        hidden.remove(player.getUniqueId());
        nextCheck.remove(player.getUniqueId());
    }

    public int hiddenTotal() {
        int total = 0;
        for (Map<UUID, Entity> set : hidden.values()) {
            total += set.size();
        }
        return total;
    }
}
