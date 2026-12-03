package io.github.spawnmap.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * {@code /spawnmap status|generate|enable|disable|reload}. Every node requires {@code spawnmap.admin}
 * (fallback OP level 2). Brigadier executes commands on the server thread, so all state here is server-thread only.
 */
public final class SpawnMapCommands {
    public static final String PERMISSION = "spawnmap.admin";
    static final long CONFIRM_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final String DIM_ARG = "dimension";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault());

    private record Pending(String dimension, long expiresAtNanos) {
    }

    /** Pending generate confirmations, keyed by the source (player UUID or console name). Server thread only. */
    private static final Map<String, Pending> PENDING = new HashMap<>();

    private SpawnMapCommands() {
    }

    private static Predicate<CommandSourceStack> admin() {
        return Permissions.require(PERMISSION, PermissionLevel.GAMEMASTERS);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(String name) {
        return Commands.literal(name).requires(admin());
    }

    private static final SuggestionProvider<CommandSourceStack> CONFIGURED_DIMENSIONS = (ctx, builder) -> {
        ServerConfig config = ServerRuntime.get().config();
        Iterable<String> dims = config == null ? List.of() : config.areas().keySet();
        return SharedSuggestionProvider.suggest(dims, builder);
    };

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("spawnmap")
            .then(literal("status").executes(SpawnMapCommands::status))
            .then(literal("generate")
                .then(Commands.argument(DIM_ARG, IdentifierArgument.id()).requires(admin())
                    .suggests(CONFIGURED_DIMENSIONS)
                    .executes(ctx -> generate(ctx, false))
                    .then(literal("confirm").executes(ctx -> generate(ctx, true)))))
            .then(literal("enable")
                .then(Commands.argument(DIM_ARG, IdentifierArgument.id()).requires(admin())
                    .suggests(CONFIGURED_DIMENSIONS)
                    .executes(ctx -> setEnabled(ctx, true))))
            .then(literal("disable")
                .then(Commands.argument(DIM_ARG, IdentifierArgument.id()).requires(admin())
                    .suggests(CONFIGURED_DIMENSIONS)
                    .executes(ctx -> setEnabled(ctx, false))))
            .then(literal("reload").executes(SpawnMapCommands::reload)));
    }

    /** SERVER_STOPPING: forget pending confirmations. */
    public static void onServerStopping() {
        PENDING.clear();
    }

    // ------------------------------------------------------------------ handlers

    private static int status(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!dedicated(source)) {
            return 0;
        }
        ServerRuntime runtime = ServerRuntime.get();
        StringBuilder sb = new StringBuilder("SpawnMap-Status:");
        sb.append("\n  Aktiv: ").append(runtime.isActive() ? "ja" : "nein (Konfiguration ungültig?)");
        Set<String> enabled = runtime.enabledDimensions();
        sb.append("\n  Freigeschaltet: ").append(enabled.isEmpty() ? "keine" : String.join(", ", enabled));
        ServerConfig config = runtime.config();
        if (config != null && runtime.worldDir() != null) {
            Manifest manifest = Manifest.load(CachePaths.manifestFile(runtime.worldDir()));
            for (String dim : config.areas().keySet()) {
                Manifest.DimensionManifest m = manifest.dimensions().get(dim);
                sb.append("\n  ").append(dim).append(enabled.contains(dim) ? " [an]" : " [aus]").append(": ");
                if (m == null) {
                    sb.append("noch nicht erzeugt");
                } else {
                    sb.append(m.regions().size()).append(" Dateien, erzeugt ")
                        .append(TIME.format(Instant.ofEpochMilli(m.generatedAtEpochMs())));
                    if (!m.area().equals(config.areas().get(dim))) {
                        sb.append(" (Gebiet geändert, bitte neu erzeugen)");
                    }
                }
            }
        }
        String generation = GenerationService.get().status();
        sb.append("\n  Erzeugung: ").append(generation == null ? "keine" : generation);
        sb.append("\n  Aktive Lieferungen: ").append(runtime.activeDeliveries());
        String text = sb.toString();
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int generate(CommandContext<CommandSourceStack> ctx, boolean confirm) {
        CommandSourceStack source = ctx.getSource();
        if (!dedicated(source)) {
            return 0;
        }
        String dimension = configuredDimension(ctx);
        if (dimension == null) {
            return 0;
        }
        GenerationService generation = GenerationService.get();
        if (generation.isRunning()) {
            source.sendFailure(Component.literal("Es läuft bereits eine Erzeugung: " + generation.status()
                + ". Bitte warten, bis sie fertig ist."));
            return 0;
        }
        String key = sourceKey(source);
        long now = System.nanoTime();
        if (!confirm) {
            PENDING.put(key, new Pending(dimension, now + CONFIRM_WINDOW_NANOS));
            long regions = ServerRuntime.get().config().areas().get(dimension).regionCount();
            String text = "Achtung: '/spawnmap generate " + dimension + "' speichert zuerst alle Chunks und liest dann bis zu "
                + regions + " Regionsdateien ein. Die vorhandenen SpawnMap-Daten dieser Dimension werden danach ersetzt."
                + "\nZum Bestätigen innerhalb von 60 Sekunden: /spawnmap generate " + dimension + " confirm";
            source.sendSuccess(() -> Component.literal(text), false);
            return 1;
        }
        Pending pending = PENDING.get(key);
        if (pending == null || !pending.dimension().equals(dimension) || now - pending.expiresAtNanos() > 0) {
            if (pending != null && now - pending.expiresAtNanos() > 0) {
                PENDING.remove(key);
            }
            source.sendFailure(Component.literal("Keine gültige Bestätigung offen. Bitte zuerst '/spawnmap generate "
                + dimension + "' ausführen und dann innerhalb von 60 Sekunden bestätigen."));
            return 0;
        }
        PENDING.remove(key);
        ResourceKey<Level> levelKey = ResourceKey.create(Registries.DIMENSION, Identifier.parse(dimension));
        return generation.generate(levelKey, source) ? 1 : 0;
    }

    private static int setEnabled(CommandContext<CommandSourceStack> ctx, boolean enabled) {
        CommandSourceStack source = ctx.getSource();
        if (!dedicated(source)) {
            return 0;
        }
        String dimension = configuredDimension(ctx);
        if (dimension == null) {
            return 0;
        }
        try {
            ServerRuntime.get().setDimensionEnabled(dimension, enabled);
        } catch (IOException e) {
            ServerRuntime.LOGGER.error("[SpawnMap] state.json konnte nicht geschrieben werden.", e);
            source.sendFailure(Component.literal("Zustand konnte nicht gespeichert werden: " + e.getMessage()));
            return 0;
        } catch (IllegalStateException | IllegalArgumentException e) {
            source.sendFailure(Component.literal("Änderung nicht möglich: SpawnMap ist nicht aktiv oder "
                + dimension + " ist nicht konfiguriert."));
            return 0;
        }
        String text = enabled
            ? "SpawnMap: " + dimension + " ist jetzt freigeschaltet."
            : "SpawnMap: " + dimension + " ist jetzt gesperrt; laufende Lieferungen dieser Dimension wurden abgebrochen.";
        ServerRuntime.LOGGER.info("[SpawnMap] {} (durch {})", text, source.getTextName());
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!dedicated(source)) {
            return 0;
        }
        try {
            ServerRuntime.get().reloadConfig();
        } catch (ConfigException e) {
            ServerRuntime.LOGGER.error("[SpawnMap] Neuladen fehlgeschlagen: {}", e.getMessage());
            source.sendFailure(Component.literal("Konfiguration ungültig, die bisherige bleibt aktiv: " + e.getMessage()));
            return 0;
        } catch (RuntimeException e) {
            ServerRuntime.LOGGER.error("[SpawnMap] Neuladen fehlgeschlagen.", e);
            source.sendFailure(Component.literal("Neuladen fehlgeschlagen: " + e));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("SpawnMap: Konfiguration neu geladen. Freigeschaltet: "
            + ServerRuntime.get().enabledDimensions()), false);
        return 1;
    }

    // ------------------------------------------------------------------ helpers

    private static boolean dedicated(CommandSourceStack source) {
        if (!source.getServer().isDedicatedServer()) {
            source.sendFailure(Component.literal("SpawnMap läuft nur auf Dedicated Servern; hier ist es inaktiv."));
            return false;
        }
        return true;
    }

    /** The dimension argument if it is configured; otherwise sends a German failure and returns null. */
    private static String configuredDimension(CommandContext<CommandSourceStack> ctx) {
        String dimension = IdentifierArgument.getId(ctx, DIM_ARG).toString();
        ServerConfig config = ServerRuntime.get().config();
        if (config == null) {
            ctx.getSource().sendFailure(Component.literal(
                "SpawnMap ist nicht aktiv (Konfiguration ungültig?). Bitte Konfiguration prüfen und '/spawnmap reload' ausführen."));
            return null;
        }
        if (!config.areas().containsKey(dimension)) {
            ctx.getSource().sendFailure(Component.literal("Für " + dimension
                + " ist in der Konfiguration kein Gebiet festgelegt. Konfiguriert: " + config.areas().keySet()));
            return null;
        }
        return dimension;
    }

    /** Player UUID, or the source name for non-entity sources (server console, RCON, command blocks). */
    private static String sourceKey(CommandSourceStack source) {
        Entity entity = source.getEntity();
        return entity != null ? entity.getUUID().toString() : "console:" + source.getTextName();
    }
}
