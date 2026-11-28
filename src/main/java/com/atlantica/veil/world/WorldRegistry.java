package com.atlantica.veil.world;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.config.VeilConfig;
import com.atlantica.veil.mask.ChunkSurface;
import com.atlantica.veil.mask.MaskSettings;
import com.atlantica.veil.mask.SurfaceService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves per-world masking settings once and keeps them immutable, so packet
 * threads never touch Bukkit state.
 */
public final class WorldRegistry {

    private final AtlanticaVeil plugin;
    private final Map<UUID, WorldInfo> worlds = new ConcurrentHashMap<>();

    public WorldRegistry(AtlanticaVeil plugin) {
        this.plugin = plugin;
        rebuild();
    }

    public void rebuild() {
        worlds.clear();
        for (World world : Bukkit.getWorlds()) {
            worlds.put(world.getUID(), create(world));
        }
    }

    public WorldInfo info(World world) {
        return worlds.computeIfAbsent(world.getUID(), ignored -> create(world));
    }

    public WorldInfo info(UUID worldId) {
        return worlds.get(worldId);
    }

    public Collection<WorldInfo> all() {
        return worlds.values();
    }

    private WorldInfo create(World world) {
        VeilConfig config = plugin.config();
        ClientVersion version = PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();

        String name = world.getName();
        boolean masked = config.maskChunks() && !config.ignoredWorlds().contains(name.toLowerCase(Locale.ROOT));

        String upper = config.fillerUpper();
        String lower = config.fillerLower();
        int fixedTop = MaskSettings.NONE;

        switch (world.getEnvironment()) {
            case NETHER -> {
                upper = lower = config.fillerNether();
                if (config.netherTopY() >= 0) {
                    fixedTop = config.netherTopY();
                } else {
                    masked = false;
                }
                masked &= config.maskNether();
            }
            case THE_END -> {
                upper = lower = config.fillerEnd();
                masked &= config.maskEnd();
            }
            default -> {
            }
        }

        int minY = world.getMinHeight();
        int height = world.getMaxHeight() - minY;
        if (fixedTop != MaskSettings.NONE) {
            fixedTop = Math.max(minY - 1, Math.min(world.getMaxHeight() - 1, fixedTop));
        }

        MaskSettings settings = new MaskSettings(
                version,
                minY,
                height,
                config.depthAllowance(),
                state(version, upper, StateTypes.STONE),
                state(version, lower, StateTypes.DEEPSLATE),
                config.fillerLowerY(),
                fixedTop
        );

        ChunkSurface fixedSurface = settings.fixed() ? SurfaceService.fixed(settings, 0L) : null;
        return new WorldInfo(world.getUID(), name, minY, height, masked, settings, fixedSurface);
    }

    private static int state(ClientVersion version, String material, com.github.retrooper.packetevents.protocol.world.states.type.StateType fallback) {
        try {
            WrappedBlockState state = WrappedBlockState.getByString(version, "minecraft:" + material.toLowerCase(Locale.ROOT));
            return state.getGlobalId();
        } catch (Throwable ignored) {
            return WrappedBlockState.getDefaultState(version, fallback).getGlobalId();
        }
    }
}
