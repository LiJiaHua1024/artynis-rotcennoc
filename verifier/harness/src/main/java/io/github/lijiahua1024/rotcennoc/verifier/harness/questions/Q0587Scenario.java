package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Q0587: {@code net/minecraft/server/level/ServerPlayer#teleportTo(ServerLevel, double, double, double, float, float)}.
 *
 * <p>Covers all 4 Forge edits in {@code ServerPlayer.java.patch#17.1-#17.4}:
 * <ol>
 *   <li>#17.1: {@code ForgeHooks.onTravelToDimension} cancellation gate</li>
 *   <li>#17.2: {@code this.revive()} (reviving entity capability validity after removal)</li>
 *   <li>#17.3: {@code this.gameMode.setLevel(targetLevel)}</li>
 *   <li>#17.4: {@code ForgeEventFactory.firePlayerChangedDimensionEvent}</li>
 * </ol>
 */
public final class Q0587Scenario implements QuestionScenario {
    private static final String PLAYER_NAME = "Q0587Player";
    private static final UUID STALE_PLAYER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000587");
    private static final ResourceLocation CAP_KEY = new ResourceLocation(TestMod.MOD_ID, "q0587_revive_probe");
    private static final BlockPos MARKER_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0587";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerLevel nether = server.getLevel(Level.NETHER);
        if (nether == null) {
            JsonObject missing = new JsonObject();
            missing.addProperty("netherMissing", true);
            ctx.recordReturn("ServerPlayer.teleportTo", missing);
            return;
        }
        QuestionArena.ensureArenaLoaded(nether, List.of(MARKER_POS));

        final TestCounterCapability.Impl counter = new TestCounterCapability.Impl(7);
        final LazyOptional<TestCounterCapability.ITestCounter> holder = LazyOptional.of(() -> counter);
        final boolean[] attachingTarget = new boolean[]{false};
        final boolean[] capQueried = new boolean[]{false};
        final Consumer<AttachCapabilitiesEvent<Entity>> attachListener = event -> {
            // Entity.<init> fires AttachCapabilitiesEvent before Player.<init> assigns gameProfile.
            if (attachingTarget[0] && event.getObject() instanceof ServerPlayer) {
                event.addCapability(CAP_KEY, new ICapabilityProvider() {
                    @Override
                    public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                        if (cap == TestCounterCapability.CAPABILITY) {
                            capQueried[0] = true;
                            return holder.cast();
                        }
                        return LazyOptional.empty();
                    }
                });
            }
        };

        final String[] currentCase = new String[]{""};
        final boolean[] cancelTravel = new boolean[]{false};
        ServerPlayer player = null;
        ServerPlayer staleGameModePlayer = null;
        MinecraftForge.EVENT_BUS.addGenericListener(Entity.class, attachListener);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            attachingTarget[0] = true;
            try {
                player = QuestionArena.createFakePlayer(
                        server, level, PLAYER_NAME, MARKER_POS, GameType.CREATIVE, ctx);
            } finally {
                attachingTarget[0] = false;
            }
            final ServerPlayer targetPlayer = player;

            events.on((EntityTravelToDimensionEvent event) -> {
                if (event.getEntity() != targetPlayer) {
                    return;
                }
                if (cancelTravel[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("dimension", event.getDimension().location().toString());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("EntityTravelToDimensionEvent", data);
            });

            events.on((PlayerEvent.PlayerChangedDimensionEvent event) -> {
                if (event.getEntity() != targetPlayer) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("from", event.getFrom().location().toString());
                data.addProperty("to", event.getTo().location().toString());
                ctx.recordEvent("PlayerChangedDimensionEvent", data);
            });

            // Case 1: Same-dimension teleport hits if (target == this.level()).
            currentCase[0] = "same_dim";
            cancelTravel[0] = false;
            targetPlayer.teleportTo(level, MARKER_POS.getX() + 1.5, MARKER_POS.getY(), MARKER_POS.getZ() + 1.5, 45.0F, 15.0F);
            recordState(ctx, currentCase[0], targetPlayer, capQueried);

            // Case 2 (#17.1): Cross-dimension teleport canceled by EntityTravelToDimensionEvent.
            currentCase[0] = "cross_dim_canceled";
            cancelTravel[0] = true;
            targetPlayer.teleportTo(nether, MARKER_POS.getX() + 0.5, MARKER_POS.getY(), MARKER_POS.getZ() + 0.5, 0.0F, 0.0F);
            recordState(ctx, currentCase[0], targetPlayer, capQueried);

            // Case 3 (#17.1 + #17.2 + #17.4): Allowed cross-dimension teleport revives caps and fires event.
            currentCase[0] = "cross_dim_allowed";
            cancelTravel[0] = false;
            targetPlayer.teleportTo(nether, MARKER_POS.getX() + 0.5, MARKER_POS.getY(), MARKER_POS.getZ() + 0.5, 90.0F, 0.0F);
            recordState(ctx, currentCase[0], targetPlayer, capQueried);

            // Case 4: Plain ServerPlayer destroyBlock after teleport (setServerLevel already updates gameMode).
            level.setBlock(MARKER_POS, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
            nether.setBlock(MARKER_POS, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
            boolean destroyed = targetPlayer.gameMode.destroyBlock(MARKER_POS);
            JsonObject breakOut = new JsonObject();
            breakOut.addProperty("case", "gamemode_destroy_after_teleport");
            breakOut.addProperty("destroyed", destroyed);
            breakOut.addProperty("overworldBlock",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(MARKER_POS).getBlock()).toString());
            breakOut.addProperty("netherBlock",
                    BuiltInRegistries.BLOCK.getKey(nether.getBlockState(MARKER_POS).getBlock()).toString());
            ctx.recordReturn("ServerPlayer.teleportTo", breakOut);

            // Case 5 (#17.3): Subclass overriding setServerLevel to skip gameMode.setLevel isolates the
            // Forge-added this.gameMode.setLevel(target) call in teleportTo.
            staleGameModePlayer = new ServerPlayer(server, level, new GameProfile(STALE_PLAYER_UUID, "Q0587StalePlayer")) {
                @Override
                public void setServerLevel(ServerLevel target) {
                    this.setLevel(target);
                }
            };
            RecordingPacketListener.attach(server, staleGameModePlayer, ctx, false);
            staleGameModePlayer.setPos(MARKER_POS.getX() + 0.5, MARKER_POS.getY(), MARKER_POS.getZ() + 0.5);
            staleGameModePlayer.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            staleGameModePlayer.teleportTo(nether, MARKER_POS.getX() + 0.5, MARKER_POS.getY(), MARKER_POS.getZ() + 0.5, 0.0F, 0.0F);
            level.setBlock(MARKER_POS, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
            nether.setBlock(MARKER_POS, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
            boolean staleDestroyed = staleGameModePlayer.gameMode.destroyBlock(MARKER_POS);
            JsonObject staleBreakOut = new JsonObject();
            staleBreakOut.addProperty("case", "gamemode_destroy_stale_setserverlevel");
            staleBreakOut.addProperty("destroyed", staleDestroyed);
            staleBreakOut.addProperty("overworldBlock",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(MARKER_POS).getBlock()).toString());
            staleBreakOut.addProperty("netherBlock",
                    BuiltInRegistries.BLOCK.getKey(nether.getBlockState(MARKER_POS).getBlock()).toString());
            ctx.recordReturn("ServerPlayer.teleportTo", staleBreakOut);
        } finally {
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 3);
            nether.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 3);
            if (player != null) {
                player.serverLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            if (staleGameModePlayer != null) {
                staleGameModePlayer.serverLevel().removePlayerImmediately(staleGameModePlayer, Entity.RemovalReason.DISCARDED);
            }
            holder.invalidate();
            MinecraftForge.EVENT_BUS.unregister(attachListener);
        }
    }

    private static void recordState(ScenarioContext ctx, String caseName, ServerPlayer player, boolean[] capQueried) {
        capQueried[0] = false;
        LazyOptional<TestCounterCapability.ITestCounter> opt =
                player.getCapability(TestCounterCapability.CAPABILITY, null);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dimension", player.level().dimension().location().toString());
        out.add("pos", NbtJson.vec3(player.position()));
        out.addProperty("removed", player.isRemoved());
        out.addProperty("capQueried", capQueried[0]);
        out.addProperty("capPresent", opt.isPresent());
        out.addProperty("capValue", opt.map(TestCounterCapability.ITestCounter::getValue).orElse(-1));
        ctx.recordReturn("ServerPlayer.teleportTo", out);
    }
}
