package com.atlantica.veil.entity;

import org.bukkit.entity.Ambient;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.WaterMob;

/**
 * Coarse entity buckets used by the configuration. Everything that is not a
 * player, monster, animal or dropped item is considered misc.
 */
public enum EntityCategory {
    MONSTER,
    ANIMAL,
    ITEM,
    MISC,
    PLAYER;

    public static EntityCategory of(Entity entity) {
        if (entity instanceof Player) {
            return PLAYER;
        }
        if (entity instanceof Item || entity instanceof ExperienceOrb) {
            return ITEM;
        }
        if (entity instanceof Enemy) {
            return MONSTER;
        }
        if (entity instanceof Animals || entity instanceof WaterMob || entity instanceof Ambient) {
            return ANIMAL;
        }
        if (entity instanceof ArmorStand) {
            return MISC;
        }
        return MISC;
    }
}
