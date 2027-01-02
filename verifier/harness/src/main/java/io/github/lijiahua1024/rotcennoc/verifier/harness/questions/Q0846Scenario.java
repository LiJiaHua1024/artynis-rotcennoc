package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.event.entity.living.LivingDestroyBlockEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0846: {@code net/minecraft/world/entity/boss/wither/WitherBoss#m_8024_} (customServerAiStep).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/entity/boss/wither/WitherBoss.java.patch}:
 * <ul>
 *   <li>#1.1: {@code ForgeEventFactory.getMobGriefingEvent(level, this)}</li>
 *   <li>#2.1: {@code state.canEntityDestroy(...) && ForgeEventFactory.onEntityDestroyBlock(...)}</li>
 * </ul>
 */
public final class Q0846Scenario implements QuestionScenario {
    private static final ResourceLocation PROTECTED_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0846_wither_proof_block");
    private static final UUID WITHER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000846");
    private static final BlockPos WITHER_POS = QuestionArena.ORIGIN;
    private static final BlockPos STONE_POS = WITHER_POS.offset(1, 1, 0);
    private static final BlockPos PROTECTED_POS = WITHER_POS.offset(-1, 1, 0);

    @Override
    public String questionId() {
        return "Q0846";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block protectedBlock = getOrRegisterProtectedBlock();
        GameRules.BooleanValue griefRule = server.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean prevGrief = griefRule.get();
        griefRule.set(true, server);

        TestWither wither = new TestWither(level);
        wither.setUUID(WITHER_UUID);
        wither.setNoAi(true);
        wither.setNoGravity(true);
        wither.setPos(WITHER_POS.getX() + 0.5, WITHER_POS.getY(), WITHER_POS.getZ() + 0.5);
        level.addFreshEntity(wither);

        final String[] currentCase = new String[]{""};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] cancelDestroy = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != wither || currentCase[0].isEmpty()) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("resultSet", griefResult[0].name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            events.on((LivingDestroyBlockEvent event) -> {
                if (event.getEntity() != wither || currentCase[0].isEmpty()) {
                    return;
                }
                if (cancelDestroy[0]) {
                    event.setCanceled(true);
                }
                if (event.getPos().equals(STONE_POS) || event.getPos().equals(PROTECTED_POS)) {
                    JsonObject ev = new JsonObject();
                    ev.addProperty("case", currentCase[0]);
                    ev.addProperty("block", BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString());
                    ev.addProperty("canceled", event.isCanceled());
                    ctx.recordEvent("LivingDestroyBlockEvent", ev);
                }
            });

            // Case 1 (#1.1): mob griefing denied via event -> stone remains intact on Forge.
            runCase(level, ctx, wither, protectedBlock, currentCase, griefResult, cancelDestroy,
                    "grief_event_denied", Event.Result.DENY, false);

            // Case 2 (#2.1): destroy event canceled -> stone remains intact on Forge.
            runCase(level, ctx, wither, protectedBlock, currentCase, griefResult, cancelDestroy,
                    "destroy_event_canceled", Event.Result.ALLOW, true);

            // Case 3 (#2.1): destroy allowed -> stone breaks, custom canEntityDestroy=false survives.
            runCase(level, ctx, wither, protectedBlock, currentCase, griefResult, cancelDestroy,
                    "destroy_allowed_with_protected", Event.Result.ALLOW, false);
        } finally {
            griefRule.set(prevGrief, server);
            wither.discard();
            clearDrops(level);
            level.setBlock(STONE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(PROTECTED_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, TestWither wither, Block protectedBlock,
                                String[] currentCase, Event.Result[] griefResult, boolean[] cancelDestroy,
                                String caseName, Event.Result setGrief, boolean doCancelDestroy) {
        level.setBlock(STONE_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(PROTECTED_POS, protectedBlock.defaultBlockState(), Block.UPDATE_CLIENTS);
        clearDrops(level);
        wither.setHealth(wither.getMaxHealth());
        wither.invulnerableTime = 0;

        currentCase[0] = "";
        wither.hurt(level.damageSources().generic(), 1.0F);
        griefResult[0] = setGrief;
        cancelDestroy[0] = doCancelDestroy;
        currentCase[0] = caseName;
        for (int i = 0; i < 20; i++) {
            wither.invokeCustomServerAiStep();
        }
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stoneRemaining", level.getBlockState(STONE_POS).is(Blocks.STONE));
        out.addProperty("protectedRemaining", level.getBlockState(PROTECTED_POS).is(protectedBlock));
        ctx.recordReturn("WitherBoss.customServerAiStep", out);
    }

    private static void clearDrops(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterProtectedBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(PROTECTED_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(PROTECTED_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canEntityDestroy(BlockState state, BlockGetter level, BlockPos pos, Entity entity) {
                    return false;
                }
            };
            blockReg.register(PROTECTED_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class TestWither extends WitherBoss {
        TestWither(Level level) {
            super(EntityType.WITHER, level);
        }

        void invokeCustomServerAiStep() {
            this.customServerAiStep();
        }
    }
}
