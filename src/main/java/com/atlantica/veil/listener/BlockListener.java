package com.atlantica.veil.listener;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.StructureGrowEvent;

import java.util.List;

/**
 * Keeps the surface cache honest and keeps mining playable.
 *
 * <p>Any world change that can alter the mask line has to drop the cached
 * surface of the affected chunk, otherwise the player keeps seeing terrain that
 * no longer exists. The invalidation is a cache operation only; the rebuild is
 * snapshotted here (the handler runs on the region thread that owns the chunk)
 * and scanned on a worker, never inline in the event.</p>
 */
public final class BlockListener implements Listener {

    private final AtlanticaVeil plugin;

    public BlockListener(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        dig(event.getPlayer(), event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        dig(event.getPlayer(), event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        invalidate(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        invalidate(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        invalidate(event.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        invalidate(event.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        invalidate(event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFade(BlockFadeEvent event) {
        invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForm(BlockFormEvent event) {
        invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent event) {
        invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        invalidateStates(event.getBlocks());
    }

    private void dig(Player player, Block block) {
        WorldInfo info = plugin.worlds().info(block.getWorld());
        if (info == null) {
            return;
        }
        if (info.masked()) {
            int chunkX = block.getX() >> 4;
            int chunkZ = block.getZ() >> 4;
            // Reveal from the surface computed before this break: it is still
            // accurate for everything except the block that just went away, and
            // it keeps the dig path free of chunk scans. The invalidation below
            // then schedules an async rebuild.
            plugin.reveals().onDig(player, block);
            plugin.surfaces().invalidate(info.id(), chunkX, chunkZ);
            plugin.dirty().submit(block.getWorld(), chunkX, chunkZ);
        }
    }

    private void invalidate(List<Block> blocks) {
        for (Block block : blocks) {
            invalidate(block);
        }
    }

    private void invalidateStates(List<BlockState> states) {
        for (BlockState state : states) {
            invalidate(state.getWorld(), state.getX(), state.getZ());
        }
    }

    private void invalidate(Block block) {
        invalidate(block.getWorld(), block.getX(), block.getZ());
    }

    private void invalidate(World world, int x, int z) {
        WorldInfo info = plugin.worlds().info(world);
        if (info != null && info.masked()) {
            int chunkX = x >> 4;
            int chunkZ = z >> 4;
            plugin.surfaces().invalidate(info.id(), chunkX, chunkZ);
            plugin.dirty().submit(world, chunkX, chunkZ);
        }
    }
}
