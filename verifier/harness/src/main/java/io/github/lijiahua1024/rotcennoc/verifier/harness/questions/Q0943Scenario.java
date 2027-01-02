package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;

/**
 * Q0943: {@code net/minecraft/world/entity/projectile/LargeFireball#m_6532_} (onHit).
 *
 * <p>Covers {@code LargeFireball.java.patch#1.1}: calling
 * {@code ForgeEventFactory.getMobGriefingEvent(level, owner)} instead of reading
 * {@code GameRules.RULE_MOBGRIEFING} directly.
 */
public final class Q0943Scenario implements QuestionScenario {
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final UUID OWNER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000943");

    @Override
    public String questionId() {
        return "Q0943";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules.BooleanValue mobGriefRule = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean origMobGrief = mobGriefRule.get();

        Pig owner = EntityType.PIG.create(level);
        owner.setUUID(OWNER_UUID);
        owner.setNoAi(true);
        owner.setNoGravity(true);
        owner.moveTo(BASE.getX() + 0.5, BASE.getY() + 10.0, BASE.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(owner);

        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != owner) {
                    return;
                }
                eventCount[0]++;
                event.setResult(forcedResult[0]);
            });

            // Case 1: gamerule=true, event=DENY -> blocks survive on Forge, break on reverted vanilla.
            runCase(ctx, level, owner, mobGriefRule, true, Event.Result.DENY, forcedResult, eventCount, "rule_true_event_deny");

            // Case 2: gamerule=false, event=ALLOW -> blocks break on Forge, survive on reverted vanilla.
            runCase(ctx, level, owner, mobGriefRule, false, Event.Result.ALLOW, forcedResult, eventCount, "rule_false_event_allow");
        } finally {
            mobGriefRule.set(origMobGrief, server);
            restoreArena(level);
            owner.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Pig owner,
                                GameRules.BooleanValue rule, boolean ruleVal,
                                Event.Result result, Event.Result[] forcedResult, int[] eventCount,
                                String caseName) {
        buildTargetBlocks(level);
        rule.set(ruleVal, level.getServer());
        forcedResult[0] = result;
        eventCount[0] = 0;

        ProbeFireball fb = new ProbeFireball(level, owner);
        fb.moveTo(BASE.getX() + 0.5, BASE.getY() + 1.0, BASE.getZ() + 0.5, 0.0F, 0.0F);
        try {
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(BASE), Direction.UP, BASE, false);
            fb.triggerHit(hit);
        } finally {
            fb.discard();
        }

        int airAfter = countAir(level);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("ruleValue", ruleVal);
        out.addProperty("eventCount", eventCount[0]);
        out.addProperty("airCountAfter", airAfter);
        ctx.recordReturn("LargeFireball.onHit", out);
    }

    private static void buildTargetBlocks(ServerLevel level) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlock(BASE.offset(dx, dy, dz), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static int countAir(ServerLevel level) {
        int air = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (level.getBlockState(BASE.offset(dx, dy, dz)).isAir()) {
                        air++;
                    }
                }
            }
        }
        return air;
    }

    private static void restoreArena(ServerLevel level) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlock(BASE.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlock(BASE.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static final class ProbeFireball extends LargeFireball {
        ProbeFireball(Level level, Pig owner) {
            super(level, owner, 0.0, 0.0, 0.0, 2);
        }

        void triggerHit(HitResult hit) {
            this.onHit(hit);
        }
    }
}
