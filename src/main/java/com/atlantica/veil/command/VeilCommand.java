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

/**
 * {@code /veil} and {@code /veil status} need {@code veil.command} (default
 * true). Everything that exposes counters or changes the server — stats,
 * reload, debug — needs {@code veil.admin} (default op). A sender without the
 * required permission gets the same generic unknown-command reply as an
 * unknown subcommand, so the command list cannot be probed.
 */
public final class VeilCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("status", "stats", "reload", "debug", "help");
    private static final String UNKNOWN = "Неизвестная команда. Используй /veil help.";

    private final AtlanticaVeil plugin;

    public VeilCommand(AtlanticaVeil plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        boolean admin = sender.hasPermission("veil.admin");
        if (!sender.hasPermission("veil.command") || (!admin && !sub.equals("status") && !sub.equals("help"))) {
            sender.sendMessage(Component.text(UNKNOWN, NamedTextColor.RED));
            return true;
        }
        return switch (sub) {
            case "status" -> {
                status(sender);
                yield true;
            }
            case "stats" -> {
                stats(sender);
                yield true;
            }
            case "reload" -> {
                boolean started = plugin.reloadAsync(success -> sender.sendMessage(Component.text(
                        success ? "Configuration reloaded." : "Configuration reload failed.",
                        success ? NamedTextColor.GREEN : NamedTextColor.RED)));
                if (!started) {
                    sender.sendMessage(Component.text("Reload was not started: it is already running or config.yml is missing.",
                            NamedTextColor.YELLOW));
                }
                yield true;
            }
            case "debug" -> {
                boolean debug = plugin.toggleDebug();
                sender.sendMessage(Component.text("Debug logging " + (debug ? "enabled" : "disabled") + ".", NamedTextColor.GREEN));
                yield true;
            }
            case "help" -> {
                help(sender);
                yield true;
            }
            default -> {
                sender.sendMessage(Component.text(UNKNOWN, NamedTextColor.RED));
                yield true;
            }
        };
    }

    private void help(CommandSender sender) {
        String usage = sender.hasPermission("veil.admin")
                ? "Usage: /veil <status|stats|reload|debug|help>"
                : "Usage: /veil <status|help>";
        sender.sendMessage(Component.text(usage, NamedTextColor.YELLOW));
    }

    private void status(CommandSender sender) {
        var config = plugin.config();
        long masked = plugin.worlds().all().stream().filter(WorldInfo::masked).count();
        sender.sendMessage(Component.text("Status", NamedTextColor.AQUA));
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

        sender.sendMessage(Component.text("Stats", NamedTextColor.AQUA));
        sender.sendMessage(line("chunks masked", chunks + " (" + String.format(Locale.ROOT, "%.1f", micros) + " us avg)"));
        sender.sendMessage(line("chunks unchanged", String.valueOf(stats.chunksSkipped.sum())));
        sender.sendMessage(line("chunks fallback", String.valueOf(stats.chunksFallback.sum())));
        sender.sendMessage(line("surfaces async", stats.surfacesAsync.sum() + " / sync " + stats.surfacesSync.sum()
                + " / dropped " + stats.surfacesDropped.sum() + " / retried " + stats.surfacesRetried.sum()));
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
        if (args.length != 1 || !sender.hasPermission("veil.command")) {
            return List.of();
        }
        boolean admin = sender.hasPermission("veil.admin");
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return SUBCOMMANDS.stream()
                .filter(sub -> admin || sub.equals("status") || sub.equals("help"))
                .filter(sub -> sub.startsWith(prefix))
                .toList();
    }
}
