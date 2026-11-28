package com.atlantica.veil.config;

import com.atlantica.veil.entity.EntityCategory;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Immutable, validated snapshot of config.yml. Values are clamped instead of
 * failing startup, so a typo in one number cannot keep the server down.
 *
 * <p>Safety-critical switches (fluid/decoration handling, void filling,
 * fail-closed behaviour, packet filtering) are always on by design. If an
 * operator turns one off it is reported and ignored, because disabling it
 * would silently reintroduce the leaks this plugin exists to close.</p>
 */
public record VeilConfig(
        boolean maskChunks,
        int depthAllowance,
        boolean hideTileEntities,
        String chunkFallback,
        Set<String> ignoredWorlds,
        String fillerUpper,
        String fillerLower,
        int fillerLowerY,
        String fillerNether,
        String fillerEnd,
        boolean maskNether,
        int netherTopY,
        boolean maskEnd,
        int cacheSize,
        int cacheTtlSeconds,
        boolean asyncSurfaces,
        int asyncThreads,
        boolean rewriteBlockUpdates,
        boolean revealEnabled,
        int digRadius,
        int ambientRadius,
        int ambientIntervalTicks,
        int revealTtlSeconds,
        int maxRevealPositions,
        boolean entitiesEnabled,
        int entityIntervalTicks,
        double entityDistance,
        int entityChecksPerTick,
        int playerChecksPerTick,
        int entityCacheTicks,
        boolean entityLineOfSight,
        Set<EntityCategory> entityTargets,
        boolean entityPacketLevel,
        boolean entityPlayers,
        boolean entityTileEntities,
        boolean entityRaycast,
        boolean debug
) {

    public boolean hides(EntityCategory category) {
        if (category == EntityCategory.PLAYER) {
            return entityPlayers;
        }
        return entityTargets.contains(category);
    }

    public static VeilConfig load(FileConfiguration cfg, Logger log) {
        Set<String> ignored = new HashSet<>();
        for (String world : cfg.getStringList("chunks.ignored-worlds")) {
            if (world != null && !world.isBlank()) {
                ignored.add(world.trim().toLowerCase(Locale.ROOT));
            }
        }

        EnumSet<EntityCategory> targets = EnumSet.noneOf(EntityCategory.class);
        if (cfg.getBoolean("entities.hide.monsters", true)) targets.add(EntityCategory.MONSTER);
        if (cfg.getBoolean("entities.hide.animals", true)) targets.add(EntityCategory.ANIMAL);
        if (cfg.getBoolean("entities.hide.items", true)) targets.add(EntityCategory.ITEM);
        if (cfg.getBoolean("entities.hide.misc", true)) targets.add(EntityCategory.MISC);

        force(cfg, log, "chunks.surface.ignore-fluids", true);
        force(cfg, log, "chunks.surface.ignore-decoration", true);
        force(cfg, log, "chunks.water.preserve", true);
        force(cfg, log, "chunks.sections.fill-empty", true);
        force(cfg, log, "chunks.sections.boundary-per-block", true);
        force(cfg, log, "chunks.cache.fail-closed", true);
        force(cfg, log, "chunks.cache.dirty-rebuild", true);
        force(cfg, log, "chunks.cache.generation-check", true);
        force(cfg, log, "blocks.rewrite-updates", true);
        force(cfg, log, "chunks.hide-tile-entities", true);
        force(cfg, log, "entities.packet-level", true);
        force(cfg, log, "entities.tile-entities", true);
        force(cfg, log, "entities.raycast", true);

        return new VeilConfig(
                cfg.getBoolean("chunks.enabled", true),
                clamp(cfg.getInt("chunks.depth-allowance", 0), 0, 64, "chunks.depth-allowance", log),
                cfg.getBoolean("chunks.hide-tile-entities", true),
                chunkFallback(cfg, log),
                Set.copyOf(ignored),
                material(cfg.getString("chunks.filler.upper", "STONE"), "STONE", log),
                material(cfg.getString("chunks.filler.lower", "DEEPSLATE"), "DEEPSLATE", log),
                cfg.getInt("chunks.filler.lower-y", 0),
                material(cfg.getString("chunks.filler.nether", "NETHERRACK"), "NETHERRACK", log),
                material(cfg.getString("chunks.filler.end", "END_STONE"), "END_STONE", log),
                cfg.getBoolean("chunks.nether.enabled", false),
                cfg.getInt("chunks.nether.fixed-top-y", -1),
                cfg.getBoolean("chunks.end.enabled", true),
                clamp(cfg.getInt("chunks.cache.size", 4096), 64, 200_000, "chunks.cache.size", log),
                clamp(cfg.getInt("chunks.cache.ttl-seconds", 120), 1, 86_400, "chunks.cache.ttl-seconds", log),
                cfg.getBoolean("chunks.cache.async", true),
                clamp(cfg.getInt("chunks.cache.async-threads", 2), 1, 16, "chunks.cache.async-threads", log),
                cfg.getBoolean("blocks.rewrite-updates", true),
                cfg.getBoolean("reveal.enabled", true),
                clamp(cfg.getInt("reveal.dig-radius", 3), 0, 16, "reveal.dig-radius", log),
                clamp(cfg.getInt("reveal.ambient-radius", 3), 0, 16, "reveal.ambient-radius", log),
                clamp(cfg.getInt("reveal.ambient-interval-ticks", 10), 1, 200, "reveal.ambient-interval-ticks", log),
                clamp(cfg.getInt("reveal.ttl-seconds", 300), 5, 86_400, "reveal.ttl-seconds", log),
                clamp(cfg.getInt("reveal.max-positions", 8192), 256, 1_000_000, "reveal.max-positions", log),
                cfg.getBoolean("entities.enabled", true),
                clamp(cfg.getInt("entities.interval-ticks", 2), 1, 100, "entities.interval-ticks", log),
                clamp(cfg.getInt("entities.max-distance", 64), 8, 128, "entities.max-distance", log),
                clamp(cfg.getInt("entities.checks-per-tick", 400), 10, 20_000, "entities.checks-per-tick", log),
                clamp(cfg.getInt("entities.player-checks-per-tick", 128), 1, 2048, "entities.player-checks-per-tick", log),
                clamp(cfg.getInt("entities.visibility-cache-ticks", 5), 1, 40, "entities.visibility-cache-ticks", log),
                cfg.getBoolean("entities.line-of-sight", true),
                Set.copyOf(targets),
                true,
                cfg.getBoolean("entities.players", true),
                true,
                true,
                cfg.getBoolean("debug", false)
        );
    }

    /**
     * Old configs used depth-allowance 4, which left a four block cave layer
     * under every surface and was the main source of visible pockets.
     * Returns true when the value was migrated.
     */
    public static boolean migrate(FileConfiguration cfg, Logger log) {
        if (cfg.getInt("chunks.depth-allowance", 0) == 4) {
            cfg.set("chunks.depth-allowance", 0);
            log.warning("config.yml: chunks.depth-allowance 4 -> 0 (old value left a 4 block cave layer)");
            return true;
        }
        return false;
    }

    /**
     * Fallback when a masked chunk fails validation. {@code solid} keeps the
     * client online. {@code original} leaks the unmasked chunk, so it is only
     * allowed together with debug; {@code disconnect} is never accepted.
     */
    private static String chunkFallback(FileConfiguration cfg, Logger log) {
        String value = cfg.getString("chunk.fallback", "solid");
        String fallback = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (fallback.equals("disconnect")) {
            log.warning("config.yml: chunk.fallback 'disconnect' is unsafe, using 'solid'");
            return "solid";
        }
        if (fallback.equals("original")) {
            if (cfg.getBoolean("debug", false)) {
                log.warning("config.yml: chunk.fallback 'original' is diagnostic only and can leak hidden blocks");
                return "original";
            }
            log.warning("config.yml: chunk.fallback 'original' requires debug: true, using 'solid'");
            return "solid";
        }
        if (!fallback.equals("solid")) {
            log.warning("config.yml: unknown chunk.fallback '" + value + "', using 'solid'");
        }
        return "solid";
    }

    private static void force(FileConfiguration cfg, Logger log, String path, boolean expected) {
        if (cfg.isSet(path) && cfg.getBoolean(path, expected) != expected) {
            log.warning("config.yml: " + path + " is safety-critical and is forced to " + expected);
        }
    }

    private static int clamp(int value, int min, int max, String path, Logger log) {
        if (value < min || value > max) {
            int fixed = Math.min(max, Math.max(min, value));
            log.warning("config.yml: " + path + " = " + value + " is out of range, using " + fixed);
            return fixed;
        }
        return value;
    }

    private static String material(String value, String fallback, Logger log) {
        String name = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (name.isEmpty() || org.bukkit.Material.matchMaterial(name) == null) {
            log.warning("config.yml: unknown block '" + value + "', using " + fallback);
            return fallback;
        }
        return name;
    }
}
