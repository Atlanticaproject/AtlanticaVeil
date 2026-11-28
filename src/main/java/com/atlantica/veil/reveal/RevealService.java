package com.atlantica.veil.reveal;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.mask.ChunkSurface;
import com.atlantica.veil.mask.MaskSettings;
import com.atlantica.veil.mask.SurfaceCache;
import com.atlantica.veil.mask.SurfaceService;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per player set of block positions that were sent with their real state.
 *
 * <p>Without it mining would be impossible: the client would keep receiving
 * filler for blocks that were just broken. A reveal is only granted for blocks
 * the player can actually see: the ray from the eyes must reach the block
 * without crossing real terrain or masked filler. That keeps freecam from
 * turning the bubble into an x-ray.</p>
 */
public final class RevealService {

    private static final double SAMPLE_STEP = 0.5;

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
        long key = pack(x, y, z);
        Long expiry = set.get(key);
        if (expiry == null) {
            return false;
        }
        if (expiry < System.currentTimeMillis()) {
            set.remove(key);
            return false;
        }
        return true;
    }

    /**
     * Reveals the block that was just broken plus its immediate neighbours.
     * Runs on the world thread that owns the block.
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
        int limit = limitAt(world, info, block.getX(), block.getZ());
        if (limit == MaskSettings.NONE || block.getY() > limit) {
            return; // above the mask line, nothing to reveal
        }
        int radius = Math.min(1, plugin.config().digRadius());
        reveal(player, info, block.getX(), block.getY(), block.getZ(), radius);
    }

    /**
     * Keeps a small bubble around underground players visible so walking and
     * building in a tunnel still renders. Runs once per tick on the player's
     * world thread and is rate limited by config.
     */
    public void ambient(Player player) {
        if (!plugin.config().revealEnabled() || plugin.config().ambientRadius() <= 0) {
            return;
        }
        World world = player.getWorld();
        WorldInfo info = plugin.worlds().info(world);
        if (info == null || !info.masked()) {
            return;
        }
        Location location = player.getLocation();
        int limit = limitAt(world, info, location.getBlockX(), location.getBlockZ());
        UUID id = player.getUniqueId();
        if (limit == MaskSettings.NONE || location.getY() > limit) {
            nextAmbient.remove(id);
            return;
        }
        long now = player.getTicksLived();
        Long next = nextAmbient.get(id);
        if (next != null && now < next) {
            return;
        }
        nextAmbient.put(id, now + plugin.config().ambientIntervalTicks());
        reveal(player, info, location.getBlockX(), location.getBlockY(), location.getBlockZ(),
                plugin.config().ambientRadius());
    }

    private void reveal(Player player, WorldInfo info, int centerX, int centerY, int centerZ, int radius) {
        if (radius <= 0) {
            return;
        }
        ConcurrentHashMap<Long, Long> set = revealed.computeIfAbsent(
                player.getUniqueId(), ignored -> new ConcurrentHashMap<>());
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
                int limit = limitAt(world, info, x, z);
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
                    if (!visible(player, x, y, z, info)) {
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

    /**
     * True only when the eye ray reaches the block without hitting real terrain
     * and without crossing masked filler along the way.
     */
    private boolean visible(Player player, int x, int y, int z, WorldInfo info) {
        Location eye = player.getEyeLocation();
        double targetX = x + 0.5;
        double targetY = y + 0.5;
        double targetZ = z + 0.5;
        double dx = targetX - eye.getX();
        double dy = targetY - eye.getY();
        double dz = targetZ - eye.getZ();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1.5) {
            // Blocks inside the player's own body are visible by definition.
            // This also bootstraps the bubble: a tunnel is filler on the client,
            // so the block the player stands in must be revealed before any
            // ray through it can succeed.
            return true;
        }

        int steps = (int) Math.ceil(distance / SAMPLE_STEP);
        for (int step = 1; step < steps; step++) {
            double t = step / (double) steps;
            double sampleDistance = distance * t;
            int sampleX = (int) Math.floor(eye.getX() + dx * t);
            int sampleY = (int) Math.floor(eye.getY() + dy * t);
            int sampleZ = (int) Math.floor(eye.getZ() + dz * t);
            if (sampleDistance < 1.5) {
                continue;
            }
            int limit = limitAt(player.getWorld(), info, sampleX, sampleZ);
            if (limit == MaskSettings.NONE || sampleY > limit) {
                continue;
            }
            if (!isRevealed(player.getUniqueId(), sampleX, sampleY, sampleZ)) {
                return false;
            }
        }

        RayTraceResult hit = player.getWorld().rayTraceBlocks(
                eye,
                new org.bukkit.util.Vector(dx / distance, dy / distance, dz / distance),
                distance,
                FluidCollisionMode.NEVER,
                true);
        if (hit == null || hit.getHitBlock() == null) {
            return true;
        }
        Block block = hit.getHitBlock();
        return block.getX() == x && block.getY() == y && block.getZ() == z;
    }

    /**
     * Cache lookup with a snapshot fallback that runs on the world thread. The
     * fallback uses the same {@link SurfaceService} algorithm as the warmer, so
     * reveal decisions cannot disagree with the packet mask.
     */
    private int limitAt(World world, WorldInfo info, int x, int z) {
        int limit = plugin.surfaces().topAt(info, x, z);
        if (limit != SurfaceCache.UNKNOWN) {
            return limit;
        }
        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return MaskSettings.NONE;
        }
        long generation = plugin.surfaces().generation(info, chunkX, chunkZ);
        ChunkSurface surface = SurfaceService.fromSnapshot(
                world.getChunkAt(chunkX, chunkZ).getChunkSnapshot(), info.settings(), generation);
        plugin.surfaces().seed(info, chunkX, chunkZ, generation, surface);
        return surface.topAt(x, z);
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
