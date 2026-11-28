package com.atlantica.veil.listener;

import com.atlantica.veil.AtlanticaVeil;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;

/**
 * Fallback for entities created while a player is already online. The primary
 * gate is the packet filter, this only keeps Bukkit's entity tracker in sync.
 */
public final class EntityListener implements Listener {

    private final AtlanticaVeil plugin;

    public EntityListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        plugin.visibility().hideIfBuried(event.getEntity());
    }
}
