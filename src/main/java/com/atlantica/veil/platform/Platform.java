package com.atlantica.veil.platform;

import org.bukkit.Bukkit;

/**
 * Best effort platform label for logs and {@code /veil stats}. All checks are
 * reflective so the plugin keeps loading on any Paper 26.x server.
 */
public final class Platform {

    private Platform() {
    }

    public static String describe() {
        if (folia()) {
            return "Folia";
        }
        Boolean pwt = parallelWorldTicking();
        if (pwt != null) {
            return pwt ? "Leaf (parallel world ticking)" : "Leaf";
        }
        return "Paper";
    }

    public static boolean folia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    /**
     * @return the Leaf flag when the server is Leaf, otherwise {@code null}
     */
    public static Boolean parallelWorldTicking() {
        try {
            Object value = Bukkit.getServer().getClass().getMethod("isParallelWorldTickingEnabled").invoke(Bukkit.getServer());
            return value instanceof Boolean flag ? flag : Boolean.FALSE;
        } catch (ReflectiveOperationException | RuntimeException notLeaf) {
            return null;
        }
    }
}
