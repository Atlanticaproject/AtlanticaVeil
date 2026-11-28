package com.atlantica.veil;

import com.atlantica.veil.command.VeilCommand;
import com.atlantica.veil.config.VeilConfig;
import com.atlantica.veil.entity.EntityHider;
import com.atlantica.veil.listener.BlockListener;
import com.atlantica.veil.listener.EntityListener;
import com.atlantica.veil.listener.WorldListener;
import com.atlantica.veil.mask.SurfaceCache;
import com.atlantica.veil.mask.SurfaceWarmer;
import com.atlantica.veil.packet.VeilPacketListener;
import com.atlantica.veil.platform.Platform;
import com.atlantica.veil.reveal.RevealService;
import com.atlantica.veil.server.PlayerTicker;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import com.atlantica.veil.world.WorldRegistry;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Hides everything a player is not supposed to see: caves, underground bases,
 * ores, containers and entities behind terrain.
 *
 * <p>Threading: packet rewriting happens on netty threads and only touches
 * immutable data; every world read runs on the tick thread that owns the
 * player. That makes the same jar correct on Paper, Folia and Leaf parallel
 * world ticking.</p>
 */
public final class AtlanticaVeil extends JavaPlugin {

    private volatile VeilConfig config;
    private Stats stats;
    private WorldRegistry worlds;
    private SurfaceCache surfaces;
    private SurfaceWarmer warmer;
    private RevealService reveals;
    private EntityHider entities;
    private PlayerTicker ticker;
    private PacketListenerCommon packetListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        config = VeilConfig.load(getConfig(), getLogger());
        stats = new Stats();
        worlds = new WorldRegistry(this);
        surfaces = new SurfaceCache(this, stats);
        warmer = new SurfaceWarmer(this, stats);
        reveals = new RevealService(this, stats);
        entities = new EntityHider(this, stats);
        ticker = new PlayerTicker(this);

        packetListener = new VeilPacketListener(this).asAbstract(PacketListenerPriority.HIGH);
        PacketEvents.getAPI().getEventManager().registerListener(packetListener);

        var manager = getServer().getPluginManager();
        manager.registerEvents(new BlockListener(this), this);
        manager.registerEvents(new WorldListener(this), this);
        manager.registerEvents(new EntityListener(this), this);

        PluginCommand command = getCommand("veil");
        if (command == null) {
            throw new IllegalStateException("veil command is missing from plugin.yml");
        }
        VeilCommand executor = new VeilCommand(this);
        command.setExecutor(executor);
        command.setTabCompleter(executor);

        for (Player player : getServer().getOnlinePlayers()) {
            ticker.start(player);
        }

        long masked = worlds.all().stream().filter(WorldInfo::masked).count();
        getLogger().info("Enabled: " + masked + " masked world(s), depth allowance " + config.depthAllowance()
                + ", entities " + (config.entitiesEnabled() ? config.entityTargets() : "off")
                + ", " + Platform.describe() + ", " + ticker.mode()
                + (config.asyncSurfaces() ? ", surface workers " + config.asyncThreads() : ", surface workers off"));
    }

    @Override
    public void onDisable() {
        if (ticker != null) {
            ticker.stopAll();
        }
        if (entities != null) {
            entities.unhideAll();
        }
        if (warmer != null) {
            warmer.close();
        }
        if (packetListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }
        if (surfaces != null) {
            surfaces.clear();
        }
    }

    public void reload() {
        reloadConfig();
        config = VeilConfig.load(getConfig(), getLogger());
        worlds.rebuild();
        surfaces.clear();
        reveals.clearAll();
        entities.unhideAll();
        warmer.close();
        warmer = new SurfaceWarmer(this, stats);
        ticker.restartAll();
        stats.reset();
    }

    public VeilConfig config() {
        return config;
    }

    public Stats stats() {
        return stats;
    }

    public WorldRegistry worlds() {
        return worlds;
    }

    public SurfaceCache surfaces() {
        return surfaces;
    }

    public SurfaceWarmer warmer() {
        return warmer;
    }

    public RevealService reveals() {
        return reveals;
    }

    public EntityHider entities() {
        return entities;
    }

    public PlayerTicker ticker() {
        return ticker;
    }
}
