package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.event.entity.living.LivingDestroyBlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0845: {@code net/minecraft/world/entity/boss/enderdragon/EnderDragon#checkWalls}.
 *
 * <p>Covers {@code EnderDragon.java.patch#3.1}:
 * {@code if (ForgeHooks.canEntityDestroy(this.level(), blockpos, this) && !blockstate.is(BlockTags.DRAGON_IMMUNE))}
 * exercising both {@code canEntityDestroy} (allowed / denied by {@link EntityMobGriefingEvent} /
 * canceled by {@link LivingDestroyBlockEvent}) and {@code BlockTags.DRAGON_IMMUNE} (including
 * {@code canEntityDestroy == true && blockstate.is(DRAGON_IMMUNE) == true}).
 */
public final class Q0845Scenario implements QuestionScenario {
    private static final double DRAGON_X = QuestionArena.ORIGIN.getX() + 0.5D;
    private static final double DRAGON_Y = 200.0D;
    private static final double DRAGON_Z = QuestionArena.ORIGIN.getZ() + 0.5D;
    private static final BlockPos TRIGGER_POS = new BlockPos(QuestionArena.ORIGIN.getX(), 201, QuestionArena.ORIGIN.getZ() - 1);
    private static final BlockPos TEST_POS = new BlockPos(QuestionArena.ORIGIN.getX(), 201, QuestionArena.ORIGIN.getZ());

    @Override
    public String questionId() {
        return "Q0845";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules.BooleanValue mobGriefingRule = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean origMobGriefing = mobGriefingRule.get();
        mobGriefingRule.set(true, server);

        final int[] swapCountdown = new int[]{0};
        EnderDragon dragon = createDragon(level, swapCountdown);
        final String[] currentCase = new String[]{""};
        final Event.Result[] griefingDecision = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] cancelDestroy = new boolean[]{false};
        final boolean[] swapOnTrigger = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != dragon) {
                    return;
                }
                event.setResult(griefingDecision[0]);
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", data);
            });

            events.on((LivingDestroyBlockEvent event) -> {
                if (event.getEntity() != dragon) {
                    return;
                }
                if (swapOnTrigger[0] && TRIGGER_POS.equals(event.getPos())) {
                    event.setCanceled(true);
                    swapCountdown[0] = 2;
                    return;
                }
                if (!TEST_POS.equals(event.getPos())) {
                    return;
                }
                if (cancelDestroy[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("pos", NbtJson.pos(event.getPos()));
                data.addProperty("block", BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingDestroyBlockEvent", data);
            });

            // Case 1: Stone block + Forge hooks allow -> canEntityDestroy=true && !DRAGON_IMMUNE=true -> destroyed.
            runCase(ctx, level, dragon, currentCase, griefingDecision, cancelDestroy, swapOnTrigger, swapCountdown,
                    "stone_allowed", Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(),
                    Event.Result.DEFAULT, false, false);

            // Case 2: Stone block + EntityMobGriefingEvent DENY -> canEntityDestroy=false on Forge (kept);
            // vanilla ignores event and destroys block because RULE_MOBGRIEFING is true.
            runCase(ctx, level, dragon, currentCase, griefingDecision, cancelDestroy, swapOnTrigger, swapCountdown,
                    "stone_mob_griefing_denied", Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(),
                    Event.Result.DENY, false, false);

            // Case 3: Stone block + LivingDestroyBlockEvent canceled -> canEntityDestroy=false on Forge (kept).
            runCase(ctx, level, dragon, currentCase, griefingDecision, cancelDestroy, swapOnTrigger, swapCountdown,
                    "stone_destroy_event_canceled", Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(),
                    Event.Result.DEFAULT, true, false);

            // Case 4: Obsidian (DRAGON_IMMUNE) + Forge hooks allow -> IForgeBlock.canEntityDestroy returns false -> kept.
            runCase(ctx, level, dragon, currentCase, griefingDecision, cancelDestroy, swapOnTrigger, swapCountdown,
                    "obsidian_dragon_immune", Blocks.AIR.defaultBlockState(), Blocks.OBSIDIAN.defaultBlockState(),
                    Event.Result.DEFAULT, false, false);

            // Case 5: checkWalls reads Obsidian at TEST_POS, then TEST_POS becomes Stone before
            // ForgeHooks.canEntityDestroy reads it -> canEntityDestroy=true while !blockstate.is(DRAGON_IMMUNE)=false.
            runCase(ctx, level, dragon, currentCase, griefingDecision, cancelDestroy, swapOnTrigger, swapCountdown,
                    "obsidian_swapped_after_read", Blocks.STONE.defaultBlockState(), Blocks.OBSIDIAN.defaultBlockState(),
                    Event.Result.DEFAULT, false, true);
        } finally {
            swapCountdown[0] = 0;
            level.setBlock(TRIGGER_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(TEST_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            mobGriefingRule.set(origMobGriefing, server);
            dragon.discard();
        }
    }

    private static EnderDragon createDragon(ServerLevel level, int[] swapCountdown) {
        return new EnderDragon(EntityType.ENDER_DRAGON, level) {
            @Override
            public Level level() {
                Level real = super.level();
                if (swapCountdown != null && swapCountdown[0] > 0) {
                    swapCountdown[0]--;
                    if (swapCountdown[0] == 0) {
                        real.setBlock(TEST_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
                return real;
            }
        };
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, EnderDragon dragon,
                                String[] currentCase, Event.Result[] griefingDecision, boolean[] cancelDestroy,
                                boolean[] swapOnTrigger, int[] swapCountdown,
                                String caseName, BlockState triggerBlock, BlockState placed,
                                Event.Result decision, boolean cancel, boolean doSwap) {
        currentCase[0] = caseName;
        griefingDecision[0] = decision;
        cancelDestroy[0] = cancel;
        swapOnTrigger[0] = doSwap;
        swapCountdown[0] = 0;

        level.setBlock(TRIGGER_POS, triggerBlock, Block.UPDATE_CLIENTS);
        level.setBlock(TEST_POS, placed, Block.UPDATE_CLIENTS);
        dragon.setPos(DRAGON_X, DRAGON_Y, DRAGON_Z);
        dragon.setYRot(0.0F);
        dragon.yBodyRot = 0.0F;
        dragon.setXRot(0.0F);
        dragon.yRotA = 0.0F;
        dragon.setDeltaMovement(Vec3.ZERO);
        dragon.inWall = false;
        dragon.getPhaseManager().setPhase(EnderDragonPhase.HOVERING);

        dragon.aiStep();

        BlockState after = level.getBlockState(TEST_POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("afterBlock", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
        out.addProperty("destroyed", after.isAir());
        out.addProperty("inWall", dragon.inWall);
        ctx.recordReturn("EnderDragon.checkWalls", out);
    }
}
