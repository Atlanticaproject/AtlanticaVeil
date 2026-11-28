package com.atlantica.veil.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VeilConfigTest {

    private static VeilConfig load(YamlConfiguration cfg) {
        return VeilConfig.load(cfg, Logger.getLogger("VeilConfigTest"));
    }

    @Test
    void readsThePerTickVisibilityBudgets() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("entities.player-checks-per-tick", 64);
        cfg.set("entities.visibility-cache-ticks", 3);

        VeilConfig config = load(cfg);

        assertEquals(64, config.playerChecksPerTick());
        assertEquals(3, config.entityCacheTicks());
    }

    @Test
    void clampsVisibilityBudgetsInsteadOfFailing() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("entities.player-checks-per-tick", 0);
        cfg.set("entities.visibility-cache-ticks", 10_000);

        VeilConfig config = load(cfg);

        assertEquals(1, config.playerChecksPerTick());
        assertEquals(40, config.entityCacheTicks());
    }
}
