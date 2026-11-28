package com.atlantica.veil.listener;

import com.atlantica.veil.AtlanticaVeil;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;

/**
 * Hides buried entities in the same tick they spawn. The periodic scan alone
 * would leave a one tick window where an ESP client can see the entity, which
 * is exactly what players call the "mob flash".
 */
public final class EntityListener implements Listener {

    private final AtlanticaVeil plugin;

    public EntityListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        plugin.entities().hideIfBuried(event.getEntity());
    }
}
