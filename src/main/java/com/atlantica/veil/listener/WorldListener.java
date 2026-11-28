package com.atlantica.veil.listener;

import com.atlantica.veil.AtlanticaVeil;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

public final class WorldListener implements Listener {

    private final AtlanticaVeil plugin;

    public WorldListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        plugin.surfaces().invalidate(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.reveals().clear(event.getPlayer().getUniqueId());
        plugin.entities().clear(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.reveals().clear(event.getPlayer().getUniqueId());
        plugin.entities().clear(event.getPlayer());
    }
}
