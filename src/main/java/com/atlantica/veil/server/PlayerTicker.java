package com.atlantica.veil.server;

import com.atlantica.veil.AtlanticaVeil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Drives per player work (reveal bubbles, entity visibility) on the thread that
 * owns the player's world.
 *
 * <p>{@link org.bukkit.entity.Entity#getScheduler()} is the only scheduler that
 * is correct on Paper, Folia and Leaf parallel world ticking: Folia runs the
 * task on the entity's region thread, Leaf runs it on the world tick thread,
 * Paper runs it on the main thread. There is deliberately no
 * {@code Bukkit.getScheduler()} fallback: under Leaf PWT that would read another
 * world's chunk data from the server thread. If the scheduler is unavailable
 * the plugin reports it and stays packet-safe instead of risking a crash.</p>
 */
public final class PlayerTicker {

    private final AtlanticaVeil plugin;
    private final Map<UUID, ScheduledTask> tasks = new ConcurrentHashMap<>();
    private final Set<UUID> threadLogged = ConcurrentHashMap.newKeySet();
    private volatile boolean entitySchedulerAvailable = true;

    public PlayerTicker(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    public void start(Player player) {
        if (!player.isOnline() || !entitySchedulerAvailable) {
            return;
        }
        UUID id = player.getUniqueId();
        if (tasks.containsKey(id)) {
            return;
        }
        try {
            ScheduledTask task = player.getScheduler().runAtFixedRate(
                    plugin, scheduled -> tick(player), () -> forget(id), 1L, 1L);
            if (task != null) {
                tasks.put(id, task);
            }
        } catch (Throwable unsupported) {
            entitySchedulerAvailable = false;
            plugin.getLogger().log(Level.SEVERE,
                    "EntityScheduler is unavailable. Per player reveal and visibility ticks are disabled; "
                            + "packet masking stays active but cave mobs may be hidden until they move.", unsupported);
        }
    }

    public void stop(UUID player) {
        ScheduledTask task = tasks.remove(player);
        if (task != null) {
            task.cancel();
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
    }

    public int tracked() {
        return tasks.size();
    }

    public String mode() {
        return entitySchedulerAvailable ? "entity scheduler (region/world thread)" : "unavailable";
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
            plugin.visibility().scanFor(player);
        } catch (Throwable throwable) {
            plugin.getLogger().log(Level.WARNING, "Per player tick failed for " + player.getName(), throwable);
        }
    }
}
