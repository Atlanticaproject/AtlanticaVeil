package com.atlantica.veil.listener;

import com.atlantica.veil.AtlanticaVeil;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

public final class WorldListener implements Listener {

    private final AtlanticaVeil plugin;

    public WorldListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    /**
     * Warms the surface cache while the chunk packet is still being built, so
     * the rewrite itself stays a memory operation.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        plugin.warmer().submit(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        // Remove, do not just invalidate: a tombstone per visited chunk is what
        // made the surface cache grow without bound on long uptimes.
        plugin.surfaces().remove(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        plugin.sessions().join(event.getPlayer());
        plugin.visibility().onJoin(event.getPlayer());
        plugin.ticker().start(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        plugin.sessions().respawn(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.ticker().stop(event.getPlayer().getUniqueId());
        plugin.reveals().clear(event.getPlayer().getUniqueId());
        plugin.visibility().clear(event.getPlayer());
        plugin.sessions().quit(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.ticker().stop(event.getPlayer().getUniqueId());
        plugin.reveals().clear(event.getPlayer().getUniqueId());
        plugin.visibility().clear(event.getPlayer());
        plugin.sessions().worldChange(event.getPlayer());
        plugin.ticker().start(event.getPlayer());
    }
}
