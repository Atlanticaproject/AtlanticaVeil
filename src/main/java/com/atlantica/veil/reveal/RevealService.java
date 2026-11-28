package com.atlantica.veil.reveal;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.mask.MaskSettings;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per player set of block positions that were sent with their real state.
 *
 * <p>Without it mining would be impossible: the client would keep receiving
 * filler for blocks that were just broken. Reveals are bounded in size and
 * expire, so a freecam cheat cannot use them to map a cave.</p>
 */
public final class RevealService {

    private final AtlanticaVeil plugin;
    private final Stats stats;
    private final Map<UUID, ConcurrentHashMap<Long, Long>> revealed = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextAmbient = new ConcurrentHashMap<>();

    public RevealService(AtlanticaVeil plugin, Stats stats) {
        this.plugin = plugin;
        this.stats = stats;
    }

    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public boolean isRevealed(UUID player, int x, int y, int z) {
        ConcurrentHashMap<Long, Long> set = revealed.get(player);
        if (set == null) {
            return false;
        }
        Long expiry = set.get(pack(x, y, z));
        if (expiry == null) {
            return false;
        }
        if (expiry < System.currentTimeMillis()) {
            set.remove(pack(x, y, z));
            return false;
        }
        return true;
    }

    /**
     * Reveals the bubble around a freshly broken or placed block. Main thread.
     */
    public void onDig(Player player, Block block) {
        if (!plugin.config().revealEnabled()) {
            return;
        }
        World world = block.getWorld();
        WorldInfo info = plugin.worlds().info(world);
        if (info == null || !info.masked()) {
            return;
        }
        int limit = plugin.surfaces().topAt(info, block.getX(), block.getZ());
        if (limit == MaskSettings.NONE || block.getY() > limit) {
            return; // above the mask line, nothing to reveal
        }
        reveal(player, info, block.getX(), block.getY(), block.getZ(), plugin.config().digRadius());
    }

    /**
     * Keeps a small bubble around underground players visible so walking and
     * building in a tunnel still renders. Runs once per tick.
     */
    public void tick() {
        if (!plugin.config().revealEnabled() || plugin.config().ambientRadius() <= 0) {
            return;
        }
        long now = Bukkit.getCurrentTick();
        for (Player player : Bukkit.getOnlinePlayers()) {
            World world = player.getWorld();
            WorldInfo info = plugin.worlds().info(world);
            if (info == null || !info.masked()) {
                continue;
            }
            var location = player.getLocation();
            int limit = plugin.surfaces().topAt(info, location.getBlockX(), location.getBlockZ());
            UUID id = player.getUniqueId();
            if (limit == MaskSettings.NONE || location.getY() > limit) {
                nextAmbient.remove(id);
                continue;
            }
            Long next = nextAmbient.get(id);
            if (next != null && now < next) {
                continue;
            }
            nextAmbient.put(id, now + plugin.config().ambientIntervalTicks());
            reveal(player, info, location.getBlockX(), location.getBlockY(), location.getBlockZ(), plugin.config().ambientRadius());
        }
    }

    private void reveal(Player player, WorldInfo info, int centerX, int centerY, int centerZ, int radius) {
        if (radius <= 0) {
            return;
        }
        ConcurrentHashMap<Long, Long> set = revealed.computeIfAbsent(player.getUniqueId(), ignored -> new ConcurrentHashMap<>());
        long now = System.currentTimeMillis();
        long expiry = now + plugin.config().revealTtlSeconds() * 1000L;
        int radiusSquared = radius * radius;
        List<BlockState> batch = new ArrayList<>();
        World world = player.getWorld();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSquared) {
                    continue;
                }
                int x = centerX + dx;
                int z = centerZ + dz;
                int limit = plugin.surfaces().topAt(info, x, z);
                if (limit == MaskSettings.NONE) {
                    continue;
                }
                for (int dy = -radius; dy <= radius; dy++) {
                    if (dx * dx + dy * dy + dz * dz > radiusSquared) {
                        continue;
                    }
                    int y = centerY + dy;
                    if (y > limit) {
                        continue;
                    }
                    long key = pack(x, y, z);
                    Long previous = set.putIfAbsent(key, expiry);
                    if (previous != null && previous >= now) {
                        continue;
                    }
                    set.put(key, expiry);
                    batch.add(world.getBlockAt(x, y, z).getState());
                }
            }
        }

        if (!batch.isEmpty()) {
            player.sendBlockChanges(batch);
            stats.revealBlocks.add(batch.size());
        }
        prune(set, now);
    }

    private void prune(ConcurrentHashMap<Long, Long> set, long now) {
        int max = plugin.config().maxRevealPositions();
        if (set.size() <= max) {
            return;
        }
        set.entrySet().removeIf(entry -> entry.getValue() < now);
        if (set.size() > max) {
            set.clear();
        }
    }

    public void clear(UUID player) {
        revealed.remove(player);
        nextAmbient.remove(player);
    }

    public void clearAll() {
        revealed.clear();
        nextAmbient.clear();
    }

    public int size() {
        int size = 0;
        for (var set : revealed.values()) {
            size += set.size();
        }
        return size;
    }
}
