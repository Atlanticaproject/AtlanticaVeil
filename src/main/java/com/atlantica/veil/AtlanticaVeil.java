package com.atlantica.veil;

import com.atlantica.veil.command.VeilCommand;
import com.atlantica.veil.config.VeilConfig;
import com.atlantica.veil.entity.EntityHider;
import com.atlantica.veil.listener.BlockListener;
import com.atlantica.veil.listener.WorldListener;
import com.atlantica.veil.mask.SurfaceCache;
import com.atlantica.veil.packet.VeilPacketListener;
import com.atlantica.veil.reveal.RevealService;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.world.WorldInfo;
import com.atlantica.veil.world.WorldRegistry;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Hides everything a player is not supposed to see: caves, underground bases,
 * ores, containers and entities behind terrain.
 */
public final class AtlanticaVeil extends JavaPlugin {

    private volatile VeilConfig config;
    private Stats stats;
    private WorldRegistry worlds;
    private SurfaceCache surfaces;
    private RevealService reveals;
    private EntityHider entities;
    private PacketListenerCommon packetListener;
    private BukkitTask ticker;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        config = VeilConfig.load(getConfig(), getLogger());
        stats = new Stats();
        worlds = new WorldRegistry(this);
        surfaces = new SurfaceCache(this, stats);
        reveals = new RevealService(this, stats);
        entities = new EntityHider(this, stats);

        packetListener = new VeilPacketListener(this).asAbstract(PacketListenerPriority.HIGH);
        PacketEvents.getAPI().getEventManager().registerListener(packetListener);

        var manager = getServer().getPluginManager();
        manager.registerEvents(new BlockListener(this), this);
        manager.registerEvents(new WorldListener(this), this);

        PluginCommand command = getCommand("veil");
        if (command == null) {
            throw new IllegalStateException("veil command is missing from plugin.yml");
        }
        VeilCommand executor = new VeilCommand(this);
        command.setExecutor(executor);
        command.setTabCompleter(executor);

        ticker = getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 1L);

        long masked = worlds.all().stream().filter(WorldInfo::masked).count();
        getLogger().info("Enabled: " + masked + " masked world(s), depth allowance " + config.depthAllowance()
                + ", entities " + (config.entitiesEnabled() ? config.entityTargets() : "off"));
    }

    @Override
    public void onDisable() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        if (entities != null) {
            entities.unhideAll();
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
        stats.reset();
    }

    private void tick() {
        reveals.tick();
        entities.tick();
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

    public RevealService reveals() {
        return reveals;
    }

    public EntityHider entities() {
        return entities;
    }
}
