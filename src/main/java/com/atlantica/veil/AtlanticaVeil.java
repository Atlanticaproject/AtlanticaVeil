package com.atlantica.veil;

import com.atlantica.veil.command.VeilCommand;
import com.atlantica.veil.config.VeilConfig;
import com.atlantica.veil.listener.BlockListener;
import com.atlantica.veil.listener.EntityListener;
import com.atlantica.veil.listener.WorldListener;
import com.atlantica.veil.mask.DirtyChunkQueue;
import com.atlantica.veil.mask.SurfaceCache;
import com.atlantica.veil.mask.SurfaceWarmer;
import com.atlantica.veil.packet.VeilPacketListener;
import com.atlantica.veil.platform.Platform;
import com.atlantica.veil.reveal.RevealService;
import com.atlantica.veil.server.AntiXrayCheck;
import com.atlantica.veil.server.PlayerTicker;
import com.atlantica.veil.session.SessionRegistry;
import com.atlantica.veil.stats.Stats;
import com.atlantica.veil.visibility.VisibilityService;
import com.atlantica.veil.world.WorldInfo;
import com.atlantica.veil.world.WorldRegistry;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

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
    private SessionRegistry sessions;
    private SurfaceCache surfaces;
    private volatile SurfaceWarmer warmer;
    private DirtyChunkQueue dirty;
    private RevealService reveals;
    private VisibilityService visibility;
    private PlayerTicker ticker;
    private PacketListenerCommon packetListener;
    private ScheduledTask sessionDrainTask;
    private volatile boolean debugOverride;
    private final AtomicBoolean reloading = new AtomicBoolean();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // Always re-read from disk: /veil reload swaps the immutable snapshot
        // without touching the live FileConfiguration, so a re-enable of the same
        // instance would otherwise migrate a stale copy.
        reloadConfig();
        migrateConfig();
        config = VeilConfig.load(getConfig(), getLogger());
        stats = new Stats();
        worlds = new WorldRegistry(this);
        sessions = new SessionRegistry(this);
        surfaces = new SurfaceCache(this, stats);
        warmer = new SurfaceWarmer(this, stats);
        dirty = new DirtyChunkQueue(this);
        reveals = new RevealService(this, stats);
        visibility = new VisibilityService(this, stats);
        ticker = new PlayerTicker(this);

        packetListener = VeilPacketListener.create(this).asAbstract(PacketListenerPriority.HIGH);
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

        // Registration retry for sessions that hit the packet path before the
        // join event was processed. Global region scheduler exists on Paper,
        // Folia and Leaf and never touches a world thread.
        sessionDrainTask = getServer().getGlobalRegionScheduler()
                .runAtFixedRate(this, task -> sessions.drainPending(), 20L, 20L);

        for (Player player : getServer().getOnlinePlayers()) {
            sessions.join(player);
            ticker.start(player);
        }

        AntiXrayCheck.check(this, getLogger());

        long masked = worlds.all().stream().filter(WorldInfo::masked).count();
        getLogger().info("Enabled: " + masked + " masked world(s), depth allowance " + config.depthAllowance()
                + ", entities " + (config.entitiesEnabled() ? config.entityTargets() : "off")
                + ", " + Platform.describe() + ", " + ticker.mode()
                + (config.asyncSurfaces() ? ", surface workers " + config.asyncThreads() : ", surface workers off"));
    }

    @Override
    public void onDisable() {
        if (sessionDrainTask != null) {
            sessionDrainTask.cancel();
            sessionDrainTask = null;
        }
        if (ticker != null) {
            ticker.stopAll();
        }
        if (visibility != null) {
            visibility.unhideAll();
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
        if (sessions != null) {
            sessions.clear();
        }
    }

    /**
     * Reload without touching the disk on the calling (usually region or entity)
     * thread: config.yml is read and parsed on the async scheduler, then applied
     * on the global region thread by swapping the immutable config snapshot and
     * restarting every task. Returns false when a reload is already running.
     */
    public boolean reloadAsync(Consumer<Boolean> result) {
        if (!reloading.compareAndSet(false, true)) {
            return false;
        }
        File file = new File(getDataFolder(), "config.yml");
        if (!file.isFile()) {
            reloading.set(false);
            getLogger().warning("Config reload skipped: config.yml is missing");
            return false;
        }
        try {
            Bukkit.getAsyncScheduler().runNow(this, task -> {
                final YamlConfiguration parsed;
                try {
                    parsed = YamlConfiguration.loadConfiguration(file);
                } catch (Throwable failure) {
                    getLogger().log(Level.WARNING, "Config reload could not read config.yml", failure);
                    finishReload(result, false);
                    return;
                }
                try {
                    Bukkit.getGlobalRegionScheduler().run(this, next -> {
                        if (!isEnabled()) {
                            finishReload(result, false);
                            return;
                        }
                        try {
                            applyConfig(parsed);
                            finishReload(result, true);
                        } catch (Throwable failure) {
                            getLogger().log(Level.WARNING, "Config reload could not be applied", failure);
                            finishReload(result, false);
                        }
                    });
                } catch (Throwable unsupported) {
                    finishReload(result, false);
                }
            });
        } catch (Throwable unsupported) {
            reloading.set(false);
            return false;
        }
        return true;
    }

    private void finishReload(Consumer<Boolean> result, boolean success) {
        reloading.set(false);
        if (result == null) {
            return;
        }
        try {
            result.accept(success);
        } catch (Throwable failure) {
            getLogger().log(Level.WARNING, "Reload result handler failed", failure);
        }
    }

    /**
     * Global region thread only. Every reader sees either the old or the new
     * immutable {@link VeilConfig}; old tasks are cancelled before the new ones
     * start so nothing ticks twice.
     */
    private void applyConfig(YamlConfiguration parsed) {
        config = VeilConfig.load(parsed, getLogger());
        worlds.rebuild();
        surfaces.clear();
        reveals.clearAll();
        visibility.unhideAll();
        warmer.close();
        warmer = new SurfaceWarmer(this, stats);
        ticker.restartAll();
        stats.reset();
    }

    /**
     * 1.1.0 shipped depth-allowance 4, which left a four block cave layer
     * under every surface. Migrate it once, keeping a backup of the original.
     */
    private void migrateConfig() {
        if (!VeilConfig.migrate(getConfig(), getLogger())) {
            return;
        }
        try {
            File file = new File(getDataFolder(), "config.yml");
            if (file.isFile()) {
                Files.copy(file.toPath(), new File(getDataFolder(), "config.yml.bak-1.1.0").toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            saveConfig();
        } catch (Throwable failure) {
            getLogger().warning("Could not write config backup: " + failure.getMessage());
        }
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

    public SessionRegistry sessions() {
        return sessions;
    }

    public SurfaceCache surfaces() {
        return surfaces;
    }

    public SurfaceWarmer warmer() {
        return warmer;
    }

    public DirtyChunkQueue dirty() {
        return dirty;
    }

    public RevealService reveals() {
        return reveals;
    }

    public VisibilityService visibility() {
        return visibility;
    }

    public PlayerTicker ticker() {
        return ticker;
    }

    public boolean debug() {
        return debugOverride || config.debug();
    }

    public boolean toggleDebug() {
        debugOverride = !debug();
        return debugOverride;
    }
}
