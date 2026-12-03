package io.github.spawnmap.client;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/** Client command {@code /spawnmapclient sync}: one manual re-sync, subject to the server's request rules (R13). */
final class ClientCommands {
    private ClientCommands() {
    }

    static void register(CommandDispatcher<FabricClientCommandSource> dispatcher, Supplier<String> sync) {
        dispatcher.register(literal("spawnmapclient")
            .then(literal("sync").executes(ctx -> {
                ctx.getSource().sendFeedback(Component.literal(sync.get()));
                return 1;
            })));
    }
}
