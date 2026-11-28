package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deduplicated "this chunk changed, rebuild its surface" queue.
 *
 * <p>Block events can fire hundreds of times for one explosion. Positions are
 * folded into a set of chunks and the rebuild runs on the region thread that
 * owns the chunk (never on netty, never on the global thread reading foreign
 * chunk data). The generation check in {@link SurfaceCache} makes a rebuild
 * that races with a newer change harmless.</p>
 */
public final class DirtyChunkQueue {

    private record Key(UUID world, int x, int z) {
    }

    private final AtlanticaVeil plugin;
    private final Set<Key> scheduled = ConcurrentHashMap.newKeySet();

    public DirtyChunkQueue(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    /**
     * Called from a block event, which already runs on the region thread.
     */
    public void submit(World world, int chunkX, int chunkZ) {
        Key key = new Key(world.getUID(), chunkX, chunkZ);
        if (!scheduled.add(key)) {
            return;
        }
        try {
            Bukkit.getRegionScheduler().run(plugin, world, chunkX, chunkZ, task -> {
                scheduled.remove(key);
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    return;
                }
                plugin.warmer().rebuild(world.getChunkAt(chunkX, chunkZ));
            });
        } catch (Throwable unsupported) {
            scheduled.remove(key);
            plugin.getLogger().warning("Region scheduler unavailable, cannot rebuild masked chunk " + chunkX + "," + chunkZ);
        }
    }

    /**
     * Called from the packet path. Resolving the {@link World} from a UUID is a
     * Bukkit call, so it is deferred to the global region thread.
     */
    public void submit(WorldInfo info, int chunkX, int chunkZ) {
        Key key = new Key(info.id(), chunkX, chunkZ);
        if (!scheduled.add(key)) {
            return;
        }
        try {
            Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
                World world = Bukkit.getWorld(info.id());
                if (world == null) {
                    scheduled.remove(key);
                    return;
                }
                scheduled.remove(key);
                submit(world, chunkX, chunkZ);
            });
        } catch (Throwable unsupported) {
            scheduled.remove(key);
        }
    }

    public int pending() {
        return scheduled.size();
    }
}
