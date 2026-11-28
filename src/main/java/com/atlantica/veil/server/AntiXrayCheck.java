package com.atlantica.veil.server;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.logging.Logger;

/**
 * Paper's engine-mode 2 replaces hidden blocks with random ores before the
 * packet ever reaches us. That makes deterministic masking impossible, so we
 * say so loudly instead of silently producing a half-masked world.
 */
public final class AntiXrayCheck {

    private AntiXrayCheck() {
    }

    public static void check(Plugin plugin, Logger log) {
        File defaults = new File(plugin.getServer().getWorldContainer(), "config/paper-world-defaults.yml");
        warnIfEngineModeTwo(defaults, "paper-world-defaults.yml", log);

        for (var world : plugin.getServer().getWorlds()) {
            File file = new File(world.getWorldFolder(), "paper-world.yml");
            warnIfEngineModeTwo(file, world.getName() + "/paper-world.yml", log);
        }
    }

    private static void warnIfEngineModeTwo(File file, String label, Logger log) {
        if (!file.isFile()) {
            return;
        }
        try {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            int mode = yaml.getInt("anticheat.anti-xray.engine-mode", 1);
            if (mode == 2) {
                log.warning("Paper anti-xray engine-mode 2 found in " + label
                        + ". AtlanticaVeil needs engine-mode 1: mode 2 randomises ores before the packet"
                        + " is sent, so masking cannot be deterministic. Set engine-mode: 1.");
            }
        } catch (Throwable failure) {
            log.warning("Could not read " + label + ": " + failure.getMessage());
        }
    }
}
