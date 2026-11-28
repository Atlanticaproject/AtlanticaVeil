package com.atlantica.veil.command;

import com.atlantica.veil.AtlanticaVeil;
import com.atlantica.veil.entity.EntityCategory;
import com.atlantica.veil.platform.Platform;
import com.atlantica.veil.world.WorldInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

public final class VeilCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("status", "stats", "reload", "debug");

    private final AtlanticaVeil plugin;

    public VeilCommand(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        return switch (sub) {
            case "status" -> {
                status(sender);
                yield true;
            }
            case "stats" -> {
                if (admin(sender)) {
                    stats(sender);
                }
                yield true;
            }
            case "reload" -> {
                if (admin(sender)) {
                    plugin.reload();
                    sender.sendMessage(Component.text("AtlanticaVeil reloaded.", NamedTextColor.GREEN));
                }
                yield true;
            }
            case "debug" -> {
                if (admin(sender)) {
                    boolean debug = plugin.toggleDebug();
                    sender.sendMessage(Component.text("Debug logging " + (debug ? "enabled" : "disabled") + ".", NamedTextColor.GREEN));
                }
                yield true;
            }
            default -> {
                sender.sendMessage(Component.text("Usage: /veil <status|stats|reload|debug>", NamedTextColor.YELLOW));
                yield true;
            }
        };
    }

    private boolean admin(CommandSender sender) {
        if (!sender.hasPermission("veil.admin")) {
            sender.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return false;
        }
        return true;
    }

    private void status(CommandSender sender) {
        var config = plugin.config();
        long masked = plugin.worlds().all().stream().filter(WorldInfo::masked).count();
        sender.sendMessage(Component.text("AtlanticaVeil " + plugin.getPluginMeta().getVersion(), NamedTextColor.AQUA));
        sender.sendMessage(line("platform", Platform.describe() + ", " + plugin.ticker().mode()));
        sender.sendMessage(line("chunks", config.maskChunks() + " (" + masked + " worlds, depth " + config.depthAllowance() + ")"));
        sender.sendMessage(line("reveal", config.revealEnabled() + " (dig " + config.digRadius() + ", ambient " + config.ambientRadius() + ")"));
        sender.sendMessage(line("entities", config.entitiesEnabled() + " " + categories()
                + " (players " + config.entityPlayers() + ", packet " + config.entityPacketLevel() + ")"));
        sender.sendMessage(line("cache", plugin.surfaces().size() + " chunks, " + plugin.dirty().pending()
                + " dirty, " + plugin.reveals().size() + " revealed"));
        sender.sendMessage(line("hidden now", String.valueOf(plugin.visibility().hiddenTotal())));
    }

    private void stats(CommandSender sender) {
        var stats = plugin.stats();
        long chunks = stats.chunksMasked.sum();
        long nanos = stats.chunkNanos.sum();
        double micros = chunks == 0 ? 0.0 : (nanos / 1_000.0) / chunks;

        sender.sendMessage(Component.text("AtlanticaVeil stats", NamedTextColor.AQUA));
        sender.sendMessage(line("chunks masked", chunks + " (" + String.format(Locale.ROOT, "%.1f", micros) + " us avg)"));
        sender.sendMessage(line("chunks unchanged", String.valueOf(stats.chunksSkipped.sum())));
        sender.sendMessage(line("surfaces async", stats.surfacesAsync.sum() + " / sync " + stats.surfacesSync.sum()
                + " / dropped " + stats.surfacesDropped.sum()));
        sender.sendMessage(line("block updates", stats.blockUpdates.sum() + " / multi " + stats.multiBlockUpdates.sum()));
        sender.sendMessage(line("block entities", String.valueOf(stats.blockEntities.sum())));
        sender.sendMessage(line("reveal blocks sent", String.valueOf(stats.revealBlocks.sum())));
        sender.sendMessage(line("entity checks", String.valueOf(stats.entityChecks.sum())));
        sender.sendMessage(line("entity hides", stats.entitiesHidden.sum() + " / shows " + stats.entitiesShown.sum()));
        sender.sendMessage(line("tickers", plugin.ticker().tracked() + " on " + Thread.currentThread().getName()));
        sender.sendMessage(line("sessions", plugin.sessions().size() + " / pending " + plugin.sessions().pending()));
    }

    private String categories() {
        StringJoiner joiner = new StringJoiner(", ");
        for (EntityCategory category : plugin.config().entityTargets()) {
            joiner.add(category.name().toLowerCase(Locale.ROOT));
        }
        return "[" + joiner + "]";
    }

    private Component line(String key, String value) {
        return Component.text(" " + key + ": ", NamedTextColor.GRAY).append(Component.text(value, NamedTextColor.WHITE));
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length != 1) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return SUBCOMMANDS.stream()
                .filter(sub -> sub.startsWith(prefix))
                .filter(sub -> sub.equals("status") || sender.hasPermission("veil.admin"))
                .toList();
    }
}
