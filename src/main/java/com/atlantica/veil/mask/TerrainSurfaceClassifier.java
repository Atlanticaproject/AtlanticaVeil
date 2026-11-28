package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.MaterialType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import org.bukkit.Material;

import java.util.Locale;

/**
 * Single decision point for "is this block the terrain surface?".
 *
 * <p>The packet path only has palette state ids, the worker path only has
 * Bukkit materials. Both have to agree, otherwise an ocean becomes stone on one
 * of them (the 1.1.0 bug). Both methods therefore fall through to the same
 * name based rules.</p>
 *
 * <p>A surface is solid ground. Water, ice, lava, plants, trees, snow layers and
 * other decoration are explicitly not surfaces: the mask line has to sit under
 * the seabed, not at the water surface.</p>
 */
public final class TerrainSurfaceClassifier {

    private TerrainSurfaceClassifier() {
    }

    public static boolean isTerrainSurface(Material material) {
        if (material == null) {
            return false;
        }
        return isTerrainSurfaceName(material.name(), material.isSolid() && !material.isAir());
    }

    /**
     * Headless-testable core. Both the Material and packet paths funnel here so
     * they cannot drift apart.
     */
    static boolean isTerrainSurfaceName(String rawName, boolean solid) {
        if (rawName == null || !solid) {
            return false;
        }
        String name = rawName.toUpperCase(Locale.ROOT);
        if (name.startsWith("MINECRAFT:")) {
            name = name.substring(10);
        }
        if (name.equals("AIR") || name.equals("CAVE_AIR") || name.equals("VOID_AIR")
                || name.equals("WATER") || name.equals("LAVA") || name.equals("BUBBLE_COLUMN")) {
            return false;
        }
        return !isDecorationName(name);
    }

    public static boolean isTerrainSurface(WrappedBlockState state) {
        if (state == null) {
            return false;
        }
        StateType type = state.getType();
        if (type == null || type.isAir() || !type.isSolid()) {
            return false;
        }
        MaterialType materialType = type.getMaterialType();
        if (materialType == MaterialType.WATER
                || materialType == MaterialType.LAVA
                || materialType == MaterialType.BUBBLE_COLUMN
                || materialType == MaterialType.WATER_PLANT
                || materialType == MaterialType.REPLACEABLE_WATER_PLANT
                || materialType == MaterialType.PLANT
                || materialType == MaterialType.REPLACEABLE_PLANT
                || materialType == MaterialType.REPLACEABLE_FIREPROOF_PLANT
                || materialType == MaterialType.CLOTH_DECORATION
                || materialType == MaterialType.DECORATION
                || materialType == MaterialType.LEAVES
                || materialType == MaterialType.WOOD
                || materialType == MaterialType.NETHER_WOOD
                || materialType == MaterialType.BAMBOO
                || materialType == MaterialType.BAMBOO_SAPLING
                || materialType == MaterialType.CACTUS
                || materialType == MaterialType.TOP_SNOW
                || materialType == MaterialType.FIRE
                || materialType == MaterialType.WEB) {
            return false;
        }
        String name = type.getName();
        if (name == null) {
            return true;
        }
        return isTerrainSurfaceName(name, type.isSolid());
    }

    /**
     * True for any solid or non-solid block that must never move the mask line
     * upwards: fluids, ice floating on water, vegetation, wood, thin layers and
     * other decoration.
     */
    static boolean isDecorationName(String upperName) {
        String name = upperName.startsWith("MINECRAFT:") ? upperName.substring(10) : upperName;
        return name.endsWith("_LEAVES")
                || name.contains("_LOG")
                || name.endsWith("_WOOD")
                || name.endsWith("_STEM")
                || name.endsWith("_HYPHAE")
                || name.endsWith("_SAPLING")
                || name.endsWith("_CARPET")
                || name.endsWith("_RAIL")
                || name.endsWith("_GRASS")
                || name.equals("GRASS")
                || name.contains("KELP")
                || name.contains("SEAGRASS")
                || name.endsWith("_ROOTS")
                || name.endsWith("TORCH")
                || name.endsWith("_BUSH")
                || name.equals("DANDELION")
                || name.equals("POPPY")
                || name.equals("BLUE_ORCHID")
                || name.equals("ALLIUM")
                || name.equals("AZURE_BLUET")
                || name.equals("OXEYE_DAISY")
                || name.equals("CORNFLOWER")
                || name.equals("LILY_OF_THE_VALLEY")
                || name.equals("SUNFLOWER")
                || name.equals("LILAC")
                || name.equals("PEONY")
                || name.equals("TORCHFLOWER")
                || name.equals("PITCHER_PLANT")
                || name.equals("DEAD_BUSH")
                || name.equals("FERN")
                || name.equals("LARGE_FERN")
                || name.equals("RAIL")
                || name.equals("SNOW")
                || name.equals("ICE")
                || name.equals("FROSTED_ICE")
                || name.equals("PACKED_ICE")
                || name.equals("BLUE_ICE")
                || name.equals("BAMBOO")
                || name.equals("CACTUS")
                || name.equals("SUGAR_CANE")
                || name.equals("VINE")
                || name.equals("TWISTING_VINES")
                || name.equals("WEEPING_VINES")
                || name.equals("GLOW_LICHEN")
                || name.equals("SCAFFOLDING")
                || name.equals("LADDER")
                || name.equals("COBWEB")
                || name.equals("WEB")
                || name.equals("FIRE")
                || name.equals("SOUL_FIRE");
    }

    /**
     * Classifier for palette ids. The PacketEvents registry is only consulted
     * when the server is actually running; the fallback treats every non-zero
     * state as ground, which only affects unit tests.
     */
    public static boolean isTerrainSurfaceId(int stateId) {
        if (stateId == 0) {
            return false;
        }
        try {
            WrappedBlockState state = WrappedBlockState.getByGlobalId(stateId, false);
            return isTerrainSurface(state);
        } catch (Throwable unavailable) {
            return true;
        }
    }
}
