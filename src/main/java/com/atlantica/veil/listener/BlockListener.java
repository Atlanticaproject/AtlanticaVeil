package com.atlantica.veil.listener;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;

/**
 * Keeps the surface cache honest and keeps mining playable.
 */
public final class BlockListener implements Listener {

    private final AtlanticaVeil plugin;

    public BlockListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        handle(event.getPlayer(), event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        handle(event.getPlayer(), event.getBlock());
    }

    private void handle(Player player, Block block) {
        WorldInfo info = plugin.worlds().info(block.getWorld());
        if (info == null) {
            return;
        }
        if (info.masked()) {
            plugin.surfaces().invalidate(info.id(), block.getX() >> 4, block.getZ() >> 4);
            plugin.reveals().onDig(player, block);
        }
    }
}
