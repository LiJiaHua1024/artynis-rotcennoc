package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Q0393: {@code net/minecraft/commands/arguments/EntityArgument#listSuggestions}.
 *
 * <p>Covers {@code patches/net/minecraft/commands/arguments/EntityArgument.java.patch#1.1}:
 * {@code ForgeHooks.canUseEntitySelectors(sharedsuggestionprovider)} instead of {@code hasPermission(2)}.
 * Uses a {@link CommandSourceStack} with permission level 0 backed by a {@link ServerPlayer}
 * whose {@code hasPermissions(2)} returns {@code true} so Forge's {@code PermissionAPI} path
 * diverges from vanilla's {@code sharedsuggestionprovider.hasPermission(2)}.
 */
public final class Q0393Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0393";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("q0393")
                .then(RequiredArgumentBuilder.<CommandSourceStack, EntitySelector>argument("target", EntityArgument.entities())
                        .executes(c -> 1)));

        UUID opUuid = UUID.nameUUIDFromBytes("artynis-q0393-op".getBytes(StandardCharsets.UTF_8));
        ServerPlayer opPlayer = new ServerPlayer(server, level, new GameProfile(opUuid, "Q0393Op")) {
            @Override
            public boolean hasPermissions(int perm) {
                return perm <= 2;
            }
        };
        RecordingPacketListener.attach(server, opPlayer, ctx, false);

        UUID lowUuid = UUID.nameUUIDFromBytes("artynis-q0393-low".getBytes(StandardCharsets.UTF_8));
        ServerPlayer lowPlayer = new ServerPlayer(server, level, new GameProfile(lowUuid, "Q0393Low")) {
            @Override
            public boolean hasPermissions(int perm) {
                return false;
            }
        };
        RecordingPacketListener.attach(server, lowPlayer, ctx, false);

        CommandSourceStack sourcePerm0WithOpPlayer = new CommandSourceStack(
                opPlayer, Vec3.ZERO, Vec2.ZERO, level, 0, "q0393_perm0_op",
                Component.literal("q0393_perm0_op"), server, opPlayer);
        CommandSourceStack sourcePerm0WithLowPlayer = new CommandSourceStack(
                lowPlayer, Vec3.ZERO, Vec2.ZERO, level, 0, "q0393_perm0_low",
                Component.literal("q0393_perm0_low"), server, lowPlayer);
        CommandSourceStack sourcePerm2Null = new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 2, "q0393_perm2",
                Component.literal("q0393_perm2"), server, null);

        recordSuggestions(dispatcher, "perm0_op_player", sourcePerm0WithOpPlayer, ctx);
        recordSuggestions(dispatcher, "perm0_low_player", sourcePerm0WithLowPlayer, ctx);
        recordSuggestions(dispatcher, "perm2_null", sourcePerm2Null, ctx);
    }

    private static void recordSuggestions(CommandDispatcher<CommandSourceStack> dispatcher, String caseName,
                                          CommandSourceStack source, ScenarioContext ctx) {
        ParseResults<CommandSourceStack> parse = dispatcher.parse("q0393 @", source);
        Suggestions suggestions = dispatcher.getCompletionSuggestions(parse).join();
        List<String> texts = new ArrayList<>();
        for (Suggestion s : suggestions.getList()) {
            texts.add(s.getText());
        }
        Collections.sort(texts);
        JsonArray arr = new JsonArray();
        for (String t : texts) {
            arr.add(t);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasSelectorA", texts.contains("@a"));
        out.add("suggestions", arr);
        ctx.recordReturn("EntityArgument.listSuggestions", out);
    }
}
