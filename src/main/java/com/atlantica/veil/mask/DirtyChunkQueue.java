package com.atlantica.veil.mask;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Deduplicated "this chunk changed, rebuild its surface" queue.
 *
 * <p>Block events can fire hundreds of times for one explosion. Positions are
 * folded into a set of chunks and the rebuild runs on the region thread that
 * owns the chunk (never on netty, never on the global thread reading foreign
 * chunk data). The chunk is loaded with {@link World#getChunkAtAsync} and the
 * callback only dispatches; the chunk is never resolved synchronously. The
 * generation check in {@link SurfaceCache} makes a rebuild that races with a
 * newer change harmless.</p>
 */
public final class DirtyChunkQueue {

    private static final long LOAD_TIMEOUT_SECONDS = 10L;

    private record Key(UUID world, int x, int z) {
    }

    private final AtlanticaVeil plugin;
    private final Set<Key> scheduled = ConcurrentHashMap.newKeySet();

    public DirtyChunkQueue(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    /**
     * Safe on any thread. Called from block events (region thread) and from the
     * packet path (netty/global).
     */
    public void submit(World world, int chunkX, int chunkZ) {
        if (!plugin.isEnabled()) {
            return;
        }
        Key key = new Key(world.getUID(), chunkX, chunkZ);
        if (!scheduled.add(key)) {
            return;
        }
        try {
            world.getChunkAtAsync(chunkX, chunkZ, false)
                    .orTimeout(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .thenAccept(chunk -> dispatch(world, key, chunk))
                    .exceptionally(failure -> {
                        scheduled.remove(key);
                        return null;
                    });
        } catch (Throwable unsupported) {
            scheduled.remove(key);
            plugin.getLogger().warning("Cannot rebuild masked chunk " + chunkX + "," + chunkZ + ": " + unsupported);
        }
    }

    private void dispatch(World world, Key key, Chunk chunk) {
        if (chunk == null || !plugin.isEnabled()) {
            scheduled.remove(key);
            return;
        }
        try {
            Bukkit.getRegionScheduler().run(plugin, world, key.x(), key.z(), task -> {
                scheduled.remove(key);
                if (!plugin.isEnabled() || !chunk.isLoaded()) {
                    return;
                }
                plugin.warmer().rebuild(chunk);
            });
        } catch (Throwable unsupported) {
            scheduled.remove(key);
            plugin.getLogger().warning("Region scheduler unavailable, cannot rebuild masked chunk " + key.x() + "," + key.z());
        }
    }

    /**
     * Called from the packet path. Resolving the {@link World} from a UUID is a
     * Bukkit call, so it is deferred to the global region thread.
     */
    public void submit(WorldInfo info, int chunkX, int chunkZ) {
        Key key = new Key(info.id(), chunkX, chunkZ);
        if (!plugin.isEnabled() || !scheduled.add(key)) {
            return;
        }
        try {
            Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
                World world = Bukkit.getWorld(info.id());
                scheduled.remove(key);
                if (world == null || !plugin.isEnabled()) {
                    return;
                }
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
