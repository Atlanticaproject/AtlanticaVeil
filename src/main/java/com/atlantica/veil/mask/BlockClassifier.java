package com.atlantica.veil.mask;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

/**
 * Classifies raw palette state ids into "air", "terrain surface" and
 * "decoration". Results are cached per id, because a single chunk performs a
 * few thousand lookups and the underlying PE registry access is not free.
 */
public final class BlockClassifier {

    private static final byte UNKNOWN = 0;
    private static final byte AIR = 1;
    private static final byte SURFACE = 2;
    private static final byte DECORATION = 3;
    private static final byte OTHER = 4;
    private static final int CACHE_LIMIT = 1 << 16;

    private static final byte[] CACHE = new byte[CACHE_LIMIT];
    private static volatile ClientVersion version;

    private BlockClassifier() {
    }

    public static void version(ClientVersion clientVersion) {
        version = clientVersion;
    }

    public static boolean isSurface(int stateId) {
        return classify(stateId) == SURFACE;
    }

    public static boolean isAir(int stateId) {
        return classify(stateId) == AIR;
    }

    private static byte classify(int id) {
        if (id < 0) {
            return OTHER;
        }
        if (id < CACHE_LIMIT) {
            byte cached = CACHE[id];
            if (cached != UNKNOWN) {
                return cached;
            }
        }
        byte result = compute(id);
        if (id < CACHE_LIMIT) {
            CACHE[id] = result;
        }
        return result;
    }

    private static byte compute(int id) {
        try {
            ClientVersion clientVersion = version;
            WrappedBlockState state = clientVersion == null
                    ? WrappedBlockState.getByGlobalId(id)
                    : WrappedBlockState.getByGlobalId(clientVersion, id, false);
            if (state.getType().isAir()) {
                return AIR;
            }
            if (isDecoration(state.getType().getName())) {
                return DECORATION;
            }
            return state.getType().isSolid() ? SURFACE : OTHER;
        } catch (Throwable ignored) {
            return OTHER;
        }
    }

    /**
     * Trees, mushrooms and similar column-raising blocks are not ground: using
     * them would push the mask line above the grass and hide the surface layer.
     */
    private static boolean isDecoration(String rawName) {
        if (rawName == null) {
            return false;
        }
        String name = rawName.startsWith("minecraft:") ? rawName.substring(10) : rawName;
        return name.endsWith("leaves")
                || name.endsWith("_log")
                || name.endsWith("_wood")
                || name.endsWith("_stem")
                || name.endsWith("_hyphae")
                || name.equals("bamboo")
                || name.equals("cactus");
    }
}
