package com.atlantica.veil.mask;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Material.isSolid() needs a live server registry, so the headless suite tests
 * the shared name rules that both the Material and packet paths use.
 */
class TerrainSurfaceClassifierTest {

    private static boolean solid(String name) {
        return TerrainSurfaceClassifier.isTerrainSurfaceName(name, true);
    }

    @Test
    void solidGroundIsSurface() {
        assertTrue(solid("STONE"));
        assertTrue(solid("DEEPSLATE"));
        assertTrue(solid("SAND"));
        assertTrue(solid("GRAVEL"));
        assertTrue(solid("GRASS_BLOCK"));
        assertTrue(solid("DIRT"));
        assertTrue(solid("END_STONE"));
        assertTrue(solid("NETHERRACK"));
        assertTrue(solid("minecraft:stone"));
    }

    @Test
    void waterAndLavaAreNeverSurface() {
        assertFalse(solid("WATER"));
        assertFalse(solid("LAVA"));
        assertFalse(solid("BUBBLE_COLUMN"));
        assertFalse(solid("ICE"));
        assertFalse(solid("BLUE_ICE"));
        assertFalse(solid("FROSTED_ICE"));
    }

    @Test
    void decorationIsNeverSurface() {
        assertFalse(solid("OAK_LEAVES"));
        assertFalse(solid("OAK_LOG"));
        assertFalse(solid("OAK_WOOD"));
        assertFalse(solid("KELP"));
        assertFalse(solid("KELP_PLANT"));
        assertFalse(solid("SEAGRASS"));
        assertFalse(solid("TALL_SEAGRASS"));
        assertFalse(solid("SHORT_GRASS"));
        assertFalse(solid("SNOW"));
        assertFalse(solid("SUGAR_CANE"));
        assertFalse(solid("BAMBOO"));
        assertFalse(solid("CRIMSON_STEM"));
        assertFalse(solid("MANGROVE_ROOTS"));
        assertFalse(solid("WHITE_CARPET"));
    }

    @Test
    void nonSolidAndAirAreNotSurface() {
        assertFalse(TerrainSurfaceClassifier.isTerrainSurfaceName("STONE", false));
        assertFalse(solid("AIR"));
        assertFalse(solid("CAVE_AIR"));
        assertFalse(solid("VOID_AIR"));
        assertFalse(TerrainSurfaceClassifier.isTerrainSurfaceName(null, true));
    }
}
