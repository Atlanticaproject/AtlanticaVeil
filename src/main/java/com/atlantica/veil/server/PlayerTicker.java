package com.atlantica.veil.server;

import com.atlantica.veil.AtlanticaVeil;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Drives per player work (reveal bubbles, entity visibility) on the thread that
 * owns the player's world.
 *
 * <p>{@link EntityScheduler} is the only scheduler that is correct on Paper,
 * Folia and Leaf parallel world ticking: Folia runs the task on the entity's
 * region thread, Leaf runs it on the world tick thread, Paper runs it on the
 * main thread. A plain {@code BukkitScheduler} task would read another world's
 * chunk data from the server thread and hard throw under Leaf PWT.</p>
 */
public final class PlayerTicker {

    private final AtlanticaVeil plugin;
    private final Map<UUID, ScheduledTask> tasks = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> fallbackTasks = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> threadLogged = ConcurrentHashMap.newKeySet();
    private volatile boolean entitySchedulerAvailable = true;

    public PlayerTicker(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    public void start(Player player) {
        if (!player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        if (tasks.containsKey(id) || fallbackTasks.containsKey(id)) {
            return;
        }
        if (entitySchedulerAvailable) {
            try {
                ScheduledTask task = player.getScheduler().runAtFixedRate(
                        plugin, scheduled -> tick(player), () -> forget(id), 40L, 1L);
                if (task != null) {
                    tasks.put(id, task);
                    return;
                }
            } catch (Throwable unsupported) {
                entitySchedulerAvailable = false;
                plugin.getLogger().log(Level.INFO,
                        "EntityScheduler is unavailable, falling back to the Bukkit scheduler", unsupported);
            }
        }
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(player), 40L, 1L);
        fallbackTasks.put(id, task);
    }

    public void stop(UUID player) {
        ScheduledTask task = tasks.remove(player);
        if (task != null) {
            task.cancel();
        }
        BukkitTask fallback = fallbackTasks.remove(player);
        if (fallback != null) {
            fallback.cancel();
        }
    }

    public void restartAll() {
        stopAll();
        for (Player player : Bukkit.getOnlinePlayers()) {
            start(player);
        }
    }

    public void stopAll() {
        for (ScheduledTask task : tasks.values()) {
            task.cancel();
        }
        tasks.clear();
        for (BukkitTask task : fallbackTasks.values()) {
            task.cancel();
        }
        fallbackTasks.clear();
    }

    public int tracked() {
        return tasks.size() + fallbackTasks.size();
    }

    public String mode() {
        return entitySchedulerAvailable ? "entity scheduler (region/world thread)" : "bukkit scheduler (main thread)";
    }

    private void forget(UUID player) {
        tasks.remove(player);
    }

    private void tick(Player player) {
        if (!player.isOnline()) {
            stop(player.getUniqueId());
            return;
        }
        try {
            if (plugin.config().debug() && threadLogged.add(player.getUniqueId())) {
                plugin.getLogger().info("Ticking " + player.getName() + " on thread " + Thread.currentThread().getName());
            }
            plugin.reveals().ambient(player);
            plugin.entities().scanFor(player);
        } catch (Throwable throwable) {
            plugin.getLogger().log(Level.WARNING, "Per player tick failed for " + player.getName(), throwable);
        }
    }
}
