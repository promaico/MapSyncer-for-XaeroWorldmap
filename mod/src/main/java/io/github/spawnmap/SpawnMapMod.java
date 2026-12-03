package io.github.spawnmap;

import com.mapsyncer.util.DimensionPathMapping;
import io.github.spawnmap.net.Payloads;
import io.github.spawnmap.server.GenerationService;
import io.github.spawnmap.server.ServerRuntime;
import io.github.spawnmap.server.SpawnMapCommands;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;

import java.util.UUID;

/**
 * Common entrypoint. Registers the spawnmap:* payload types (network codecs only; nothing goes into a game registry,
 * so vanilla clients can join) and wires the server events to {@link ServerRuntime}. Must not reference client classes.
 */
public final class SpawnMapMod implements ModInitializer {
    @Override
    public void onInitialize() {
        DimensionPathMapping.getInstance().initialize(26);

        PayloadTypeRegistry.clientboundPlay().register(Payloads.Hello.TYPE, Payloads.Hello.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Part.TYPE, Payloads.Part.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Done.TYPE, Payloads.Done.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payloads.Request.TYPE, Payloads.Request.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(Payloads.Request.TYPE, (payload, context) -> {
            byte[] bytes = payload.bytes();
            onServerThread(context.server(), () -> {
                if (!context.player().isRemoved()) {
                    ServerRuntime.get().onRequestBytes(context.player(), bytes);
                }
            });
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> ServerRuntime.get().onServerStarted(server));
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
            SpawnMapCommands.register(dispatcher));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            // Generation first: its executor is stopped before the runtime forgets the world directory.
            GenerationService.get().onServerStopping();
            SpawnMapCommands.onServerStopping();
            ServerRuntime.get().onServerStopping();
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
            onServerThread(server, () -> ServerRuntime.get().onJoin(handler.player)));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.player.getUUID();
            onServerThread(server, () -> ServerRuntime.get().onLeave(id));
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> ServerRuntime.get().tick());
    }

    private static void onServerThread(MinecraftServer server, Runnable task) {
        if (server.isSameThread()) {
            task.run();
        } else {
            server.execute(task);
        }
    }
}
